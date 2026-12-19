package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Sportsbook game lines (spread and total): games starting within {@link #AHEAD} every {@link #PREGAME}, live games
 * every {@link #LIVE}, {@link #GAMES_PER_REQUEST} games a request. Last fetch: {@code games.lines_fetched_at}.
 */
@Component
class LinesJob implements FeedJob {
    static final Duration AHEAD = Duration.ofHours(36);
    static final Duration PREGAME = Duration.ofMinutes(5);
    static final Duration LIVE = Duration.ofSeconds(60);
    /** About ten sportsbooks list each game, so ten games fill one 100-row page. */
    static final int GAMES_PER_REQUEST = 10;

    private final LineFeed feed;
    private final LineSync sync;
    private final JdbcTemplate jdbc;

    LinesJob(LineFeed feed, LineSync sync, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.jdbc = jdbc;
    }

    /** Live games, and games due to start within {@link #AHEAD} (or late), want lines. */
    static List<GameWork.Game> candidates(JdbcTemplate jdbc, League league, String column, Instant now) {
        return GameWork.find(jdbc, league, column,
                "status = 'LIVE' OR (status = 'SCHEDULED' AND starts_at BETWEEN ? AND ?)",
                live -> live ? LIVE : PREGAME, Timestamp.from(now.minus(Duration.ofHours(6))),
                Timestamp.from(now.plus(AHEAD)));
    }

    @Override
    public FeedDataset dataset() {
        return FeedDataset.LINES;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row status, Instant now) {
        return GameWork.batches(candidates(jdbc, league, "lines_fetched_at", now), GAMES_PER_REQUEST);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        List<GameWork.Game> games = (List<GameWork.Game>) due.work();
        GameWork.mark(jdbc, "lines_fetched_at", games, now);
        sync.recordGameLines(league, feed.lines(league, games.stream().map(GameWork.Game::providerId).toList()), now);
    }
}
