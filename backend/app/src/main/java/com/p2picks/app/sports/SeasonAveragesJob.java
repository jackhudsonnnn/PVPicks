package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Season averages (owner decision, 2026-11-24) for up to 100 players on teams with a game in the next day whose
 * averages are missing or a day old, checked every {@link #CHECK} and ranked as work that can wait an hour, so live
 * data comes first. Nothing due costs no request. A plan without the endpoint (401 or 403) backs the dataset off.
 */
@Component
class SeasonAveragesJob implements FeedJob {
    static final Duration CHECK = Duration.ofSeconds(60);
    static final Duration PATIENCE = Duration.ofHours(1);
    static final Duration REFRESH = Duration.ofHours(24);
    private static final ZoneId SEASON_ZONE = ZoneId.of("America/New_York");

    private final SeasonAverageFeed feed;
    private final StatsSync sync;
    private final JdbcTemplate jdbc;

    SeasonAveragesJob(SeasonAverageFeed feed, StatsSync sync, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.jdbc = jdbc;
    }

    private record Player(String id, String providerId) {}

    @Override
    public FeedDataset dataset() {
        return FeedDataset.SEASON_AVERAGES;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row status, Instant now) {
        return List.of(new Due(FeedJob.after(status.lastRunAt(), CHECK), PATIENCE, null));
    }

    @Override
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        List<Player> players = jdbc.query("""
                SELECT DISTINCT p.id, p.provider_id FROM players p
                JOIN games g ON g.league = p.league
                 AND p.team_abbreviation IN (g.home_abbreviation, g.away_abbreviation)
                LEFT JOIN player_season_averages a ON a.player_id = p.id
                WHERE p.league = ? AND p.active AND g.status IN ('SCHEDULED', 'LIVE')
                  AND g.provider_id NOT LIKE 'DEV-%' AND g.starts_at < ?
                  AND (a.player_id IS NULL OR a.refreshed_at < ?)
                ORDER BY p.id LIMIT 100
                """, (rs, row) -> new Player(rs.getString("id"), rs.getString("provider_id")), league.name(),
                Timestamp.from(now.plus(Duration.ofDays(1))), Timestamp.from(now.minus(REFRESH)));
        if (players.isEmpty()) return;
        int season = SeasonAverage.seasonOf(LocalDate.ofInstant(now, SEASON_ZONE));
        List<SeasonAverage> averages = feed.seasonAverages(league, season,
                players.stream().map(Player::providerId).toList());
        sync.recordSeasonAverages(league, season, averages, players.stream().map(Player::id).toList(), now);
    }
}
