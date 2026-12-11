package com.p2picks.app.tables;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.settlement.TableSettlementGuard;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TableArchiveService {
    record Archive(UUID id, String name, String emoji, OffsetDateTime archivedAt, OffsetDateTime expiresAt) {}
    record ListResult(boolean authenticated, List<Archive> archives) {}
    private record PreliminaryAccess(String role) {}
    static class UnsettledBets extends Refusal {
        UnsettledBets() {
            super(409, "table_archive_unsettled", "The table can't be deleted while bets are active, pending or awaiting points settlement.");
        }
    }
    static class MembershipChanged extends Refusal {
        MembershipChanged() {
            super(409, "table_archive_membership_changed", "Membership changed while deleting. Try again.");
        }
    }
    static class AlreadyArchived extends Refusal {
        AlreadyArchived() {
            super(404, "not_found", "Table not found.");
        }
    }

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final QuickPickSubscriptions subscriptions;
    private final TableSettlementGuard settlementGuard;
    private final Outbox outbox;

    TableArchiveService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            QuickPickSubscriptions subscriptions, TableSettlementGuard settlementGuard, Outbox outbox) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.subscriptions = subscriptions;
        this.settlementGuard = settlementGuard;
        this.outbox = outbox;
    }

    ListResult list(Jwt jwt) {
        return jdbc.query("""
                SELECT a.id, a.name, a.emoji, a.archived_at, a.archived_at + interval '2160 hours' AS expires_at
                FROM auth_sessions session JOIN users viewer ON viewer.id = session.user_id
                LEFT JOIN table_archive_members member ON member.user_id = viewer.id
                LEFT JOIN tables a ON a.id = member.table_id AND a.archived_at IS NOT NULL
                    AND a.archived_at + interval '2160 hours' > now()
                WHERE session.id = ? AND viewer.id = ? AND session.revoked_at IS NULL
                    AND session.expires_at > now() AND viewer.status = 'ACTIVE'
                ORDER BY a.archived_at DESC, a.id
                """, rs -> {
                    if (!rs.next()) return new ListResult(false, List.of());
                    var archives = new java.util.ArrayList<Archive>();
                    do {
                        UUID id = rs.getObject("id", UUID.class);
                        if (id != null) archives.add(new Archive(id, rs.getString("name"), rs.getString("emoji"),
                                rs.getObject("archived_at", OffsetDateTime.class),
                                rs.getObject("expires_at", OffsetDateTime.class)));
                    } while (rs.next());
                    return new ListResult(true, List.copyOf(archives));
                }, UUID.fromString(jwt.getId()), UUID.fromString(jwt.getSubject()));
    }

    @Transactional
    public WriteOutcome archive(Jwt jwt, UUID tableId, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        List<PreliminaryAccess> access = jdbc.query("""
                SELECT member.role FROM auth_sessions session JOIN users viewer ON viewer.id = session.user_id
                LEFT JOIN table_members member ON member.table_id = ? AND member.user_id = viewer.id
                WHERE session.id = ? AND viewer.id = ? AND session.revoked_at IS NULL
                    AND session.expires_at > clock_timestamp() AND viewer.status = 'ACTIVE'
                """, (rs, row) -> new PreliminaryAccess(rs.getString("role")),
                tableId, UUID.fromString(jwt.getId()), actor);
        if (access.isEmpty()) return WriteOutcome.UNAUTHORIZED;
        if (access.getFirst().role() == null) return WriteOutcome.NOT_FOUND;
        if (!access.getFirst().role().equals("HOST")) return WriteOutcome.FORBIDDEN;
        List<UUID> members = memberIds(tableId);
        Map<UUID, String> statuses = authentication.lockActiveWithTargets(jwt, members);
        if (statuses == null) return WriteOutcome.UNAUTHORIZED;
        List<Boolean> tables = jdbc.query("SELECT archived_at IS NOT NULL FROM tables WHERE id = ? FOR UPDATE",
                (rs, row) -> rs.getBoolean(1), tableId);
        if (tables.isEmpty()) return WriteOutcome.NOT_FOUND;
        List<UUID> lockedMembers = memberIds(tableId);
        if (!members.equals(lockedMembers)) throw new MembershipChanged();
        List<String> roles = jdbc.query("""
                SELECT role FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getString("role"), tableId, actor);
        if (roles.isEmpty()) return WriteOutcome.NOT_FOUND;
        if (!roles.getFirst().equals("HOST")) return WriteOutcome.FORBIDDEN;
        if (tables.getFirst() && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM table_archive_members WHERE table_id = ? AND user_id = ?)
                """, Boolean.class, tableId, actor))) return WriteOutcome.NOT_FOUND;
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "table.archive.v1", tableId.toString());
        if (claim == IdempotencyGuard.Claim.CONFLICT) return WriteOutcome.CONFLICT;
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (tables.getFirst()) throw new AlreadyArchived();
        boolean blocked = settlementGuard.hasUnsettledBets(tableId);
        if (blocked) throw new UnsettledBets();

        jdbc.update("""
                INSERT INTO table_archive_members (table_id, user_id)
                SELECT table_id, user_id FROM table_members WHERE table_id = ?
                """, tableId);
        jdbc.update("UPDATE table_invites SET status = 'CANCELLED' WHERE table_id = ? AND status = 'PENDING'", tableId);
        subscriptions.disconnect(tableId, true);
        jdbc.update("""
                UPDATE tables SET archived_at = clock_timestamp(), quickpicks_enabled = false, quickpick_sharing = false
                WHERE id = ?
                """, tableId);
        outbox.append(OutboxEvent.TABLE_ARCHIVED, tableId, Map.of("tableId", tableId));
        return WriteOutcome.DONE;
    }

    private List<UUID> memberIds(UUID tableId) {
        return jdbc.query("SELECT user_id FROM table_members WHERE table_id = ? ORDER BY user_id",
                (rs, row) -> rs.getObject("user_id", UUID.class), tableId);
    }
}
