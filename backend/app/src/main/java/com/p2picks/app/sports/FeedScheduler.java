package com.p2picks.app.sports;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Spends each league's request budget on its most overdue feed work. Every tick, per league: the jobs whose
 * dataset the plan includes list their due work, the scheduler sorts it by lateness ({@link FeedJob.Due}) and runs
 * it while the league's {@link FeedBudget} has a token, starting nothing new after {@link #ROUND_LIMIT}: requests go
 * one at a time, so on a busy slate (one request per live game for plays and props) a round that ran everything
 * would take minutes and hold the scoreboard and stats back that long (2026-12-20). Cut short, the next round ranks
 * again, and the scoreboard and stats, due every few seconds, come first. Outcomes go to {@link FeedStatus}: a success clears the
 * dataset's backoff; a failure backs the dataset off exponentially from its interval (at least a minute when rate
 * limited, at most {@link #MAX_BACKOFF}; a plan without the endpoint waits {@link #NOT_IN_PLAN}), and other datasets
 * and leagues keep going. A rate-limited response also pauses the whole league for a minute. Runs on one instance at
 * a time (the {@code sports.feed} lease, {@code SportsConfiguration}).
 */
@Component
class FeedScheduler {
    private static final Logger log = LoggerFactory.getLogger(FeedScheduler.class);
    static final Duration MAX_BACKOFF = Duration.ofMinutes(10);
    static final Duration RATE_LIMIT_PAUSE = Duration.ofMinutes(1);
    static final Duration NOT_IN_PLAN = Duration.ofHours(6);
    /** How long a league's round keeps starting work; what's left waits for the next round, ranked again. */
    static final Duration ROUND_LIMIT = Duration.ofSeconds(4);

    private final List<FeedJob> jobs;
    private final SportsPlans plans;
    private final FeedBudget budget;
    private final FeedStatus status;
    private final Clock clock;

    FeedScheduler(List<FeedJob> jobs, SportsPlans plans, FeedBudget budget, FeedStatus status, Clock clock) {
        this.jobs = List.copyOf(jobs);
        this.plans = plans;
        this.budget = budget;
        this.status = status;
        this.clock = clock;
    }

    private record Pending(FeedJob job, FeedJob.Due due, FeedStatus.Row row) {}

    void tick() {
        for (League league : League.values()) {
            try {
                tick(league);
            } catch (RuntimeException exception) {
                log.warn("{} feed round failed", league, exception);
            }
        }
    }

    private void tick(League league) {
        Instant now = clock.instant();
        if (!budget.available(league)) return;
        Map<FeedDataset, FeedStatus.Row> rows = status.load(league);
        List<Pending> pending = new ArrayList<>();
        for (FeedJob job : jobs) {
            if (!plans.offers(league, job.dataset())) continue;
            FeedStatus.Row row = rows.getOrDefault(job.dataset(), FeedStatus.Row.NONE);
            if (row.retryAt() != null && now.isBefore(row.retryAt())) continue;
            for (FeedJob.Due due : job.due(league, row, now)) {
                if (!due.dueAt().isAfter(now)) pending.add(new Pending(job, due, row));
            }
        }
        pending.sort(Comparator.comparingDouble((Pending item) -> item.due().lateness(now)).reversed());
        List<Pending> spare = pending.stream().filter(item -> item.job().spareOnly()).toList();
        pending.removeAll(spare);
        Set<FeedDataset> failed = EnumSet.noneOf(FeedDataset.class);
        for (Pending item : pending) {
            if (!budget.available(league) || roundOver(now)) return;
            run(league, item, failed, now);
        }
        // Only what's left over: one spare unit a round, so live work never waits behind it.
        if (!spare.isEmpty() && budget.available(league) && !roundOver(now)) {
            run(league, spare.getFirst(), failed, now);
        }
    }

    private boolean roundOver(Instant started) {
        return Duration.between(started, clock.instant()).compareTo(ROUND_LIMIT) >= 0;
    }

    private void run(League league, Pending item, Set<FeedDataset> failed, Instant now) {
        FeedDataset dataset = item.job().dataset();
        if (failed.contains(dataset)) return;
        try {
            item.job().run(league, item.due(), now);
            status.succeeded(league, dataset, now);
            if (item.row().failures() > 0) log.info("{} {} feed recovered", league, dataset.key());
        } catch (FeedUnavailable exception) {
            failed.add(dataset);
            failed(league, dataset, item, exception.getMessage(), exception.rateLimited(),
                    exception.notInPlan(), now);
        } catch (RuntimeException exception) {
            failed.add(dataset);
            log.warn("{} {} feed run failed", league, dataset.key(), exception);
            failed(league, dataset, item, exception.getMessage(), false, false, now);
        }
    }

    private void failed(League league, FeedDataset dataset, Pending item, String message, boolean rateLimited,
            boolean notInPlan, Instant now) {
        int failures = item.row().failures() + 1;
        Duration delay = notInPlan ? NOT_IN_PLAN : backoff(item.due().interval(), failures, rateLimited);
        if (rateLimited) budget.pause(league, RATE_LIMIT_PAUSE);
        status.failed(league, dataset, now, message, failures, now.plus(delay));
        if (notInPlan && failures == 1) {
            log.info("{} {} isn't in this plan; trying again in {}", league, dataset.key(), NOT_IN_PLAN);
        } else if (failures == 1) {
            log.warn("{} {} feed unavailable: {}", league, dataset.key(), message);
        }
    }

    /** Doubles from the interval with each failure in a row, at least a minute when rate limited, capped. */
    static Duration backoff(Duration interval, int failures, boolean rateLimited) {
        Duration delay = interval.multipliedBy(1L << Math.min(failures, 6));
        if (rateLimited && delay.compareTo(RATE_LIMIT_PAUSE) < 0) delay = RATE_LIMIT_PAUSE;
        return delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay;
    }
}
