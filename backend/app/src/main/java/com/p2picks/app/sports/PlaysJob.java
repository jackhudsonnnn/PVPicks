package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Play-by-play: each live game every {@link #LIVE}, and once more {@link #CORRECTION} after Final for late
 * corrections (only games that started within {@link #RECENT}, so a backfill's old finals don't queue here). One
 * request per game; the provider returns the whole game so far. Last fetch: {@code games.plays_fetched_at}.
 */
@Component
class PlaysJob implements FeedJob {
    static final Duration LIVE = Duration.ofSeconds(10);
    static final Duration CORRECTION = Duration.ofHours(1);
    static final Duration RECENT = Duration.ofHours(12);

    private final PlayFeed feed;
    private final PlaySync sync;
    private final JdbcTemplate jdbc;

    PlaysJob(PlayFeed feed, PlaySync sync, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.jdbc = jdbc;
    }

    @Override
    public FeedDataset dataset() {
        return FeedDataset.PLAYS;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row status, Instant now) {
        List<GameWork.Game> games = GameWork.find(jdbc, league, "plays_fetched_at", """
                status = 'LIVE' OR (status = 'FINAL' AND starts_at > ? AND final_at <= ?
                    AND (plays_fetched_at IS NULL OR plays_fetched_at < final_at + ?::interval))
                """, live -> live ? LIVE : CORRECTION, Timestamp.from(now.minus(RECENT)),
                Timestamp.from(now.minus(CORRECTION)), CORRECTION.toSeconds() + " seconds");
        // A finished game's one correction pass is due now (it qualified above), whenever it was last fetched.
        return GameWork.batches(games.stream().map(game -> game.live() ? game
                : new GameWork.Game(game.id(), game.providerId(), false, null, CORRECTION)).toList(), 1);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        List<GameWork.Game> games = (List<GameWork.Game>) due.work();
        GameWork.mark(jdbc, "plays_fetched_at", games, now);
        for (GameWork.Game game : games) sync.record(game.id(), feed.plays(league, game.providerId()), now);
    }
}
