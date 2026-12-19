package com.p2picks.app.sports;

import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores feed snapshots and feed health. Publishes one event per poll that changed any game (the ticker) and one per
 * changed game ({@link GameChanges}).
 */
@Component
public class GameSync {
    static final String NEW_YORK = "America/New_York";

    private final JdbcTemplate jdbc;
    private final Outbox outbox;
    private final GameChanges changes;

    GameSync(JdbcTemplate jdbc, Outbox outbox, GameChanges changes) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.changes = changes;
    }

    /**
     * Upserts the league's games and appends a history snapshot for each game that changed (ADR 0005); returns how
     * many games changed. The feed scheduler marks the feed healthy ({@link FeedStatus}).
     */
    @Transactional
    public int record(League league, List<FeedGame> games, Instant observedAt) {
        int changed = upsert(league, games, observedAt);
        announce(league, changed);
        return changed;
    }

    /**
     * Records dev games (provider ids starting {@code DEV-}) the same way. Dev games never mark the real feed healthy
     * (only the scheduler does), so a dev scenario can't hide a real outage.
     */
    @Transactional
    public int recordDev(League league, List<FeedGame> games, Instant observedAt) {
        if (games.stream().anyMatch(game -> !game.providerId().startsWith("DEV-"))) {
            throw new IllegalArgumentException("Dev games need a DEV- provider id");
        }
        int changed = upsert(league, games, observedAt);
        announce(league, changed);
        return changed;
    }

    private void announce(League league, int changed) {
        if (changed > 0) {
            outbox.append(OutboxEvent.SPORTS_GAMES_CHANGED, league.name(),
                    Map.of("league", league.name(), "changed", changed));
        }
    }

    private int upsert(League league, List<FeedGame> games, Instant observedAt) {
        Map<String, FeedGame> previous = previous(games);
        int changed = 0;
        for (FeedGame game : games) {
            if (game.league() != league) throw new IllegalArgumentException("Game from another league");
            boolean isChanged = !game.equals(previous.get(game.id()));
            if (isChanged) changed++;
            jdbc.update(connection -> {
                var statement = connection.prepareStatement("""
                        INSERT INTO games (id, league, provider_id, status, starts_at, period, clock,
                            home_abbreviation, home_name, home_city, home_score,
                            away_abbreviation, away_name, away_city, away_score, observed_at,
                            provider_state, home_periods, away_periods, final_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                                CASE WHEN ? = 'FINAL' THEN ?::timestamptz END)
                        ON CONFLICT (id) DO UPDATE SET status = EXCLUDED.status, starts_at = EXCLUDED.starts_at,
                            period = EXCLUDED.period, clock = EXCLUDED.clock,
                            home_abbreviation = EXCLUDED.home_abbreviation, home_name = EXCLUDED.home_name,
                            home_city = EXCLUDED.home_city, home_score = EXCLUDED.home_score,
                            away_abbreviation = EXCLUDED.away_abbreviation, away_name = EXCLUDED.away_name,
                            away_city = EXCLUDED.away_city, away_score = EXCLUDED.away_score,
                            observed_at = EXCLUDED.observed_at, provider_state = EXCLUDED.provider_state,
                            home_periods = EXCLUDED.home_periods, away_periods = EXCLUDED.away_periods,
                            final_at = CASE WHEN EXCLUDED.status = 'FINAL'
                                            THEN COALESCE(games.final_at, EXCLUDED.final_at) END
                        """);
                int i = 0;
                statement.setString(++i, game.id());
                statement.setString(++i, league.name());
                statement.setString(++i, game.providerId());
                statement.setString(++i, game.status().name());
                statement.setTimestamp(++i, Timestamp.from(game.startsAt()));
                statement.setObject(++i, game.period());
                statement.setString(++i, game.clock());
                statement.setString(++i, game.home().abbreviation());
                statement.setString(++i, game.home().name());
                statement.setString(++i, game.home().city());
                statement.setObject(++i, game.home().score());
                statement.setString(++i, game.away().abbreviation());
                statement.setString(++i, game.away().name());
                statement.setString(++i, game.away().city());
                statement.setObject(++i, game.away().score());
                statement.setTimestamp(++i, Timestamp.from(observedAt));
                statement.setString(++i, game.providerState());
                statement.setArray(++i, connection.createArrayOf("integer", game.home().periods().toArray()));
                statement.setArray(++i, connection.createArrayOf("integer", game.away().periods().toArray()));
                statement.setString(++i, game.status().name());
                statement.setTimestamp(++i, Timestamp.from(observedAt));
                return statement;
            });
            if (isChanged || canMove(game, observedAt)) observe(game.id(), "game", game.status(), observedAt);
            if (isChanged) {
                changes.announce(game.id());
                jdbc.update(connection -> {
                    var statement = connection.prepareStatement("""
                            INSERT INTO game_snapshots (game_id, observed_at, status, provider_state, period, clock,
                                home_score, away_score, home_periods, away_periods)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """);
                    statement.setString(1, game.id());
                    statement.setTimestamp(2, Timestamp.from(observedAt));
                    statement.setString(3, game.status().name());
                    statement.setString(4, game.providerState());
                    statement.setObject(5, game.period());
                    statement.setString(6, game.clock());
                    statement.setObject(7, game.home().score());
                    statement.setObject(8, game.away().score());
                    statement.setArray(9, connection.createArrayOf("integer", game.home().periods().toArray()));
                    statement.setArray(10, connection.createArrayOf("integer", game.away().periods().toArray()));
                    return statement;
                });
            }
        }
        return changed;
    }

    /**
     * Whether a sports bet could still count from this fetch: the game is live, or due within {@link GamesJob#SOON},
     * or started within {@link #NOTED_AFTER_START} (late, just over, or called off). Older and later games are noted
     * only when they change.
     */
    private static boolean canMove(FeedGame game, Instant observedAt) {
        return game.status() == GameStatus.LIVE
                || (!game.startsAt().isAfter(observedAt.plus(GamesJob.SOON))
                    && game.startsAt().isAfter(observedAt.minus(NOTED_AFTER_START)));
    }

    /** Longer than any game, delays included, so a bet locked late in one still finds a fetch after its start. */
    static final java.time.Duration NOTED_AFTER_START = java.time.Duration.ofHours(12);

    /** Notes that a fetch saw the game (table {@code game_observations}); sports bets count from one. */
    private void observe(String gameId, String kind, GameStatus status, Instant observedAt) {
        jdbc.update("""
                INSERT INTO game_observations (game_id, kind, observed_at, status) VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, gameId, kind, Timestamp.from(observedAt), status == null ? null : status.name());
    }

    private static List<Integer> periods(java.sql.Array array) throws java.sql.SQLException {
        return array == null ? List.of() : List.of((Integer[]) array.getArray());
    }

    private Map<String, FeedGame> previous(List<FeedGame> games) {
        Map<String, FeedGame> previous = new HashMap<>();
        if (games.isEmpty()) return previous;
        jdbc.query(connection -> {
            var statement = connection.prepareStatement("SELECT * FROM games WHERE id = ANY(?)");
            statement.setArray(1, connection.createArrayOf("text", games.stream().map(FeedGame::id).toArray()));
            return statement;
        }, rs -> {
            FeedGame game = new FeedGame(League.valueOf(rs.getString("league")), rs.getString("provider_id"),
                    GameStatus.valueOf(rs.getString("status")), rs.getTimestamp("starts_at").toInstant(),
                    (Integer) rs.getObject("period"), rs.getString("clock"),
                    new FeedGame.Team(rs.getString("home_abbreviation"), rs.getString("home_name"),
                            rs.getString("home_city"), (Integer) rs.getObject("home_score"),
                            periods(rs.getArray("home_periods"))),
                    new FeedGame.Team(rs.getString("away_abbreviation"), rs.getString("away_name"),
                            rs.getString("away_city"), (Integer) rs.getObject("away_score"),
                            periods(rs.getArray("away_periods"))),
                    rs.getString("provider_state"));
            previous.put(Objects.requireNonNull(rs.getString("id")), game);
        });
        return previous;
    }
}
