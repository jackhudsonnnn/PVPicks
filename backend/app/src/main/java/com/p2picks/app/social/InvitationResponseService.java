package com.p2picks.app.social;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.MembershipLimits;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.security.MutationAuthentication;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InvitationResponseService {

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final SocialRelationshipQueries relationships;
    private final IdempotencyGuard idempotency;
    private final Outbox outbox;
    private final ChatMessageWriter chatMessages;

    InvitationResponseService(JdbcTemplate jdbc, MutationAuthentication authentication,
            SocialRelationshipQueries relationships, IdempotencyGuard idempotency, Outbox outbox,
            ChatMessageWriter chatMessages) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.relationships = relationships;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.chatMessages = chatMessages;
    }

    /** The invitation can't be answered any more; its cancelled or expired status still commits. */
    public static class Stale extends Refusal {
        public Stale() {
            super(409, "invite_unavailable", "That invitation isn't available anymore.");
        }
    }

    @Transactional(noRollbackFor = Stale.class)
    public WriteOutcome respond(Jwt jwt, UUID invitationId, boolean accept, String key) {
        UUID userId = UUID.fromString(jwt.getSubject());
        List<Invitation> hints = jdbc.query("""
                SELECT from_id, table_id, status FROM table_invites WHERE id = ? AND user_id = ?
                """, (rs, row) -> new Invitation(rs.getObject("from_id", UUID.class),
                        rs.getObject("table_id", UUID.class), rs.getString("status")), invitationId, userId);
        if (hints.isEmpty()) {
            if (!authentication.lockActive(jwt)) return WriteOutcome.UNAUTHORIZED;
            return WriteOutcome.NOT_FOUND;
        }
        Invitation hint = hints.getFirst();
        MutationAuthentication.PairStatus pair = authentication.lockActivePair(jwt, hint.sender());
        if (pair == MutationAuthentication.PairStatus.UNAUTHORIZED) return WriteOutcome.UNAUTHORIZED;
        if (pair == MutationAuthentication.PairStatus.TARGET_UNAVAILABLE) return WriteOutcome.NOT_FOUND;
        List<UUID> tables = jdbc.query("""
                SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), hint.table());
        if (tables.isEmpty()) return WriteOutcome.NOT_FOUND;
        // A request past its lifetime is expired, whatever its stored status says (the hourly job may not have run).
        List<Invitation> locked = jdbc.query("""
                SELECT from_id, table_id,
                       CASE WHEN %s THEN 'EXPIRED' ELSE status END AS status
                FROM table_invites i WHERE id = ? AND user_id = ? FOR UPDATE
                """.formatted(MembershipLimits.LAPSED), (rs, row) -> new Invitation(rs.getObject("from_id", UUID.class),
                        rs.getObject("table_id", UUID.class), rs.getString("status")), invitationId, userId);
        if (locked.isEmpty()) return WriteOutcome.NOT_FOUND;
        Invitation invitation = locked.getFirst();
        if (!invitation.sender().equals(hint.sender()) || !invitation.table().equals(hint.table())) {
            throw new IllegalStateException("Invitation identity changed during response");
        }
        boolean member = isMember(invitation.table(), userId);
        if (relationships.blocked(userId, invitation.sender())
                || invitation.status().equals("PENDING") && member
                || invitation.status().equals("ACCEPTED") && !member) {
            return WriteOutcome.NOT_FOUND;
        }
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "invitation.respond.v1",
                invitationId + "|" + accept);
        if (claim == IdempotencyGuard.Claim.CONFLICT) return WriteOutcome.CONFLICT;
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (!invitation.status().equals("PENDING")
                || !eligible(invitation.table(), userId, invitation.sender())) {
            if (invitation.status().equals("PENDING")) {
                jdbc.update("UPDATE table_invites SET status = 'CANCELLED' WHERE id = ?", invitationId);
            } else if (invitation.status().equals("EXPIRED")) {
                jdbc.update("UPDATE table_invites SET status = 'EXPIRED' WHERE id = ?", invitationId);
            }
            idempotency.discardNewClaim(userId, key);
            throw new Stale();
        }
        // Membership limits, counted under the user and table locks taken above. The request stays waiting, so it
        // can be accepted after leaving a table or once the table has room.
        if (accept && MembershipLimits.tables(jdbc, userId) >= MembershipLimits.TABLES_PER_USER) {
            throw new Refusal(409, "table_limit", MembershipLimits.TABLE_LIMIT_MESSAGE);
        }
        if (accept && MembershipLimits.members(jdbc, invitation.table()) >= MembershipLimits.MEMBERS_PER_TABLE) {
            throw new Refusal(409, "table_full", MembershipLimits.TABLE_FULL_MESSAGE);
        }
        jdbc.update("UPDATE table_invites SET status = ? WHERE id = ?",
                accept ? "ACCEPTED" : "DECLINED", invitationId);
        if (accept) {
            jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')",
                    invitation.table(), userId);
            String username = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT username::text FROM users WHERE id = ?", String.class, userId));
            outbox.append(OutboxEvent.TABLE_MEMBER_JOINED, invitation.table(),
                    Map.of("tableId", invitation.table(), "userId", userId));
            chatMessages.system(invitation.table(), username + " joined the table");
        }
        return WriteOutcome.DONE;
    }

    private boolean isMember(UUID table, UUID user) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM table_members WHERE table_id = ? AND user_id = ?)
                """, Boolean.class, table, user));
    }

    private boolean eligible(UUID table, UUID invitee, UUID sender) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM table_members WHERE table_id = ? AND user_id = ? AND role = 'HOST')
                    AND EXISTS (SELECT 1 FROM follows WHERE follower_id = ? AND followee_id = ?)
                    AND (CASE WHEN EXISTS (SELECT 1 FROM follows WHERE follower_id = ? AND followee_id = ?)
                        THEN COALESCE((SELECT friends FROM invite_preferences WHERE user_id = ?), 'open')
                        ELSE COALESCE((SELECT following FROM invite_preferences WHERE user_id = ?), 'request')
                        END) <> 'closed'
                """, Boolean.class, table, sender, invitee, sender, sender, invitee, invitee, invitee));
    }

    private record Invitation(UUID sender, UUID table, String status) {}
}
