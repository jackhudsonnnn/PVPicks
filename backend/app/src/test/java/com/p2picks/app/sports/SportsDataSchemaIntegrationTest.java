package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.p2picks.app.IntegrationTestSupport;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** The play-by-play, line and injury tables (filled from 1.4) keep their shape and refuse bad rows. */
class SportsDataSchemaIntegrationTest extends IntegrationTestSupport {
    private String seedGame() {
        String id = "NBA-sd" + ThreadLocalRandom.current().nextLong(1L << 40);
        jdbc.update("""
                INSERT INTO games (id, league, provider_id, status, starts_at, home_abbreviation, home_name, home_city,
                                   away_abbreviation, away_name, away_city, observed_at)
                VALUES (?, 'NBA', ?, 'LIVE', now(), 'BOS', 'Celtics', 'Boston', 'NYK', 'Knicks', 'New York', now())
                """, id, id.substring(4));
        jdbc.update("""
                INSERT INTO players (id, league, provider_id, first_name, last_name, team_abbreviation, updated_at)
                VALUES (?, 'NBA', ?, 'Pat', 'Player', 'BOS', now())
                """, id + "p", id.substring(4) + "p");
        return id;
    }

    @Test
    void aGamesPlaysLinesAndAPlayersInjuryAreStored() {
        String game = seedGame();
        jdbc.update("""
                INSERT INTO plays (game_id, play_order, provider_id, period, clock, type, text, scoring, score_value,
                                   home_score, away_score, team_abbreviation, participants, first_seen_at, last_seen_at)
                VALUES (?, 12, 'p12', 1, 'Q1 9:30', 'Jump Shot', 'Pat makes a jumper', true, 2, 2, 0, 'BOS',
                        ARRAY[?], now(), now())
                """, game, game + "p");
        // A revised play updates in place and counts the revision.
        jdbc.update("""
                UPDATE plays SET text = 'Pat makes a 3-pointer', score_value = 3, home_score = 3,
                                 revisions = revisions + 1, last_seen_at = now() WHERE game_id = ? AND play_order = 12
                """, game);
        assertThat(jdbc.queryForObject("SELECT revisions FROM plays WHERE game_id = ?", Integer.class, game))
                .isEqualTo(1);
        jdbc.update("""
                INSERT INTO game_lines (game_id, market, line, sources, newest_source_at, observed_at)
                VALUES (?, 'spread', -3.75, 4, now(), now()), (?, 'total', 224.5, 4, now(), now())
                """, game, game);
        jdbc.update("""
                INSERT INTO player_prop_lines (game_id, player_id, stat, line, sources, observed_at)
                VALUES (?, ?, 'points', 24.5, 3, now())
                """, game, game + "p");
        jdbc.update("""
                INSERT INTO player_injuries (player_id, status, note, updated_at) VALUES (?, 'QUESTIONABLE', 'Ankle', now())
                """, game + "p");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM game_lines WHERE game_id = ?", Integer.class, game))
                .isEqualTo(2);
    }

    @Test
    void badRowsAreRefused() {
        String game = seedGame();
        String[] refused = {
            "INSERT INTO plays (game_id, play_order, provider_id, scoring, first_seen_at, last_seen_at) "
                    + "VALUES ('" + game + "', 1, 'a', false, now(), now() - interval '1 second')",
            "INSERT INTO game_lines (game_id, market, line, sources, observed_at) "
                    + "VALUES ('" + game + "', 'moneyline', 1, 1, now())",
            "INSERT INTO game_lines (game_id, market, line, sources, observed_at) "
                    + "VALUES ('" + game + "', 'total', 224.5, 0, now())",
            "INSERT INTO player_prop_lines (game_id, player_id, stat, line, sources, observed_at) "
                    + "VALUES ('" + game + "', '" + game + "p', 'Points!', 24.5, 1, now())",
            "INSERT INTO player_injuries (player_id, status, updated_at) VALUES ('" + game + "p', 'AVAILABLE', now())"};
        for (String sql : refused) {
            assertThatThrownBy(() -> jdbc.update(sql)).as(sql).isInstanceOf(DataIntegrityViolationException.class);
        }
    }
}
