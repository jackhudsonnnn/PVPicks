package com.p2picks.app.sports;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The scoreboard: one request per league covering yesterday, today and tomorrow in New York. That catches late games
 * however the provider dates them (UTC or local) and keeps earlier games current while they run past midnight. Games
 * are placed by their own start time. At the plan's live cadence while a game is live or starts within
 * {@link #SOON}, otherwise every {@link #IDLE} (well inside the ticker's freshness window).
 */
@Component
class GamesJob implements FeedJob {
    static final Duration IDLE = Duration.ofSeconds(60);
    static final Duration SOON = Duration.ofMinutes(15);
    private static final ZoneId NEW_YORK = ZoneId.of(GameSync.NEW_YORK);

    private final GameFeed feed;
    private final GameSync sync;
    private final SportsPlans plans;
    private final JdbcTemplate jdbc;

    GamesJob(GameFeed feed, GameSync sync, SportsPlans plans, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.plans = plans;
        this.jdbc = jdbc;
    }

    @Override
    public FeedDataset dataset() {
        return FeedDataset.GAMES;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row status, Instant now) {
        Duration interval = active(league, now) ? plans.plan(league).liveGames() : IDLE;
        return List.of(new Due(FeedJob.after(status.lastRunAt(), interval), interval, null));
    }

    /** A real game is live, or should start soon or has started without going live yet (a delay). */
    private boolean active(League league, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM games WHERE league = ? AND provider_id NOT LIKE 'DEV-%'
                    AND (status = 'LIVE' OR (status = 'SCHEDULED' AND starts_at BETWEEN ? AND ?)))
                """, Boolean.class, league.name(), java.sql.Timestamp.from(now.minus(Duration.ofHours(6))),
                java.sql.Timestamp.from(now.plus(SOON))));
    }

    @Override
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        LocalDate today = LocalDate.ofInstant(now, NEW_YORK);
        List<FeedGame> games = feed.games(league, List.of(today.minusDays(1), today, today.plusDays(1)));
        sync.record(league, dedupe(games), now);
    }

    /** A game listed under two of the requested dates appears once, as its last listing. */
    static List<FeedGame> dedupe(List<FeedGame> games) {
        Map<String, FeedGame> byId = new LinkedHashMap<>();
        for (FeedGame game : games) byId.put(game.id(), game);
        return new ArrayList<>(byId.values());
    }
}
