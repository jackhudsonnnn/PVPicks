package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * NBA live stats from live box scores: one request returns every live game's lines, at the plan's live stats
 * cadence while a real NBA game is live. With box scores in the plan, {@link StatsJob} leaves live NBA games to this
 * and only refreshes finished ones. NFL has no live box scores: its live stats stay per game.
 */
@Component
class BoxScoresJob implements FeedJob {
    private final LiveBoxScoreFeed feed;
    private final StatsSync sync;
    private final SportsPlans plans;
    private final JdbcTemplate jdbc;

    BoxScoresJob(LiveBoxScoreFeed feed, StatsSync sync, SportsPlans plans, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.plans = plans;
        this.jdbc = jdbc;
    }

    @Override
    public FeedDataset dataset() {
        return FeedDataset.BOX_SCORES;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row status, Instant now) {
        Duration live = plans.plan(league).liveStats();
        if (league != League.NBA || live == null || !anyLive()) return List.of();
        return List.of(new Due(FeedJob.after(status.lastRunAt(), live), live, null));
    }

    private boolean anyLive() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM games WHERE league = 'NBA' AND status = 'LIVE'
                               AND provider_id NOT LIKE 'DEV-%')
                """, Boolean.class));
    }

    @Override
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        for (LiveBoxScoreFeed.LiveBoxScore box : feed.liveBoxScores()) {
            String gameId = box.game().id();
            int known = jdbc.update("UPDATE games SET stats_fetched_at = ? WHERE id = ?", Timestamp.from(now), gameId);
            if (known == 1) sync.recordGame(gameId, box.lines(), now);
        }
    }
}
