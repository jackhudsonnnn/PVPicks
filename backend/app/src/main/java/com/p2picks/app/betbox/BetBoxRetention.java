package com.p2picks.app.betbox;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes bet entry log rows older than {@link #RETENTION} (owner decision, 2026-12-19), daily. Safe on every
 * instance: the delete is idempotent and cheap.
 */
@Component
class BetBoxRetention {
    static final Duration RETENTION = Duration.ofDays(90);
    private static final Logger log = LoggerFactory.getLogger(BetBoxRetention.class);

    private final JdbcTemplate jdbc;

    BetBoxRetention(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(cron = "0 55 4 * * *")
    void clean() {
        try {
            int deleted = deleteOlderThan(RETENTION);
            if (deleted > 0) log.info("Deleted {} bet entry log rows older than {}", deleted, RETENTION);
        } catch (RuntimeException exception) {
            log.warn("Bet entry log cleanup failed; it will run again tomorrow", exception);
        }
    }

    int deleteOlderThan(Duration age) {
        return jdbc.update("DELETE FROM bet_box_entries WHERE created_at < now() - make_interval(secs => ?)",
                age.toSeconds());
    }
}
