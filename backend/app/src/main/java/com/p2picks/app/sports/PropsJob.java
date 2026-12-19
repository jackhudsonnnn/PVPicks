package com.p2picks.app.sports;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Player prop lines, one request per game, on the same games and cadence as {@link LinesJob}. Last fetch:
 * {@code games.props_fetched_at}.
 */
@Component
class PropsJob implements FeedJob {
    private final PropLineFeed feed;
    private final LineSync sync;
    private final JdbcTemplate jdbc;

    PropsJob(PropLineFeed feed, LineSync sync, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.jdbc = jdbc;
    }

    @Override
    public FeedDataset dataset() {
        return FeedDataset.PROPS;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row status, Instant now) {
        return GameWork.batches(LinesJob.candidates(jdbc, league, "props_fetched_at", now), 1);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        List<GameWork.Game> games = (List<GameWork.Game>) due.work();
        GameWork.mark(jdbc, "props_fetched_at", games, now);
        for (GameWork.Game game : games) {
            sync.recordPropLines(league, game.id(), feed.propLines(league, game.providerId()), now);
        }
    }
}
