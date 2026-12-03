package com.p2picks.app.common;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes retry records ({@code http_idempotency}) once they're older than {@code pvpicks.idempotency.retention}
 * (7 days by default), daily. Every write adds one; a client retries within seconds or minutes, so a week is generous,
 * and without this an account at the write backstop would add about 170,000 rows a day for good.
 */
@Component
class IdempotencyCleanup {
    static final int BATCH_SIZE = 1000;
    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanup.class);

    private final JdbcTemplate jdbc;
    private final Duration retention;

    IdempotencyCleanup(JdbcTemplate jdbc, @Value("${pvpicks.idempotency.retention:P7D}") Duration retention) {
        this.jdbc = jdbc;
        this.retention = retention;
    }

    @Scheduled(cron = "${pvpicks.idempotency.cleanup-cron:0 40 4 * * *}")
    void clean() {
        try {
            int deleted = deleteOlderThan(retention);
            if (deleted > 0) log.info("Deleted {} retry records older than {}", deleted, retention);
        } catch (RuntimeException exception) {
            log.warn("Retry record cleanup failed; it will run again at the next scheduled time", exception);
        }
    }

    /** Deletes in batches so a large backlog doesn't hold one long transaction; returns rows deleted. */
    int deleteOlderThan(Duration age) {
        if (age.isNegative()) throw new IllegalArgumentException("Retention must not be negative");
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.update("""
                    DELETE FROM http_idempotency WHERE (user_id, key_digest) IN (
                        SELECT user_id, key_digest FROM http_idempotency
                        WHERE created_at < now() - make_interval(secs => ?)
                        ORDER BY created_at LIMIT ?)
                    """, age.toSeconds(), BATCH_SIZE);
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
