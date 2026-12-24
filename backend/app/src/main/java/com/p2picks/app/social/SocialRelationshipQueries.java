package com.p2picks.app.social;

import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class SocialRelationshipQueries {
    private final JdbcTemplate jdbc;

    SocialRelationshipQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean blocked(UUID first, UUID second) {
        Boolean blocked = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM blocks WHERE
                    (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?))
                """, Boolean.class, first, second, second, first);
        return Objects.requireNonNull(blocked, "Block query returned null");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelIneligibleForRecipient(UUID recipient) {
        jdbc.update("""
                UPDATE table_invites i SET status = 'CANCELLED'
                WHERE i.user_id = ? AND i.status IN ('PENDING', 'DECLINED') AND (
                    NOT EXISTS (SELECT 1 FROM table_members m
                        WHERE m.table_id = i.table_id AND m.user_id = i.from_id AND m.role = 'HOST')
                    OR table_invite_mode(i.user_id, i.from_id) IN ('none', 'closed'))
                """, recipient);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelIneligibleForPair(UUID actor, UUID other) {
        // A follow change by `actor`. Their own requests to `other` are cancelled once ineligible, but a decline of
        // theirs stays (as DECLINED, never shown or accepted while ineligible), so a host can't unfollow and follow
        // again to ask a decliner before its 30 days (security review, 2026-12-23). The other's requests, waiting
        // or declined, go once ineligible.
        jdbc.update("""
                UPDATE table_invites i SET status = 'CANCELLED'
                WHERE ((i.from_id = ? AND i.user_id = ? AND i.status = 'PENDING')
                    OR (i.from_id = ? AND i.user_id = ? AND i.status IN ('PENDING', 'DECLINED')))
                    AND table_invite_mode(i.user_id, i.from_id) IN ('none', 'closed')
                """, actor, other, other, actor);
    }
}
