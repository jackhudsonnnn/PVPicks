package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Injury reports: the league's whole list, a page a run, every {@link #INTERVAL}, or every {@link #GAME_DAY} while a
 * real game starts within the hour (designations change right before games). The cursor and the refresh's start are
 * stored, like the active-player refresh; a refresh running over {@link #MAX_CYCLE} is dropped and starts again.
 */
@Component
class InjuriesJob implements FeedJob {
    static final Duration INTERVAL = Duration.ofHours(6);
    static final Duration GAME_DAY = Duration.ofMinutes(30);
    static final Duration MAX_CYCLE = Duration.ofHours(1);

    private final InjuryFeed feed;
    private final InjurySync sync;
    private final FeedStatus status;
    private final JdbcTemplate jdbc;

    InjuriesJob(InjuryFeed feed, InjurySync sync, FeedStatus status, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.status = status;
        this.jdbc = jdbc;
    }

    private record Page(String cursor, Instant cycleStartedAt) {}

    @Override
    public FeedDataset dataset() {
        return FeedDataset.INJURIES;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row row, Instant now) {
        Duration interval = startingSoon(league, now) ? GAME_DAY : INTERVAL;
        if (row.cursor() != null && row.cycleStartedAt() != null) {
            return List.of(new Due(row.cycleStartedAt(), interval, new Page(row.cursor(), row.cycleStartedAt())));
        }
        return List.of(new Due(FeedJob.after(row.cycleFinishedAt(), interval), interval, new Page(null, null)));
    }

    private boolean startingSoon(League league, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM games WHERE league = ? AND status = 'SCHEDULED'
                               AND provider_id NOT LIKE 'DEV-%' AND starts_at BETWEEN ? AND ?)
                """, Boolean.class, league.name(), Timestamp.from(now), Timestamp.from(now.plus(Duration.ofHours(1)))));
    }

    @Override
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        Page page = (Page) due.work();
        if (page.cursor() != null && page.cycleStartedAt().plus(MAX_CYCLE).isBefore(now)) {
            status.finishCycle(league, FeedDataset.INJURIES, now);
            throw new IllegalStateException("The injury refresh ran over " + MAX_CYCLE.toMinutes()
                    + " minutes; it starts again later");
        }
        Instant startedAt = page.cursor() == null ? now : page.cycleStartedAt();
        InjuryFeed.InjuryPage injuries = feed.injuries(league, page.cursor());
        boolean finished = injuries.nextCursor() == null;
        sync.recordPage(league, injuries.injuries(), startedAt, now, finished);
        if (finished) {
            status.finishCycle(league, FeedDataset.INJURIES, now);
        } else {
            status.continueCycle(league, FeedDataset.INJURIES, injuries.nextCursor(), startedAt);
        }
    }
}
