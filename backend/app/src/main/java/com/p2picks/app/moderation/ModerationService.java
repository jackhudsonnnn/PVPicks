package com.p2picks.app.moderation;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.accounts.AccountStatus;
import com.p2picks.app.common.AdminAuditLog;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.PageCursor;
import com.p2picks.app.security.MutationAuthentication;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admin moderation queue. Each report is dismissed, or resolved with a strike against the reported player.
 * Strikes stop at three; reaching three (again, after an unfreeze) freezes the account. Clearing strikes doesn't
 * unfreeze, and unfreezing doesn't clear strikes. Admin endpoints are admin-only by the security config.
 */
@Service
class ModerationService {
    static final int STRIKES_TO_FREEZE = 3;
    /** Admin lists page this many rows at a time. */
    static final int PAGE = 50;


    record Person(UUID id, String username, Integer hue, String status, int strikes) {}
    record ReportView(UUID id, String reason, String note, String status, OffsetDateTime createdAt, Person reporter,
                      Person target, UUID tableId, String tableName, String messageSnapshot) {}
    record Page<T>(List<T> items, String nextCursor) {}
    record StrikeResult(WriteOutcome outcome, int strikes, boolean frozen) {}

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final AccountStatus accounts;
    private final AdminAuditLog auditLog;

