package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ranking by lateness, the budget, plans, and backoff, with fake jobs and an in-memory status. */
class FeedSchedulerTest {
    private static final Instant NOW = Instant.parse("2026-12-18T23:00:00Z");

    private final SportsIntegrationTest.MutableClock clock = new SportsIntegrationTest.MutableClock(NOW);
    private final MemoryStatus status = new MemoryStatus();
    private final List<String> ran = new ArrayList<>();

    /** A job with fixed units; {@code failure} makes every run throw it. */
    private class FakeJob implements FeedJob {
        final FeedDataset dataset;
        final List<Due> units;
        FeedUnavailable failure;

        FakeJob(FeedDataset dataset, Due... units) {
            this.dataset = dataset;
            this.units = List.of(units);
        }

        @Override
        public FeedDataset dataset() {
            return dataset;
        }

        @Override
        public List<Due> due(League league, FeedStatus.Row row, Instant now) {
            return league == League.NBA ? units : List.of();
        }

        @Override
        public void run(League league, Due due, Instant now) throws FeedUnavailable {
            ran.add(dataset.key() + ":" + due.work());
            if (failure != null) throw failure;
        }
    }

    private static final class MemoryStatus extends FeedStatus {
        final Map<FeedDataset, Row> rows = new EnumMap<>(FeedDataset.class);

        MemoryStatus() {
            super(null);
        }

        @Override
        Map<FeedDataset, Row> load(League league) {
            return league == League.NBA ? new EnumMap<>(rows) : Map.of();
        }

        @Override
        void succeeded(League league, FeedDataset dataset, Instant at) {
            rows.put(dataset, new Row(at, at, 0, null, null, null, null));
        }

        @Override
        void failed(League league, FeedDataset dataset, Instant at, String message, int failures, Instant retryAt) {
            rows.put(dataset, new Row(at, null, failures, retryAt, null, null, null));
        }
    }

    private FeedScheduler scheduler(SportsPlans plans, FeedJob... jobs) {
        return new FeedScheduler(List.of(jobs), plans, new FeedBudget(plans, clock), status, clock);
    }

    private static FeedJob.Due due(Duration late, Duration interval, String work) {
        return new FeedJob.Due(NOW.minus(late), interval, work);
    }

