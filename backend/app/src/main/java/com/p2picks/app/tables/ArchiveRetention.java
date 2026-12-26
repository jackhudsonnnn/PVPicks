package com.p2picks.app.tables;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes an archived table's chat {@link #RETENTION} after it was archived (owner decision, 2026-12-20): its
 * messages (with their reactions and poll votes), read positions, invites and the archive's member snapshot. The
 * table row, its members, bets, picks and points records stay: the points ledger must stay zero-sum. Daily; safe on
 * every instance (idempotent).
 */
@Component
class ArchiveRetention {
    static final Duration RETENTION = Duration.ofDays(365);
    private static final Logger log = LoggerFactory.getLogger(ArchiveRetention.class);

    private final JdbcTemplate jdbc;
    /** Not {@code @Transactional}: {@link #clean} calls its own method, which Spring's proxy wouldn't see. */
    private final TransactionTemplate transaction;

    ArchiveRetention(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Scheduled(cron = "0 50 4 * * *")
    void clean() {
        try {
            int messages = deleteOlderThan(RETENTION);
            if (messages > 0) log.info("Deleted {} chat messages of tables archived over {} ago", messages, RETENTION);
        } catch (RuntimeException exception) {
            log.warn("Archived table cleanup failed; it will run again tomorrow", exception);
        }
    }

    /** Deletes the chat of tables archived longer ago than {@code age}, all or nothing; how many messages went. */
    int deleteOlderThan(Duration age) {
        Integer messages = transaction.execute(status -> deleteAll(age));
        return messages == null ? 0 : messages;
    }

    private int deleteAll(Duration age) {
        String expired = "SELECT id FROM tables WHERE archived_at < now() - make_interval(secs => ?)";
        long seconds = age.toSeconds();
        int messages = jdbc.update("DELETE FROM chat_messages WHERE table_id IN (" + expired + ")", seconds);
        jdbc.update("DELETE FROM chat_read_positions WHERE table_id IN (" + expired + ")", seconds);
        jdbc.update("DELETE FROM table_invites WHERE table_id IN (" + expired + ")", seconds);
        jdbc.update("DELETE FROM table_archive_members WHERE table_id IN (" + expired + ")", seconds);
        return messages;
    }
}
