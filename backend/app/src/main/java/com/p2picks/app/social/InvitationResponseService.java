package com.p2picks.app.social;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.MembershipLimits;
import com.p2picks.app.security.MutationAuthentication;
import java.util.List;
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
    private final TableJoin tableJoin;

    InvitationResponseService(JdbcTemplate jdbc, MutationAuthentication authentication,
            SocialRelationshipQueries relationships, IdempotencyGuard idempotency, TableJoin tableJoin) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.relationships = relationships;
        this.idempotency = idempotency;
        this.tableJoin = tableJoin;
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
            authentication.lockActive(jwt);
            throw Refusal.notFound("That invitation isn't available anymore.");
        }
        Invitation hint = hints.getFirst();
        MutationAuthentication.PairStatus pair = authentication.lockActivePair(jwt, hint.sender());
        if (pair == MutationAuthentication.PairStatus.TARGET_UNAVAILABLE) throw Refusal.notFound("That invitation isn't available anymore.");
        List<UUID> tables = jdbc.query("""
                SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), hint.table());
        if (tables.isEmpty()) throw Refusal.notFound("That invitation isn't available anymore.");
        // A request past its lifetime is expired, whatever its stored status says (the hourly job may not have run).
        List<Invitation> locked = jdbc.query("""
                SELECT from_id, table_id,
                       CASE WHEN %s THEN 'EXPIRED' ELSE status END AS status
                FROM table_invites i WHERE id = ? AND user_id = ? FOR UPDATE
                """.formatted(MembershipLimits.LAPSED), (rs, row) -> new Invitation(rs.getObject("from_id", UUID.class),
                        rs.getObject("table_id", UUID.class), rs.getString("status")), invitationId, userId);
        if (locked.isEmpty()) throw Refusal.notFound("That invitation isn't available anymore.");
        Invitation invitation = locked.getFirst();
        if (!invitation.sender().equals(hint.sender()) || !invitation.table().equals(hint.table())) {
            throw new IllegalStateException("Invitation identity changed during response");
        }
        boolean member = isMember(invitation.table(), userId);
        if (relationships.blocked(userId, invitation.sender())
                || invitation.status().equals("PENDING") && member
                || invitation.status().equals("ACCEPTED") && !member) {
            throw Refusal.notFound("That invitation isn't available anymore.");
        }
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "invitation.respond.v1",
                invitationId + "|" + accept);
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
        // At a membership limit this refuses and rolls back, so the request stays waiting and can be accepted after
        // leaving a table or once the table has room.
        if (accept) tableJoin.join(invitation.table(), userId);
        jdbc.update("UPDATE table_invites SET status = ? WHERE id = ?",
                accept ? "ACCEPTED" : "DECLINED", invitationId);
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
                    AND table_invite_mode(?, ?) NOT IN ('none', 'closed')
                """, Boolean.class, table, sender, invitee, sender));
    }

    private record Invitation(UUID sender, UUID table, String status) {}
}