    @Test
    void theMostLateWorkGoesFirstAndWorkNotYetDueWaits() {
        FakeJob live = new FakeJob(FeedDataset.STATS, due(Duration.ofSeconds(10), Duration.ofSeconds(5), "live"));
        FakeJob refresh = new FakeJob(FeedDataset.PLAYERS,
                due(Duration.ofMinutes(5), Duration.ofMinutes(10), "half-late refresh"));
        FakeJob future = new FakeJob(FeedDataset.SEASON_AVERAGES,
                new FeedJob.Due(NOW.plusSeconds(1), Duration.ofSeconds(60), "later"));
        scheduler(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0), refresh, future, live).tick();
        assertThat(ran).containsExactly("stats:live", "players:half-late refresh");
        assertThat(status.rows.get(FeedDataset.STATS).lastSuccessAt()).isEqualTo(NOW);
    }

    @Test
    void spareWorkRunsLastAndOnlyOneUnitARound() {
        FakeJob backfill = new FakeJob(FeedDataset.BACKFILL, due(Duration.ofHours(5), Duration.ofMinutes(1), "day 1"),
                due(Duration.ofHours(4), Duration.ofMinutes(1), "day 2")) {
            @Override
            public boolean spareOnly() {
                return true;
            }
        };
        FakeJob live = new FakeJob(FeedDataset.STATS, due(Duration.ofSeconds(1), Duration.ofSeconds(5), "live"));
        scheduler(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0), backfill, live).tick();
        assertThat(ran).as("far later than the live unit, yet after it").containsExactly("stats:live",
                "backfill:day 1");
    }

    @Test
    void aSlowRoundStopsStartingWorkAfterTheRoundLimit() {
        // Each plays request takes 1.5 s. The scoreboard, the latest for its 5 s interval, goes first; plays start
        // until the round has run 4 s, and the rest waits for the next round (ranked again, scoreboard first).
        FakeJob plays = new FakeJob(FeedDataset.PLAYS, due(Duration.ofSeconds(30), Duration.ofSeconds(10), "g1"),
                due(Duration.ofSeconds(29), Duration.ofSeconds(10), "g2"),
                due(Duration.ofSeconds(28), Duration.ofSeconds(10), "g3"),
                due(Duration.ofSeconds(27), Duration.ofSeconds(10), "g4")) {
            @Override
            public void run(League league, Due due, Instant now) throws FeedUnavailable {
                super.run(league, due, now);
                clock.advance(Duration.ofMillis(1500));
            }
        };
        FakeJob games = new FakeJob(FeedDataset.GAMES, due(Duration.ofSeconds(20), Duration.ofSeconds(5), "board"));
        scheduler(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0), plays, games).tick();
        assertThat(ran).as("g3 starts at 3 s; g4 would start at 4.5 s")
                .containsExactly("games:board", "plays:g1", "plays:g2", "plays:g3");
    }

    @Test
    void workStopsWhenTheLeaguesBudgetRunsOut() {
        // 12 a minute is 0.2 a second, so the bucket holds one token and refills it in 5 seconds.
        SportsPlans plans = new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 12);
        FeedBudget budget = new FeedBudget(plans, clock);
        FakeJob stats = new FakeJob(FeedDataset.STATS, due(Duration.ofSeconds(9), Duration.ofSeconds(5), "a"),
                due(Duration.ofSeconds(8), Duration.ofSeconds(5), "b"));
        FeedJob spending = new FeedJob() {
            @Override
            public FeedDataset dataset() {
                return stats.dataset();
            }

            @Override
            public List<Due> due(League league, FeedStatus.Row row, Instant now) {
                return stats.due(league, row, now);
            }

            @Override
            public void run(League league, Due due, Instant now) throws FeedUnavailable {
                budget.spend(league); // as the real client does per request
                stats.run(league, due, now);
            }
        };
        FeedScheduler scheduler = new FeedScheduler(List.of(spending), plans, budget, status, clock);
        scheduler.tick();
        assertThat(ran).containsExactly("stats:a");
        clock.advance(Duration.ofSeconds(5));
        scheduler.tick();
        assertThat(ran).containsExactly("stats:a", "stats:a");
    }

    @Test
    void aDatasetThePlanLacksIsNeverPolled() {
        FakeJob plays = new FakeJob(FeedDataset.PLAYS, due(Duration.ofSeconds(10), Duration.ofSeconds(5), "plays"));
        FakeJob games = new FakeJob(FeedDataset.GAMES, due(Duration.ofSeconds(1), Duration.ofSeconds(5), "games"));
        scheduler(new SportsPlans(SportsPlan.ALL_STAR, SportsPlan.ALL_STAR, 0), plays, games).tick();
        assertThat(ran).containsExactly("games:games");
    }

    @Test
    void aFailureBacksOffItsDatasetWhileOthersGoOn() {
        FakeJob stats = new FakeJob(FeedDataset.STATS, due(Duration.ofSeconds(10), Duration.ofSeconds(5), "a"),
                due(Duration.ofSeconds(9), Duration.ofSeconds(5), "b"));
        stats.failure = new FeedUnavailable("HTTP 500", false, null, 500);
        FakeJob games = new FakeJob(FeedDataset.GAMES, due(Duration.ofSeconds(1), Duration.ofSeconds(5), "g"));
        FeedScheduler scheduler = scheduler(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0), stats, games);
        scheduler.tick();
        assertThat(ran).as("the second batch skips after the first fails").containsExactly("stats:a", "games:g");
        FeedStatus.Row failed = status.rows.get(FeedDataset.STATS);
        assertThat(failed.failures()).isEqualTo(1);
        assertThat(failed.retryAt()).isEqualTo(NOW.plusSeconds(10));

        ran.clear();
        clock.advance(Duration.ofSeconds(5));
        scheduler.tick();
        assertThat(ran).as("stats wait for their retry").containsExactly("games:g");
    }

    @Test
    void aRateLimitPausesTheLeagueAndAMissingPlanWaitsHours() {
        FakeJob stats = new FakeJob(FeedDataset.STATS, due(Duration.ofSeconds(10), Duration.ofSeconds(5), "a"));
        stats.failure = new FeedUnavailable("HTTP 429", true, null, 429);
        FakeJob games = new FakeJob(FeedDataset.GAMES, due(Duration.ofSeconds(1), Duration.ofSeconds(5), "g"));
        FeedScheduler scheduler = scheduler(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0), stats, games);
        scheduler.tick();
        assertThat(ran).as("the pause stops the round").containsExactly("stats:a");
        assertThat(status.rows.get(FeedDataset.STATS).retryAt()).isEqualTo(NOW.plus(FeedScheduler.RATE_LIMIT_PAUSE));

        FakeJob averages = new FakeJob(FeedDataset.SEASON_AVERAGES,
                due(Duration.ofSeconds(1), Duration.ofHours(1), "avg"));
        averages.failure = new FeedUnavailable("HTTP 403", false, null, 403);
        clock.advance(Duration.ofMinutes(2));
        status.rows.clear();
        ran.clear();
        scheduler(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0), averages).tick();
        assertThat(status.rows.get(FeedDataset.SEASON_AVERAGES).retryAt())
                .isEqualTo(clock.instant().plus(FeedScheduler.NOT_IN_PLAN));
    }

    @Test
    void backoffDoublesFromTheIntervalWithAFloorForRateLimitsAndACap() {
        assertThat(FeedScheduler.backoff(Duration.ofSeconds(5), 1, false)).hasSeconds(10);
        assertThat(FeedScheduler.backoff(Duration.ofSeconds(5), 3, false)).hasSeconds(40);
        assertThat(FeedScheduler.backoff(Duration.ofSeconds(5), 1, true)).hasSeconds(60);
        assertThat(FeedScheduler.backoff(Duration.ofSeconds(60), 20, false)).isEqualTo(FeedScheduler.MAX_BACKOFF);
    }
}
