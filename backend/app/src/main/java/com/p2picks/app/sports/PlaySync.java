package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores a game's play-by-play ({@code plays}): one row per play, keyed by its order in the game. Each fetch returns
 * the whole game so far; a play already stored is updated in place when the provider revised it (a review or a
 * correction), counting the revision, and otherwise only marked seen. Real and dev feeds both write through here.
 */
@Service
public class PlaySync {
    static final int MAX_TEXT = 1000;

    private final JdbcTemplate jdbc;
    private final GameChanges changes;

    PlaySync(JdbcTemplate jdbc, GameChanges changes) {
        this.jdbc = jdbc;
        this.changes = changes;
    }

    /** Stores the game's plays as fetched at {@code observedAt}; returns how many were new or revised, and announces the game if any were. */
    @Transactional
    public int record(String gameId, List<FeedPlay> plays, Instant observedAt) {
        int changed = 0;
        Timestamp at = Timestamp.from(observedAt);
        for (FeedPlay play : plays) {
            String text = play.text() == null || play.text().length() <= MAX_TEXT ? play.text()
                    : play.text().substring(0, MAX_TEXT);
            String[] participants = play.participants().stream()
                    .map(id -> play.league().name() + "-" + id).toArray(String[]::new);
            changed += jdbc.update(connection -> {
                var statement = connection.prepareStatement("""
                        INSERT INTO plays AS p (game_id, play_order, provider_id, period, clock, type, text, scoring,
                            score_value, home_score, away_score, team_abbreviation, participants, wallclock,
                            first_seen_at, last_seen_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (game_id, play_order) DO UPDATE SET provider_id = EXCLUDED.provider_id,
                            period = EXCLUDED.period, clock = EXCLUDED.clock, type = EXCLUDED.type,
                            text = EXCLUDED.text, scoring = EXCLUDED.scoring, score_value = EXCLUDED.score_value,
                            home_score = EXCLUDED.home_score, away_score = EXCLUDED.away_score,
                            team_abbreviation = EXCLUDED.team_abbreviation, participants = EXCLUDED.participants,
                            wallclock = EXCLUDED.wallclock, last_seen_at = EXCLUDED.last_seen_at,
                            revisions = p.revisions + 1
                        WHERE (p.provider_id, p.period, p.clock, p.type, p.text, p.scoring, p.score_value,
                               p.home_score, p.away_score, p.team_abbreviation, p.participants, p.wallclock)
                              IS DISTINCT FROM
                              (EXCLUDED.provider_id, EXCLUDED.period, EXCLUDED.clock, EXCLUDED.type, EXCLUDED.text,
                               EXCLUDED.scoring, EXCLUDED.score_value, EXCLUDED.home_score, EXCLUDED.away_score,
                               EXCLUDED.team_abbreviation, EXCLUDED.participants, EXCLUDED.wallclock)
                        """);
                int i = 0;
                statement.setString(++i, gameId);
                statement.setLong(++i, play.order());
                statement.setString(++i, play.providerId());
                statement.setObject(++i, play.period());
                statement.setString(++i, play.clock());
                statement.setString(++i, play.type());
                statement.setString(++i, text);
                statement.setBoolean(++i, play.scoring());
                statement.setObject(++i, play.scoreValue());
                statement.setObject(++i, play.homeScore());
                statement.setObject(++i, play.awayScore());
                statement.setString(++i, play.teamAbbreviation());
                statement.setArray(++i, connection.createArrayOf("text", participants));
                statement.setTimestamp(++i, play.wallclock() == null ? null : Timestamp.from(play.wallclock()));
                statement.setTimestamp(++i, at);
                statement.setTimestamp(++i, at);
                return statement;
            });
        }
        // Unchanged plays were skipped by the WHERE above: mark the ones listed seen in one statement.
        Long[] orders = plays.stream().map(FeedPlay::order).toArray(Long[]::new);
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(
                    "UPDATE plays SET last_seen_at = ? WHERE game_id = ? AND play_order = ANY (?) AND last_seen_at < ?");
            statement.setTimestamp(1, at);
            statement.setString(2, gameId);
            statement.setArray(3, connection.createArrayOf("bigint", orders));
            statement.setTimestamp(4, at);
            return statement;
        });
        // Noted like scoreboard and stats fetches: a bet judged on plays counts from the first one after its start.
        jdbc.update("""
                INSERT INTO game_observations (game_id, kind, observed_at) VALUES (?, 'plays', ?)
                ON CONFLICT DO NOTHING
                """, gameId, at);
        if (changed > 0) changes.announce(gameId);
        return changed;
    }
}
