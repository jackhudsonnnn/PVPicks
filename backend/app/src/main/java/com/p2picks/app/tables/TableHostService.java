package com.p2picks.app.tables;

import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.security.MutationAuthentication;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The host hands the table to another member (owner decision, 2026-12-13: one host per table). */
@Service
class TableHostService {
    static class AlreadyHost extends Refusal {
        AlreadyHost() {
            super(409, "host_already", "You're already the host.");
        }
    }
    static class InactiveTarget extends Refusal {
        InactiveTarget() {
            super(409, "host_target_inactive", "Their account is frozen, so they can't host right now.");
        }
    }

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final HostSuccession succession;

    TableHostService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            HostSuccession succession) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.succession = succession;
    }

    @Transactional
    public WriteOutcome handOver(Jwt jwt, UUID tableId, UUID targetId, String key) {
        UUID actorId = UUID.fromString(jwt.getSubject());
        MutationAuthentication.PairStatus pair = authentication.lockActivePair(jwt, targetId);
        if (pair == MutationAuthentication.PairStatus.TARGET_UNAVAILABLE) throw Refusal.notFound("Table or member not found.");
        List<UUID> tables = jdbc.query("""
                SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), tableId);
        if (tables.isEmpty()) throw Refusal.notFound("Table or member not found.");
        List<Member> members = jdbc.query("""
                SELECT m.user_id, m.role, u.status = 'ACTIVE' AS active
                FROM table_members m JOIN users u ON u.id = m.user_id
                WHERE m.table_id = ? AND m.user_id IN (?, ?) ORDER BY m.user_id FOR UPDATE OF m
                """, (rs, row) -> new Member(rs.getObject("user_id", UUID.class), rs.getString("role"),
                        rs.getBoolean("active")), tableId, actorId, targetId);
        Member actor = members.stream().filter(member -> member.userId().equals(actorId)).findFirst().orElse(null);
        if (actor == null) throw Refusal.notFound("Table or member not found.");
        // Claimed before the host check, so a retry of a handover that went through replays instead of being refused.
        IdempotencyGuard.Claim claim = idempotency.claim(actorId, key, "table.host.hand.v1", tableId + "|" + targetId);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (!actor.role().equals("HOST")) throw Refusal.forbidden("Only the host can hand over hosting.");
        if (actorId.equals(targetId)) throw new AlreadyHost();
        Member target = members.stream().filter(member -> member.userId().equals(targetId)).findFirst().orElse(null);
        if (target == null) throw Refusal.notFound("Table or member not found.");
        if (!target.active()) throw new InactiveTarget();
        succession.hand(tableId, actorId, targetId);
        return WriteOutcome.DONE;
    }

    private record Member(UUID userId, String role, boolean active) {}
}