    ModerationService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            AccountStatus accounts, AdminAuditLog auditLog) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.accounts = accounts;
        this.auditLog = auditLog;
    }

    /** Reports newest first, {@link #PAGE} at a time; open ones only unless `all`. Throws on a bad cursor. */
    Page<ReportView> reports(boolean all, String cursor) {
        OffsetDateTime before = null;
        UUID beforeId = null;
        if (cursor != null) {
            List<String> parts = PageCursor.decode(cursor, 2);
            before = OffsetDateTime.parse(parts.get(0));
            beforeId = UUID.fromString(parts.get(1));
        }
        List<ReportView> rows = jdbc.query("""
                SELECT r.id, r.reason, r.note, r.status, r.created_at, r.table_id, t.name AS table_name,
                       r.message_snapshot,
                       r.reporter_id, rep.username::text AS reporter_name, rep.hue AS reporter_hue, rep.status AS reporter_status,
                       COALESCE(rf.strike_count, 0) AS reporter_strikes,
                       r.target_id, tgt.username::text AS target_name, tgt.hue AS target_hue, tgt.status AS target_status,
                       COALESCE(tf.strike_count, 0) AS target_strikes
                FROM reports r
                JOIN users rep ON rep.id = r.reporter_id
                JOIN users tgt ON tgt.id = r.target_id
                LEFT JOIN admin_user_flags rf ON rf.user_id = r.reporter_id
                LEFT JOIN admin_user_flags tf ON tf.user_id = r.target_id
                LEFT JOIN tables t ON t.id = r.table_id
                WHERE (? OR r.status = 'OPEN')
                  AND (?::timestamptz IS NULL OR (r.created_at, r.id) < (?::timestamptz, ?::uuid))
                ORDER BY r.created_at DESC, r.id DESC
                LIMIT ?
                """, (rs, row) -> new ReportView(rs.getObject("id", UUID.class), rs.getString("reason"),
                        rs.getString("note"), rs.getString("status"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        new Person(rs.getObject("reporter_id", UUID.class), rs.getString("reporter_name"),
                                (Integer) rs.getObject("reporter_hue", Integer.class), rs.getString("reporter_status"), rs.getInt("reporter_strikes")),
                        new Person(rs.getObject("target_id", UUID.class), rs.getString("target_name"),
                                (Integer) rs.getObject("target_hue", Integer.class), rs.getString("target_status"), rs.getInt("target_strikes")),
                        rs.getObject("table_id", UUID.class), rs.getString("table_name"),
                        rs.getString("message_snapshot")), all, before, before, beforeId, PAGE + 1);
        if (rows.size() <= PAGE) return new Page<>(rows, null);
        ReportView last = rows.get(PAGE - 1);
        return new Page<>(rows.subList(0, PAGE), PageCursor.encode(last.createdAt(), last.id()));
    }

    /**
     * Players with strikes or a frozen account, for the admin's people list: frozen first, then most strikes, then by
     * username, {@link #PAGE} at a time. Throws on a bad cursor.
     */
    Page<Person> flagged(String cursor, String search) {
        // A username prefix, case-insensitive (usernames are stored lowercase), with LIKE wildcards escaped.
        String prefix = search == null || search.isBlank() ? null
                : search.trim().toLowerCase(java.util.Locale.ROOT).replace("\\", "\\\\").replace("_", "\\_")
                        .replace("%", "\\%") + "%";
        Integer frozenRank = null;
        Integer strikesRank = null;
        String afterName = null;
        if (cursor != null) {
            List<String> parts = PageCursor.decode(cursor, 3);
            frozenRank = Integer.valueOf(parts.get(0));
            strikesRank = Integer.valueOf(parts.get(1));
            afterName = parts.get(2);
        }
        List<Person> rows = jdbc.query("""
                SELECT id, username, hue, status, strikes FROM (
                    SELECT u.id, u.username::text AS username, u.hue, u.status, COALESCE(f.strike_count, 0) AS strikes,
                           CASE WHEN u.status = 'FROZEN' THEN 0 ELSE 1 END AS frozen_rank,
                           -COALESCE(f.strike_count, 0) AS strikes_rank
                    FROM users u LEFT JOIN admin_user_flags f ON f.user_id = u.id
                    WHERE u.role = 'PLAYER' AND u.status <> 'DELETED'
                      AND (u.status = 'FROZEN' OR f.strike_count > 0)
                      AND (?::text IS NULL OR u.username::text LIKE ?)
                ) flagged
                WHERE ?::int IS NULL OR (frozen_rank, strikes_rank, username) > (?::int, ?::int, ?::text)
                ORDER BY frozen_rank, strikes_rank, username
                LIMIT ?
                """, (rs, row) -> new Person(rs.getObject("id", UUID.class), rs.getString("username"),
                        (Integer) rs.getObject("hue", Integer.class), rs.getString("status"), rs.getInt("strikes")),
                prefix, prefix, frozenRank, frozenRank, strikesRank, afterName, PAGE + 1);
        if (rows.size() <= PAGE) return new Page<>(rows, null);
        Person last = rows.get(PAGE - 1);
        return new Page<>(rows.subList(0, PAGE), PageCursor.encode(last.status().equals("FROZEN") ? 0 : 1,
                -last.strikes(), last.username()));
    }

    @Transactional
    public WriteOutcome dismiss(Jwt jwt, UUID reportId, String key) {
        WriteOutcome start = begin(jwt, key, "moderation.report.dismiss.v1", reportId.toString());
        if (start != null) return start;
        List<UUID> targets = jdbc.query(
                "UPDATE reports SET status = 'DISMISSED' WHERE id = ? AND status = 'OPEN' RETURNING target_id",
                (rs, row) -> rs.getObject("target_id", UUID.class), reportId);
        if (!targets.isEmpty()) {
            auditLog.record(jwt, AdminAuditLog.Action.DISMISS_REPORT, targets.getFirst(), "report " + reportId);
            return WriteOutcome.DONE;
        }
        if (exists(reportId)) throw alreadyHandled();
        throw reportGone();
    }

    @Transactional
    public StrikeResult strike(Jwt jwt, UUID reportId, String key) {
        WriteOutcome start = begin(jwt, key, "moderation.report.strike.v1", reportId.toString());
        if (start != null) return new StrikeResult(start, 0, false);
        List<UUID> targets = jdbc.query("SELECT target_id FROM reports WHERE id = ? AND status = 'OPEN' FOR UPDATE",
                (rs, row) -> rs.getObject("target_id", UUID.class), reportId);
        if (targets.isEmpty()) {
            if (exists(reportId)) throw alreadyHandled();
            throw reportGone();
        }
        UUID target = targets.getFirst();
        jdbc.query("SELECT id FROM users WHERE id = ? FOR UPDATE", rs -> { }, target);
        jdbc.update("UPDATE reports SET status = 'RESOLVED' WHERE id = ?", reportId);
        Integer strikes = jdbc.queryForObject("""
                INSERT INTO admin_user_flags (user_id, strike_count) VALUES (?, 1)
                ON CONFLICT (user_id) DO UPDATE SET strike_count = LEAST(admin_user_flags.strike_count + 1, ?)
                RETURNING strike_count
                """, Integer.class, target, STRIKES_TO_FREEZE);
        boolean frozen = strikes != null && strikes >= STRIKES_TO_FREEZE && accounts.freeze(target);
        auditLog.record(jwt, AdminAuditLog.Action.STRIKE_REPORT, target,
                "report " + reportId + (frozen ? ", frozen" : ""));
        return new StrikeResult(WriteOutcome.DONE, strikes == null ? 0 : strikes, frozen);
    }

    @Transactional
    public WriteOutcome unfreeze(Jwt jwt, UUID userId, String key) {
        WriteOutcome start = begin(jwt, key, "moderation.user.unfreeze.v1", userId.toString());
        if (start != null) return start;
        if (!lockPlayer(userId)) throw playerGone();
        if (!accounts.unfreeze(userId)) throw alreadyHandled();
        auditLog.record(jwt, AdminAuditLog.Action.UNFREEZE, userId);
        return WriteOutcome.DONE;
    }

    @Transactional
    public WriteOutcome clearStrikes(Jwt jwt, UUID userId, String key) {
        WriteOutcome start = begin(jwt, key, "moderation.user.clear_strikes.v1", userId.toString());
        if (start != null) return start;
        if (!lockPlayer(userId)) throw playerGone();
        jdbc.update("UPDATE admin_user_flags SET strike_count = 0 WHERE user_id = ?", userId);
        auditLog.record(jwt, AdminAuditLog.Action.CLEAR_STRIKES, userId);
        return WriteOutcome.DONE;
    }

    private static Refusal alreadyHandled() {
        return new Refusal(409, "already_handled", "Someone already handled this.");
    }

    /*
     * A missing report or player is thrown, not returned, so the retry key's claim rolls back with it: a retry must
     * get the same 404, never a replayed "done".
     */
    private static Refusal reportGone() {
        return new Refusal(404, "not_found", "That report isn't here anymore.");
    }

    private static Refusal playerGone() {
        return new Refusal(404, "not_found", "That player isn't here anymore.");
    }

    /** Locks the admin, claims the key; null to go on, or the outcome to return. */

    private WriteOutcome begin(Jwt jwt, String key, String operation, String request) {
        if (!IdempotencyGuard.validKey(key)) throw new IllegalArgumentException("Invalid idempotency key");
        if (!authentication.lockActive(jwt)) return WriteOutcome.UNAUTHORIZED;
        IdempotencyGuard.Claim claim = idempotency.claim(UUID.fromString(jwt.getSubject()), key, operation, request);
        if (claim == IdempotencyGuard.Claim.CONFLICT) return WriteOutcome.CONFLICT;
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        return null;
    }

    private boolean lockPlayer(UUID userId) {
        return !jdbc.query("SELECT id FROM users WHERE id = ? AND role = 'PLAYER' AND status <> 'DELETED' FOR UPDATE",
                (rs, row) -> rs.getObject("id", UUID.class), userId).isEmpty();
    }

    private boolean exists(UUID reportId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM reports WHERE id = ?)",
                Boolean.class, reportId));
    }
}
