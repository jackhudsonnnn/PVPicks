package com.p2picks.app.common;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fixed-window counters in the UNLOGGED {@code counters} table, shared by every instance: the rate limits
 * ({@link RateLimiter}) and the sign-in throttle. A key's window starts with its first count and ends {@code window}
 * later; the next count after that starts a new one. The table is disposable (a crash empties it, which only resets
 * open windows), and expired rows are deleted every five minutes.
 *
 * <p>Each call is its own short statement or transaction, so callers must not hold a transaction: joining one would
 * keep a counter row locked for the caller's whole write, and a new one would take a second pool connection.
 */
@Component
public class Counters {
    private static final Logger log = LoggerFactory.getLogger(Counters.class);

    /** A key's count in its current window, and when that window ends. */
    public record Window(int count, Instant expiresAt) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    Counters(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactions);
    }

    /** Counts one use of the key and returns its window after the count. */
    public Window hit(String key, Duration window) {
        outsideTransaction();
        return jdbc.queryForObject("""
                INSERT INTO counters AS c (key, count, expires_at) VALUES (?, 1, now() + make_interval(secs => ?))
                ON CONFLICT (key) DO UPDATE SET
                    count = CASE WHEN c.expires_at <= now() THEN 1 ELSE c.count + 1 END,
                    expires_at = CASE WHEN c.expires_at <= now() THEN EXCLUDED.expires_at ELSE c.expires_at END
                RETURNING count, expires_at
                """, (rs, row) -> new Window(rs.getInt("count"), rs.getTimestamp("expires_at").toInstant()),
                key, seconds(window));
    }

    /**
     * Counts one use of both keys unless either has reached its limit, in which case it counts neither; returns
     * whether it counted. Both rows stay locked until the decision commits, so simultaneous calls can't slip past.
     *
     * <p>A refusal writes nothing: a key already at its limit is refused by a plain read before any lock, and one that
     * reaches it while waiting rolls back. So a flood of refused attempts (made-up names from a locked-out address)
     * neither adds rows nor queues on the shared address row.
     */
    public boolean tryHit(String first, int firstLimit, String second, int secondLimit, Duration window) {
        outsideTransaction();
        // Locked in key order, so two calls on the same pair can't deadlock.
        Map<String, Integer> limits = first.compareTo(second) <= 0
                ? orderedOf(first, firstLimit, second, secondLimit) : orderedOf(second, secondLimit, first, firstLimit);
        List<String> keys = List.copyOf(limits.keySet());
        if (atLimit(limits, jdbc.query("""
                SELECT key, count FROM counters WHERE key IN (?, ?) AND expires_at > now()
                """, (rs, row) -> Map.entry(rs.getString("key"), rs.getInt("count")), keys.get(0), keys.get(1)))) {
            return false;
        }
        return Boolean.TRUE.equals(transactions.execute(status -> {
            // A sign-in waits at most this long behind a flood on the same address; past it, it fails closed.
            jdbc.execute("SET LOCAL lock_timeout = '2s'");
            Map<String, Integer> counts = new LinkedHashMap<>();
            jdbc.query("""
                    INSERT INTO counters AS c (key, count, expires_at)
                    VALUES (?, 0, now() + make_interval(secs => ?)), (?, 0, now() + make_interval(secs => ?))
                    ON CONFLICT (key) DO UPDATE SET
                        count = CASE WHEN c.expires_at <= now() THEN 0 ELSE c.count END,
                        expires_at = CASE WHEN c.expires_at <= now() THEN EXCLUDED.expires_at ELSE c.expires_at END
                    RETURNING key, count
                    """, rs -> {
                counts.put(rs.getString("key"), rs.getInt("count"));
            }, keys.get(0), seconds(window), keys.get(1), seconds(window));
            if (atLimit(limits, List.copyOf(counts.entrySet()))) {
                status.setRollbackOnly(); // Keep no new row for a refused attempt.
                return false;
            }
            jdbc.update("UPDATE counters SET count = count + 1 WHERE key IN (?, ?)", keys.get(0), keys.get(1));
            return true;
        }));
    }

    /** Takes one count back from the key's current window, if it has one. */
    public void refund(String key) {
        jdbc.update("UPDATE counters SET count = count - 1 WHERE key = ? AND count > 0 AND expires_at > now()", key);
    }

    /** Forgets the key. */
    public void clear(String key) {
        jdbc.update("DELETE FROM counters WHERE key = ?", key);
    }

    /** Forgets every key starting with the prefix; returns how many had a live count. */
    public int clearPrefix(String prefix) {
        outsideTransaction();
        // Locks the rows in key order first, as tryHit does, so clearing during a sign-in can't deadlock with it.
        Integer cleared = transactions.execute(status -> jdbc.queryForObject("""
                WITH locked AS (SELECT key FROM counters WHERE starts_with(key, ?) ORDER BY key FOR UPDATE),
                gone AS (DELETE FROM counters c USING locked WHERE c.key = locked.key RETURNING c.count, c.expires_at)
                SELECT count(*) FROM gone WHERE count > 0 AND expires_at > now()
                """, Integer.class, prefix));
        return cleared == null ? 0 : cleared;
    }

    /** Every key starting with the prefix that has a count in a live window. */
    public Map<String, Window> live(String prefix) {
        Map<String, Window> live = new LinkedHashMap<>();
        jdbc.query("""
                SELECT key, count, expires_at FROM counters
                WHERE starts_with(key, ?) AND count > 0 AND expires_at > now()
                """, rs -> {
            live.put(rs.getString("key"), new Window(rs.getInt("count"), rs.getTimestamp("expires_at").toInstant()));
        }, prefix);
        return live;
    }

    /** Every few minutes, so a flood of one-off keys (made-up names) doesn't linger for a day. */
    @Scheduled(cron = "${pvpicks.counters.cleanup-cron:0 */5 * * * *}")
    void deleteExpired() {
        try {
            int deleted = jdbc.update("DELETE FROM counters WHERE expires_at <= now()");
            if (deleted > 0) log.info("Deleted {} expired counters", deleted);
        } catch (RuntimeException exception) {
            log.warn("Counter cleanup failed; it will run again at the next scheduled time", exception);
        }
    }

    private static boolean atLimit(Map<String, Integer> limits, List<Map.Entry<String, Integer>> counts) {
        return counts.stream().anyMatch(count -> count.getValue() >= limits.get(count.getKey()));
    }

    private static Map<String, Integer> orderedOf(String a, int aLimit, String b, int bLimit) {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put(a, aLimit);
        map.put(b, bLimit);
        return map;
    }

    private static double seconds(Duration window) {
        return window.toMillis() / 1000.0;
    }

    private static void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Counters must be called outside a transaction");
        }
    }
}
