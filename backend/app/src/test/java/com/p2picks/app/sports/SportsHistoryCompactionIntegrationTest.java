package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** Finished games from before the previous season keep their final results and lose the feed's in-game detail. */
class SportsHistoryCompactionIntegrationTest extends IntegrationTestSupport {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-20T17:00:00Z"), ZoneOffset.UTC);

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void theSeasonBeforeLastIsCompactedToFinalResults() {
        assertThat(SportsHistoryCompaction.keepFrom(League.NBA, LocalDate.of(2026, 12, 20)))
                .isEqualTo(LocalDate.of(2025, 10, 1));
        assertThat(SportsHistoryCompaction.keepFrom(League.NFL, LocalDate.of(2026, 8, 20)))
                .as("before this year's NFL season starts, last season is the current one")
                .isEqualTo(LocalDate.of(2024, 9, 1));
        String old = seedGame("2025-03-01T00:00:00Z");
        String kept = seedGame("2025-11-01T00:00:00Z");

        new SportsHistoryCompaction(jdbc, transaction, CLOCK).compact();

        assertThat(count("plays", old)).isZero();
        assertThat(count("player_stat_snapshots", old)).isZero();
        assertThat(count("game_snapshots", old)).as("the last scoreboard").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT home_score FROM game_snapshots WHERE game_id = ?", Integer.class, old))
                .isEqualTo(110);
        assertThat(jdbc.queryForList("SELECT line FROM game_lines WHERE game_id = ? ORDER BY market", Double.class,
                old)).as("closing lines").containsExactly(-4.5, 221.5);
        assertThat(jdbc.queryForObject("SELECT line FROM player_prop_lines WHERE game_id = ?", Double.class, old))
                .isEqualTo(26.5);
        assertThat(count("player_game_stats", old)).as("final stats stay").isEqualTo(1);
        for (String table : new String[] {"plays", "player_stat_snapshots", "game_snapshots", "player_prop_lines"}) {
            assertThat(count(table, kept)).as("last season stays in full: " + table).isEqualTo(2);
        }
        assertThat(count("game_lines", kept)).as("last season stays in full: both markets, twice").isEqualTo(4);
        assertThat(new SportsHistoryCompaction(jdbc, transaction, CLOCK).compact()).as("nothing left to do")
                .isZero();
    }

    private int count(String table, String game) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE game_id = ?", Integer.class, game);
    }

    /** A final NBA game (team codes of its own: the context is shared) with two of each history row, the later one closing. */
    private String seedGame(String startsAt) {
        String id = "NBA-hc" + ThreadLocalRandom.current().nextLong(1L << 40);
        String player = id + "p";
        jdbc.update("""
                INSERT INTO games (id, league, provider_id, status, starts_at, home_abbreviation, home_name, home_city,
                                   away_abbreviation, away_name, away_city, observed_at, home_score, away_score)
                VALUES (?, 'NBA', ?, 'FINAL', ?::timestamptz, 'HCH', 'Home', 'Home City', 'HCA', 'Away',
                        'Away City', ?::timestamptz, 110, 104)
                """, id, id.substring(4), startsAt, startsAt);
        jdbc.update("""
                INSERT INTO players (id, league, provider_id, first_name, last_name, team_abbreviation, updated_at)
                VALUES (?, 'NBA', ?, 'Pat', 'Player', 'HCH', now())
                """, player, player.substring(4));
        for (int i = 0; i < 2; i++) {
            String at = "?::timestamptz + make_interval(mins => " + (i * 90) + ")";
            jdbc.update("INSERT INTO plays (game_id, play_order, provider_id, scoring, first_seen_at, last_seen_at) "
                    + "VALUES (?, ?, ?, false, " + at + ", " + at + ")", id, i, "p" + i, startsAt, startsAt);
            jdbc.update("INSERT INTO player_stat_snapshots (game_id, player_id, observed_at, played, stats) "
                    + "VALUES (?, ?, " + at + ", true, '{}'::jsonb)", id, player, startsAt);
            jdbc.update("INSERT INTO game_snapshots (game_id, observed_at, status, home_score, away_score, "
                    + "home_periods, away_periods) VALUES (?, " + at + ", ?, ?, ?, '{}', '{}')", id, startsAt,
                    i == 0 ? "LIVE" : "FINAL", i == 0 ? 50 : 110, i == 0 ? 48 : 104);
            jdbc.update("INSERT INTO game_lines (game_id, market, line, sources, observed_at) VALUES "
                    + "(?, 'spread', ?, 3, " + at + "), (?, 'total', ?, 3, " + at + ")", id, i == 0 ? -3.5 : -4.5,
                    startsAt, id, i == 0 ? 219.5 : 221.5, startsAt);
            jdbc.update("INSERT INTO player_prop_lines (game_id, player_id, stat, line, sources, observed_at) "
                    + "VALUES (?, ?, 'points', ?, 3, " + at + ")", id, player, i == 0 ? 24.5 : 26.5, startsAt);
        }
        jdbc.update("INSERT INTO player_game_stats (game_id, player_id, played, stats, observed_at) "
                + "VALUES (?, ?, true, '{}'::jsonb, ?::timestamptz)", id, player, startsAt);
        return id;
    }
}
