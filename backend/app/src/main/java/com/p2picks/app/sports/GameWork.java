package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Per-game feed work shared by the jobs that fetch something game by game (plays, lines, props): which real games
 * want it, when each was last fetched (a {@code games.*_fetched_at} column), and batching them by how long they've
 * waited. Dev games ({@code DEV-} provider ids) are never fetched from the provider.
 */
final class GameWork {
    private GameWork() {}

    /** A game that wants a fetch: its ids, whether it's live, when it was last fetched and how often it's wanted. */
    record Game(String id, String providerId, boolean live, Instant fetchedAt, Duration interval) {
        Instant dueAt() {
            return FeedJob.after(fetchedAt, interval);
        }
    }

    /**
     * Real games of {@code league} matching {@code where} (SQL over {@code games}, binding {@code args} after the
     * league), with {@code column} as their last fetch and {@code interval} giving each one's cadence.
     */
    static List<Game> find(JdbcTemplate jdbc, League league, String column, String where,
            Function<Boolean, Duration> interval, Object... args) {
        Object[] bound = new Object[args.length + 1];
        bound[0] = league.name();
        System.arraycopy(args, 0, bound, 1, args.length);
        return jdbc.query("SELECT id, provider_id, status, " + column + " AS fetched FROM games "
                + "WHERE league = ? AND provider_id NOT LIKE 'DEV-%' AND (" + where + ")", (rs, row) -> {
                    boolean live = rs.getString("status").equals("LIVE");
                    Timestamp fetched = rs.getTimestamp("fetched");
                    return new Game(rs.getString("id"), rs.getString("provider_id"), live,
                            fetched == null ? null : fetched.toInstant(), interval.apply(live));
                }, bound);
    }

    /** Longest-waiting first (live before not on a tie), cut into batches of {@code size}, one unit each. */
    static List<FeedJob.Due> batches(List<Game> games, int size) {
        List<Game> ordered = new ArrayList<>(games);
        ordered.sort(Comparator.comparing(Game::dueAt).thenComparing(game -> !game.live()).thenComparing(Game::id));
        List<FeedJob.Due> batches = new ArrayList<>();
        for (int start = 0; start < ordered.size(); start += size) {
            List<Game> batch = List.copyOf(ordered.subList(start, Math.min(ordered.size(), start + size)));
            Duration interval = batch.stream().map(Game::interval).min(Comparator.naturalOrder()).orElseThrow();
            batches.add(new FeedJob.Due(batch.getFirst().dueAt(), interval, batch));
        }
        return batches;
    }

    /** Marks the games fetched at {@code at}: a failed request then waits its turn rather than retrying at once. */
    static void mark(JdbcTemplate jdbc, String column, List<Game> games, Instant at) {
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("UPDATE games SET " + column + " = ? WHERE id = ANY (?)");
            statement.setTimestamp(1, Timestamp.from(at));
            statement.setArray(2, connection.createArrayOf("text", games.stream().map(Game::id).toArray()));
            return statement;
        });
    }
}
