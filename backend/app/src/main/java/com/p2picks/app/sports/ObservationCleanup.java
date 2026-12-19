package com.p2picks.app.sports;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes feed observations ({@code game_observations}) older than {@link #RETENTION}, daily. A sports bet needs only
 * the first fetches after its start, and decides or washes within about two days; a live night adds tens of thousands
 * of rows. Safe on every instance: the deletes are idempotent and cheap.
 */
@Component
class ObservationCleanup {
    static final Duration RETENTION = Duration.ofDays(7);
    static final int BATCH_SIZE = 5000;
    private static final Logger log = LoggerFactory.getLogger(ObservationCleanup.class);

    private final JdbcTemplate jdbc;

    ObservationCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(cron = "0 50 4 * * *")
    void clean() {
        try {
            int deleted = deleteOlderThan(RETENTION);
            if (deleted > 0) log.info("Deleted {} feed observations older than {}", deleted, RETENTION);
        } catch (RuntimeException exception) {
            log.warn("Feed observation cleanup failed; it will run again tomorrow", exception);
        }
    }

    /** Deletes in batches so a backlog doesn't hold one long transaction; returns rows deleted. */
    int deleteOlderThan(Duration age) {
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.update("""
                    DELETE FROM game_observations WHERE (game_id, kind, observed_at) IN (
                        SELECT game_id, kind, observed_at FROM game_observations
                        WHERE observed_at < now() - make_interval(secs => ?)
                        ORDER BY observed_at LIMIT ?)
                    """, age.toSeconds(), BATCH_SIZE);
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
