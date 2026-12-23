package com.p2picks.app.moderation;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.security.MutationAuthentication;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Players' reports. A player has at most one open report per person: reporting them again while it's open updates
 * that report (reason, note, and the attached message when one is given) instead of adding another. New reports are
 * capped per rolling day here and per hour by {@code RateLimits}.
 */
@Service
public class ReportService {
    /** Reports one player may file per rolling day; more is far beyond honest use. */
    static final int DAILY_LIMIT = 20;

    private final JdbcTemplate jdbc;
    private final IdempotencyGuard idempotency;
    private final MutationAuthentication authentication;

    ReportService(JdbcTemplate jdbc, IdempotencyGuard idempotency, MutationAuthentication authentication) {
        this.jdbc = jdbc;
        this.idempotency = idempotency;
        this.authentication = authentication;
    }


    public record Submission(UUID targetId, String reason, String note, UUID tableId, UUID messageId, UUID betId) {
        String canonical() {
            return targetId + "|" + reason + "|" + note.length() + ":" + note + "|" + tableId + "|" + messageId
                    + "|" + betId;
        }
    }

    private static Refusal invalid() {
        return new Refusal(400, "bad_request", "That report can't be sent. Refresh and try again.");
    }

    @Transactional
    public WriteOutcome submit(Jwt jwt, String key, Submission report) {
        UUID reporter = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        if (report.targetId().equals(reporter)) throw invalid();
        Integer target = jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE id = ? AND role = 'PLAYER'", Integer.class, report.targetId());
        if (target == null || target == 0) throw invalid();
        String snapshot = null;
        if (report.tableId() != null) {
            // You can only attach a table you're at, and only a message the reported person wrote there.
            Integer member = jdbc.queryForObject("""
                    SELECT count(*) FROM table_members m JOIN tables t ON t.id = m.table_id
                    WHERE m.table_id = ? AND m.user_id = ? AND t.archived_at IS NULL
                    """, Integer.class, report.tableId(), reporter);
            if (member == null || member == 0) throw invalid();
        }
        if (report.messageId() != null) {
            List<String> content = jdbc.query("""
                    SELECT CASE kind WHEN 'gif' THEN 'GIF ' || gif_id
                        WHEN 'poll' THEN 'Poll: ' || text || ' (' || array_to_string(poll_options, ' / ') || ')'
                        ELSE text END AS content
                    FROM chat_messages
                    WHERE id = ? AND table_id = ? AND author_id = ? AND kind IN ('text', 'gif', 'poll')
                    """, (rs, row) -> rs.getString("content"), report.messageId(), report.tableId(),
                    report.targetId());
            if (content.isEmpty()) throw invalid();
            snapshot = content.getFirst();
        }
        if (report.betId() != null) {
            // A bet the reported person proposed at this table: a custom question and its choices are free text
            // (block audit, 2026-12-22). Only what every member already sees: no picks.
            List<String> content = jdbc.query("""
                    SELECT 'Bet: ' || question || ' ('
                        || (SELECT string_agg(choice, ' / ') FROM jsonb_array_elements_text(choices) choice) || ')'
                        AS content
                    FROM bets WHERE id = ? AND table_id = ? AND proposer_id = ?
                    """, (rs, row) -> rs.getString("content"), report.betId(), report.tableId(), report.targetId());
            if (content.isEmpty()) throw invalid();
            snapshot = content.getFirst();
        }
        boolean updating = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM reports WHERE reporter_id = ? AND target_id = ? AND status = 'OPEN')
                """, Boolean.class, reporter, report.targetId()));
        // This reporter's reports in the last day, oldest first: at the limit, the oldest one's day ending is when
        // the next report goes through.
        List<Long> recent = jdbc.query("""
                SELECT ceil(extract(epoch FROM created_at + interval '1 day' - now()))::bigint AS frees_in
                FROM reports WHERE reporter_id = ? AND created_at > now() - interval '1 day' ORDER BY created_at
                """, (rs, row) -> rs.getLong("frees_in"), reporter);
        if (!updating && recent.size() >= DAILY_LIMIT) {
            throw Refusal.tooMany("rate_limited", "You've sent " + DAILY_LIMIT + " reports today.",
                    recent.get(recent.size() - DAILY_LIMIT));
        }
        IdempotencyGuard.Claim claim = idempotency.claim(reporter, key, "report.submit.v1", report.canonical(),
                IdempotencyGuard.SuccessStatus.CREATED);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        jdbc.update("""
                INSERT INTO reports (id, reporter_id, target_id, reason, note, table_id, message_id, bet_id,
                                     message_snapshot)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (reporter_id, target_id) WHERE status = 'OPEN' DO UPDATE SET
                    reason = EXCLUDED.reason,
                    note = EXCLUDED.note,
                    table_id = CASE WHEN EXCLUDED.table_id IS NULL THEN reports.table_id ELSE EXCLUDED.table_id END,
                    message_id = CASE WHEN EXCLUDED.table_id IS NULL THEN reports.message_id
                        ELSE EXCLUDED.message_id END,
                    bet_id = CASE WHEN EXCLUDED.table_id IS NULL THEN reports.bet_id ELSE EXCLUDED.bet_id END,
                    message_snapshot = CASE WHEN EXCLUDED.table_id IS NULL THEN reports.message_snapshot
                        ELSE EXCLUDED.message_snapshot END
                """, UUID.randomUUID(), reporter, report.targetId(), report.reason(), report.note(), report.tableId(),
                report.messageId(), report.betId(), snapshot);
        return WriteOutcome.DONE;
    }
}
