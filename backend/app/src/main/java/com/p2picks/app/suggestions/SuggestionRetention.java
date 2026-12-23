package com.p2picks.app.suggestions;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes served suggestions older than {@link #RETENTION} that no bet was sent from (owner decision, 2026-12-21),
 * daily. A sent one stays with its bet. Safe on every instance: the delete is idempotent and cheap.
 */
@Component
class SuggestionRetention {
    static final Duration RETENTION = Duration.ofDays(30);
    private static final Logger log = LoggerFactory.getLogger(SuggestionRetention.class);

    private final JdbcTemplate jdbc;

    SuggestionRetention(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(cron = "0 50 4 * * *")
    void clean() {
        try {
            int deleted = deleteOlderThan(RETENTION);
            if (deleted > 0) log.info("Deleted {} unsent suggested bets older than {}", deleted, RETENTION);
            jdbc.update("DELETE FROM suggestion_teaching WHERE day < current_date - 2");
        } catch (RuntimeException exception) {
            log.warn("Suggested bets cleanup failed; it will run again tomorrow", exception);
        }
    }

    int deleteOlderThan(Duration age) {
        return jdbc.update("""
                DELETE FROM suggestions s
                WHERE s.served_at < now() - make_interval(secs => ?)
                  AND NOT EXISTS (SELECT 1 FROM bets b WHERE b.suggestion_id = s.id)
                """, age.toSeconds());
    }
}
