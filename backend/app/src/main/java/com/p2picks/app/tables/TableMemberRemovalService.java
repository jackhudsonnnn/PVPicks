package com.p2picks.app.tables;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.settlement.TableSettlementGuard;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TableMemberRemovalService {
    static class UnsettledBets extends Refusal {
        UnsettledBets() {
            super(409, "member_removal_unsettled", "Members can't be removed while bets are active, pending or awaiting points settlement.");
        }
    }
    static class LeaveUnsettled extends Refusal {
        LeaveUnsettled() {
            super(409, "member_leave_unsettled", "You can't leave while bets here are active, pending or awaiting points settlement.");
        }
    }
    static class LastPlayer extends Refusal {
        LastPlayer() {
            super(409, "member_leave_last", "Nobody else here could host, so delete the table instead of leaving.");
        }
    }
    static class MissingTarget extends Refusal {
        MissingTarget() {
            super(404, "not_found", "Table or member not found.");
        }
    }

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final ChatMessageWriter chatMessages;
    private final TableSettlementGuard settlementGuard;
    private final Outbox outbox;
    private final HostSuccession succession;

    TableMemberRemovalService(JdbcTemplate jdbc, MutationAuthentication authentication,
            IdempotencyGuard idempotency, ChatMessageWriter chatMessages, TableSettlementGuard settlementGuard,
            Outbox outbox, HostSuccession succession) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.chatMessages = chatMessages;
        this.settlementGuard = settlementGuard;
        this.outbox = outbox;
        this.succession = succession;
    }

    /**
     * Removes {@code targetId} from the table: the host removing a member, or anyone removing themselves, which is
     * leaving (owner decision, 2026-12-13). Either waits until no bet there is open or awaiting points settlement.
     */

    @Transactional
    public WriteOutcome remove(Jwt jwt, UUID tableId, UUID targetId, String key) {
        UUID actorId = UUID.fromString(jwt.getSubject());
        MutationAuthentication.PairStatus pair = authentication.lockActivePair(jwt, targetId);
        if (pair == MutationAuthentication.PairStatus.TARGET_UNAVAILABLE) throw Refusal.notFound("Table or member not found.");
        List<UUID> tables = jdbc.query("""
                SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), tableId);
        if (tables.isEmpty()) throw Refusal.notFound("Table or member not found.");
        if (actorId.equals(targetId)) return leave(tableId, actorId, key);
        List<Member> members = jdbc.query("""
                SELECT user_id, role FROM table_members
                WHERE table_id = ? AND user_id IN (?, ?) ORDER BY user_id FOR UPDATE
                """, (rs, row) -> new Member(rs.getObject("user_id", UUID.class), rs.getString("role")),
                tableId, actorId, targetId);
        Member actor = members.stream().filter(member -> member.userId().equals(actorId)).findFirst().orElse(null);
        if (actor == null) throw Refusal.notFound("Table or member not found.");
        if (!actor.role().equals("HOST")) throw Refusal.forbidden("Only the host can remove members.");

        IdempotencyGuard.Claim claim = idempotency.claim(actorId, key, "table.member.remove.v1",
                tableId + "|" + targetId);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        Member target = members.stream().filter(member -> member.userId().equals(targetId)).findFirst().orElse(null);
        if (target == null) throw new MissingTarget();
        boolean blocked = settlementGuard.hasUnsettledBets(tableId);
        if (blocked) throw new UnsettledBets();

        jdbc.update("""
                UPDATE table_invites SET status = 'CANCELLED'
                WHERE table_id = ? AND status IN ('PENDING', 'DECLINED') AND (from_id = ? OR user_id = ?)
                """, tableId, targetId, targetId);
        int deleted = jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", tableId, targetId);
        if (deleted != 1) throw new IllegalStateException("Locked table member disappeared");
        chatMessages.system(tableId, "A member was removed");
        outbox.append(OutboxEvent.TABLE_MEMBER_REMOVED, tableId,
                Map.of("tableId", tableId, "removedUserId", targetId));
        return WriteOutcome.DONE;
    }

    /**
     * You leave the table. Your bets, ledger and receipts stay. If you're the host, the member with the most seniority
     * takes over first; if nobody active is left to, the host deletes the table instead.
     */
    private WriteOutcome leave(UUID tableId, UUID userId, String key) {
        // Claimed before the membership check, so a retry of a leave that went through replays instead of a 404.
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, "table.member.leave.v1", tableId.toString());
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        List<String> roles = jdbc.query("""
                SELECT role FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getString("role"), tableId, userId);
        if (roles.isEmpty()) throw Refusal.notFound("Table or member not found.");
        if (settlementGuard.hasUnsettledBets(tableId)) throw new LeaveUnsettled();
        if (roles.getFirst().equals("HOST")) {
            UUID next = succession.next(tableId, userId).orElseThrow(LastPlayer::new);
            succession.hand(tableId, userId, next);
        }
        jdbc.update("""
                UPDATE table_invites SET status = 'CANCELLED'
                WHERE table_id = ? AND status IN ('PENDING', 'DECLINED') AND (from_id = ? OR user_id = ?)
                """, tableId, userId, userId);
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", tableId, userId);
        chatMessages.attributedSystem(tableId, "A member left", "member_left", userId);
        outbox.append(OutboxEvent.TABLE_MEMBER_REMOVED, tableId, Map.of("tableId", tableId, "removedUserId", userId));
        return WriteOutcome.DONE;
    }

    private record Member(UUID userId, String role) {}
}
