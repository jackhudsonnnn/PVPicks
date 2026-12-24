package com.p2picks.app.common;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Records what an admin did to or saw of a player in {@code admin_audit_log}, listed at {@code GET /admin/audit-log}
 * and on the player's audit ("Audited by"). Every read of a player's private writing and every action on their
 * account is recorded, unthrottled (owner decision, 2026-12-02): the admin's power to moderate comes with a complete
 * trail.
 */
@Component
public class AdminAuditLog {
    /** What was done; the database CHECK lists the same values. */
    public enum Action {
        VIEW_USER, SEARCH_ACTIVITY, VIEW_ACTIVITY, DELETE_PLAYER, UNFREEZE, CLEAR_STRIKES, STRIKE_REPORT,
        DISMISS_REPORT,
        /** A page of the bet entry log, or its export: many players' typed bets, so no subject. */
        VIEW_BET_BOX, EXPORT_BET_BOX,
        /**
         * A page of sign-up requests (their emails; no subject), one approved (the new account is the subject) or one
         * declined (no subject and no detail: nothing is kept about someone who never joined).
         */
        VIEW_SIGNUP_REQUESTS, APPROVE_SIGNUP, DECLINE_SIGNUP;

        String value() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private final JdbcTemplate jdbc;

    AdminAuditLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Records one entry; {@code detail} is the search, filter or report it concerned (at most 200 characters). */
    public void record(Jwt admin, Action action, UUID subject, String detail) {
        String trimmed = detail == null || detail.isBlank() ? null
                : detail.length() > 200 ? detail.substring(0, 200) : detail;
        jdbc.update("""
                INSERT INTO admin_audit_log (id, admin_id, action, subject_id, query) VALUES (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), UUID.fromString(admin.getSubject()), action.value(), subject, trimmed);
    }

    public void record(Jwt admin, Action action, UUID subject) {
        record(admin, action, subject, null);
    }
}
