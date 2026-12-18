package com.p2picks.app.sports;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Each league's active-player list, refreshed every {@code PVPICKS_SPORTS_PLAYERS_INTERVAL} (default 10 minutes), a
 * page per run (NBA about 5 pages, NFL about 20). The cursor and the cycle's start are stored, so a refresh resumes
 * after a restart; players not seen since the cycle started are retired when it ends. A refresh still going after
 * {@link #MAX_CYCLE} (a provider cursor that never ends) is dropped without retiring anyone and counts as a failure,
 * so it backs off instead of spending a request every round.
 */
@Component
class PlayersJob implements FeedJob {
    static final Duration MAX_CYCLE = Duration.ofHours(1);

    private final PlayerFeed feed;
    private final StatsSync sync;
    private final FeedStatus status;
    private final Duration interval;

    PlayersJob(PlayerFeed feed, StatsSync sync, FeedStatus status,
            @Value("${pvpicks.sports.players.interval:PT10M}") Duration interval) {
        this.feed = feed;
        this.sync = sync;
        this.status = status;
        this.interval = interval;
    }

    private record Page(String cursor, Instant cycleStartedAt) {}

    @Override
    public FeedDataset dataset() {
        return FeedDataset.PLAYERS;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row row, Instant now) {
        if (row.cursor() != null && row.cycleStartedAt() != null) {
            // A refresh in progress keeps the lateness it started with.
            return List.of(new Due(row.cycleStartedAt(), interval, new Page(row.cursor(), row.cycleStartedAt())));
        }
        return List.of(new Due(FeedJob.after(row.cycleFinishedAt(), interval), interval, new Page(null, null)));
    }

    @Override
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        Page page = (Page) due.work();
        if (page.cursor() != null && page.cycleStartedAt().plus(MAX_CYCLE).isBefore(now)) {
            status.finishCycle(league, FeedDataset.PLAYERS, now);
            throw new IllegalStateException("The active-player refresh ran over " + MAX_CYCLE.toMinutes()
                    + " minutes; it starts again later");
        }
        Instant startedAt = page.cursor() == null ? now : page.cycleStartedAt();
        PlayerFeed.PlayerPage players = feed.activePlayers(league, page.cursor());
        boolean finished = players.nextCursor() == null;
        sync.recordActivePlayers(league, players.players(), startedAt, now, finished);
        if (finished) {
            status.finishCycle(league, FeedDataset.PLAYERS, now);
        } else {
            status.continueCycle(league, FeedDataset.PLAYERS, players.nextCursor(), startedAt);
        }
    }
}
