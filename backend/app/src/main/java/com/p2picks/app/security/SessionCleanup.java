package com.p2picks.app.security;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes sign-in sessions that ended more than {@code pvpicks.sessions.retention} ago (30 days by default), daily.
 * Each sign-in adds a row and nothing else removes them. A session that ended can't come back (revocation only ever
 * ends one sooner, and every session expires within eight hours), so an old row only serves the admin audit's
 * "last sign-in", and each account keeps its newest row for that.
 */
@Component
class SessionCleanup {
    static final int BATCH_SIZE = 1000;
    private static final Logger log = LoggerFactory.getLogger(SessionCleanup.class);

    private final JdbcTemplate jdbc;
    private final Duration retention;

    SessionCleanup(JdbcTemplate jdbc, @Value("${pvpicks.sessions.retention:P30D}") Duration retention) {
        this.jdbc = jdbc;
        this.retention = retention;
    }

    @Scheduled(cron = "${pvpicks.sessions.cleanup-cron:0 50 4 * * *}")
    void clean() {
        try {
            int deleted = deleteEndedBefore(retention);
            if (deleted > 0) log.info("Deleted {} sessions that ended over {} ago", deleted, retention);
        } catch (RuntimeException exception) {
            log.warn("Session cleanup failed; it will run again at the next scheduled time", exception);
        }
    }

    /** Deletes, in batches, sessions that expired more than {@code age} ago, except each account's newest. */
    int deleteEndedBefore(Duration age) {
        if (age.isNegative()) throw new IllegalArgumentException("Retention must not be negative");
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.update("""
                    DELETE FROM auth_sessions WHERE id IN (
                        SELECT s.id FROM auth_sessions s
                        WHERE s.expires_at < now() - make_interval(secs => ?)
                          AND EXISTS (SELECT 1 FROM auth_sessions newer
                                      WHERE newer.user_id = s.user_id AND newer.created_at > s.created_at)
                        ORDER BY s.expires_at LIMIT ?)
                    """, age.toSeconds(), BATCH_SIZE);
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
