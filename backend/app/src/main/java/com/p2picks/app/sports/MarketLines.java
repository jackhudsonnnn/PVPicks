package com.p2picks.app.sports;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The current median sportsbook line for a game's spread or total, or a player's stat, while it's fresh (bets module:
 * the suggested and projected lines). Fresh means its newest source changed within 2 minutes in a live game, or
 * within an hour before one (owner decision, 2026-12-18); an older or missing line is no line. The spread is the home
 * team's.
 */
@Service
public class MarketLines {
    static final Duration LIVE_MAX_AGE = Duration.ofMinutes(2);
    static final Duration PREGAME_MAX_AGE = Duration.ofHours(1);

    private final JdbcTemplate jdbc;

    MarketLines(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code market}: "spread" or "total". */
    public Optional<BigDecimal> gameLine(String gameId, String market, boolean live, Instant now) {
        List<BigDecimal> found = jdbc.queryForList("""
                SELECT line FROM game_lines
                WHERE game_id = ? AND market = ? AND newest_source_at >= ?
                  AND id = (SELECT max(id) FROM game_lines WHERE game_id = ? AND market = ?)
                """, BigDecimal.class, gameId, market, freshSince(live, now), gameId, market);
        return found.stream().findFirst();
    }

    /** A player's over/under line in a canonical stat ({@link StatLine#STATS}). */
    public Optional<BigDecimal> propLine(String gameId, String playerId, String stat, boolean live, Instant now) {
        List<BigDecimal> found = jdbc.queryForList("""
                SELECT line FROM player_prop_lines
                WHERE game_id = ? AND player_id = ? AND stat = ? AND newest_source_at >= ?
                  AND id = (SELECT max(id) FROM player_prop_lines WHERE game_id = ? AND player_id = ? AND stat = ?)
                """, BigDecimal.class, gameId, playerId, stat, freshSince(live, now), gameId, playerId, stat);
        return found.stream().findFirst();
    }

    /** The newest game line however old: a finished game's last one (Live stats' Result column). */
    public Optional<BigDecimal> latestGameLine(String gameId, String market) {
        return jdbc.queryForList("SELECT line FROM game_lines WHERE game_id = ? AND market = ? ORDER BY id DESC LIMIT 1",
                BigDecimal.class, gameId, market).stream().findFirst();
    }

    /** The newest prop line however old. */
    public Optional<BigDecimal> latestPropLine(String gameId, String playerId, String stat) {
        return jdbc.queryForList("""
                SELECT line FROM player_prop_lines WHERE game_id = ? AND player_id = ? AND stat = ?
                ORDER BY id DESC LIMIT 1
                """, BigDecimal.class, gameId, playerId, stat).stream().findFirst();
    }

    private static Timestamp freshSince(boolean live, Instant now) {
        return Timestamp.from(now.minus(live ? LIVE_MAX_AGE : PREGAME_MAX_AGE));
    }
}
