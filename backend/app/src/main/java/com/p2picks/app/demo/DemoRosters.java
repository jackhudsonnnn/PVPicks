package com.p2picks.app.demo;

import com.p2picks.app.sports.FeedPlayer;
import com.p2picks.app.sports.League;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * A club's real roster for the demo games (owner decision, 2026-12-19): its active players as the sports feed keeps
 * them, best first by season average, so a bet typed about a real player lands on that team's demo game. NFL keeps
 * the positions the demo plays (quarterbacks, backs, receivers, tight ends, kickers).
 */
@Component
@ConditionalOnProperty(name = "pvpicks.demo.enabled", havingValue = "true")
class DemoRosters {
    private final JdbcTemplate jdbc;

    DemoRosters(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Best first: NBA by points, NFL by yards from scrimmage and passing; empty until the feed has the team. */
    List<FeedPlayer> roster(League league, String club) {
        return jdbc.query("""
                SELECT p.provider_id, p.first_name, p.last_name, p."position"
                FROM players p LEFT JOIN player_season_averages a ON a.player_id = p.id
                WHERE p.league = ? AND p.team_abbreviation = ? AND p.active
                  AND (p.league = 'NBA' OR p."position" IN ('QB', 'RB', 'FB', 'WR', 'TE', 'PK', 'K'))
                ORDER BY CASE WHEN p.league = 'NBA' THEN coalesce((a.averages ->> 'points')::float8, 0)
                         ELSE coalesce((a.averages ->> 'passing_yards')::float8, 0)
                              + coalesce((a.averages ->> 'rushing_yards')::float8, 0)
                              + coalesce((a.averages ->> 'receiving_yards')::float8, 0) END DESC,
                         p.last_name, p.first_name, p.id
                """, (rs, row) -> new FeedPlayer(league, rs.getString("provider_id"), rs.getString("first_name"),
                        rs.getString("last_name"), rs.getString("position"), club), league.name(), club);
    }

    /** Whether the game already has lines for made-up players (it tipped off before the feed had the rosters). */
    boolean madeUp(String gameId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM player_game_stats WHERE game_id = ? AND player_id LIKE '%-DEV-demo-%')
                """, Boolean.class, gameId));
    }
}
