package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Read-only access to stored games for other modules (sports bets). */
@Service
public class GameLookup {
    private final JdbcTemplate jdbc;

    GameLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * A game as last reported. {@code providerState} tells apart what {@code status} merges (suspended versus
     * canceled); {@code finalAt} is when the feed first reported Final; scores are null before the start.
     */
    public record Game(String id, League league, GameStatus status, String providerState, Instant startsAt,
                       Instant finalAt, Team home, Team away) {}

    public record Team(String abbreviation, Integer score, List<Integer> periods) {
        /** Points at the end of regulation, or null until all four periods are known. */
        public Integer regulationScore() {
            return new FeedGame.Team(abbreviation, "", "", score, periods).regulationScore();
        }
    }

    /** What a fetch could see of a game: the scoreboard, player stats or plays ({@code game_observations.kind}). */
    public enum Observed { GAME, STATS, PLAYS }

    /** A fetch that saw a game: when, and (scoreboard fetches) the status it showed. */
    public record Observation(Instant observedAt, GameStatus status) {}

    /**
     * The first fetch of {@code kind} that saw the game at or after {@code at}, if any yet. Fetches are noted while
     * the game can move (live, due within 15 minutes, or changing), and kept 7 days.
     */
    public Optional<Observation> firstObservation(String gameId, Observed kind, Instant at) {
        return jdbc.query("""
                SELECT observed_at, status FROM game_observations
                WHERE game_id = ? AND kind = ? AND observed_at >= ?
                ORDER BY observed_at LIMIT 1
                """, (rs, row) -> new Observation(rs.getTimestamp("observed_at").toInstant(),
                rs.getString("status") == null ? null : GameStatus.valueOf(rs.getString("status"))),
                gameId, kind.name().toLowerCase(java.util.Locale.ROOT), Timestamp.from(at)).stream().findFirst();
    }

    /**
     * The game as the feed last showed it at or before {@code at} (its latest snapshot then), if it had one. Used to
     * tell whether regulation, or the game, was already decided at a given moment.
     */
    public record Moment(GameStatus status, Integer period, String clock, Integer home, Integer away) {
        private static final java.util.regex.Pattern ZERO_CLOCK =
                java.util.regex.Pattern.compile("(^|\\s)(0?0:00|0)(\\.0+)?$");

        /**
         * The clock shows a period over: "0:00", "0.0" or an "End …" label. The provider's exact wording at a period
         * break is still to be confirmed with a live key (PENDING 1.6); NFL has no clock, only its status label.
         */
        public boolean endOfPeriod() {
            if (clock == null) return false;
            String label = clock.trim().toLowerCase(java.util.Locale.ROOT);
            return label.startsWith("end") || label.contains(" end") || ZERO_CLOCK.matcher(label).find();
        }

        /** Regulation is over: overtime under way, or the fourth quarter's clock run out. */
        public boolean regulationOver() {
            return status == GameStatus.LIVE && period != null && (period > 4 || (period == 4 && endOfPeriod()));
        }

        /** The result is settled: Final, or a period from the fourth on run out with one side ahead. */
        public boolean decided() {
            if (status == GameStatus.FINAL) return true;
            return status == GameStatus.LIVE && period != null && period >= 4 && endOfPeriod()
                    && home != null && away != null && !home.equals(away);
        }
    }

    public Optional<Moment> at(String gameId, Instant at) {
        return jdbc.query("""
                SELECT status, period, clock, home_score, away_score FROM game_snapshots
                WHERE game_id = ? AND observed_at <= ? ORDER BY observed_at DESC, id DESC LIMIT 1
                """, (rs, row) -> new Moment(GameStatus.valueOf(rs.getString("status")),
                (Integer) rs.getObject("period"), rs.getString("clock"), (Integer) rs.getObject("home_score"),
                (Integer) rs.getObject("away_score")), gameId, Timestamp.from(at)).stream().findFirst();
    }

    /** The times of the fetches of {@code kind} that saw the game from {@code from} to {@code to}, oldest first. */
    public List<Instant> observations(String gameId, Observed kind, Instant from, Instant to) {
        return jdbc.query("""
                SELECT observed_at FROM game_observations
                WHERE game_id = ? AND kind = ? AND observed_at >= ? AND observed_at <= ?
                ORDER BY observed_at LIMIT 500
                """, (rs, row) -> rs.getTimestamp("observed_at").toInstant(), gameId,
                kind.name().toLowerCase(java.util.Locale.ROOT), Timestamp.from(from), Timestamp.from(to));
    }

    public Optional<Game> find(String gameId) {
        List<Game> games = jdbc.query("""
                SELECT id, league, status, provider_state, starts_at, final_at, home_abbreviation, home_score,
                       home_periods, away_abbreviation, away_score, away_periods
                FROM games WHERE id = ?
                """, (rs, row) -> new Game(rs.getString("id"), League.valueOf(rs.getString("league")),
                GameStatus.valueOf(rs.getString("status")), rs.getString("provider_state"),
                rs.getTimestamp("starts_at").toInstant(), instant(rs.getTimestamp("final_at")),
                new Team(rs.getString("home_abbreviation"), (Integer) rs.getObject("home_score"),
                        periods(rs.getArray("home_periods"))),
                new Team(rs.getString("away_abbreviation"), (Integer) rs.getObject("away_score"),
                        periods(rs.getArray("away_periods")))), gameId);
        return games.stream().findFirst();
    }

    /**
     * Since when the game has been continuously reported suspended (the earliest snapshot of its current
     * suspension), or null when it isn't suspended now.
     */
    public Instant suspendedSince(String gameId) {
        List<Timestamp> since = jdbc.query("""
                SELECT min(s.observed_at) AS since FROM game_snapshots s
                WHERE s.game_id = ? AND s.provider_state = 'suspended'
                  AND s.observed_at > COALESCE((SELECT max(o.observed_at) FROM game_snapshots o
                                                 WHERE o.game_id = s.game_id
                                                   AND o.provider_state IS DISTINCT FROM 'suspended'),
                                                '-infinity'::timestamptz)
                """, (rs, row) -> rs.getTimestamp("since"), gameId);
        return since.isEmpty() ? null : instant(since.getFirst());
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static List<Integer> periods(java.sql.Array array) throws java.sql.SQLException {
        return array == null ? List.of() : List.of((Integer[]) array.getArray());
    }
}
