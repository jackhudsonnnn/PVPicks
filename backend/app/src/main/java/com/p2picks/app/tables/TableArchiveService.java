package com.p2picks.app.tables;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.points.OpenBets;
import com.p2picks.app.points.Standings;
import com.p2picks.app.security.MutationAuthentication;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deleting a table (it's archived: members keep its History read-only for 90 days). It waits until no bet there is
 * open or in play, then records a final standing for every member as Settle table does, posted to the chat as its
 * last card (domain rules, "Starting points").
 */
@Service
class TableArchiveService {
    record Archive(UUID id, String name, String emoji, OffsetDateTime archivedAt, OffsetDateTime expiresAt) {}
    private record PreliminaryAccess(String role) {}
    static class OpenBetsHere extends Refusal {
        OpenBetsHere() {
            super(409, "table_archive_open_bets", "Bets here are still open or in play. Delete the table once they end.");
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
    private final OpenBets openBets;
    private final Standings standings;
    private final ChatMessageWriter chatMessages;
    private final Outbox outbox;

    TableArchiveService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
                        OpenBets openBets, Standings standings, ChatMessageWriter chatMessages, Outbox outbox) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.openBets = openBets;
        this.standings = standings;
        this.chatMessages = chatMessages;
        this.outbox = outbox;
    }

    List<Archive> list(Jwt jwt) {
        return jdbc.query("""
                SELECT a.id, a.name, a.emoji, a.archived_at, a.archived_at + interval '2160 hours' AS expires_at
                FROM table_archive_members member
                JOIN tables a ON a.id = member.table_id AND a.archived_at IS NOT NULL
                    AND a.archived_at + interval '2160 hours' > now()
                WHERE member.user_id = ?
                ORDER BY a.archived_at DESC, a.id
                """, (rs, row) -> new Archive(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getString("emoji"), rs.getObject("archived_at", OffsetDateTime.class),
                        rs.getObject("expires_at", OffsetDateTime.class)), UUID.fromString(jwt.getSubject()));
    }

    @Transactional
    public WriteOutcome archive(Jwt jwt, UUID tableId, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        List<PreliminaryAccess> access = jdbc.query("""
                SELECT member.role FROM users viewer
                LEFT JOIN table_members member ON member.table_id = ? AND member.user_id = viewer.id
                WHERE viewer.id = ?
                """, (rs, row) -> new PreliminaryAccess(rs.getString("role")),
                tableId, actor);
        if (access.getFirst().role() == null) throw Refusal.notFound("Table not found.");
        if (!access.getFirst().role().equals("HOST")) throw Refusal.forbidden("Only the host can delete a table.");
        List<UUID> members = memberIds(tableId);
        Map<UUID, String> statuses = authentication.lockActiveWithTargets(jwt, members);
        List<Boolean> tables = jdbc.query("SELECT archived_at IS NOT NULL FROM tables WHERE id = ? FOR UPDATE",
                (rs, row) -> rs.getBoolean(1), tableId);
        if (tables.isEmpty()) throw Refusal.notFound("Table not found.");
        List<UUID> lockedMembers = memberIds(tableId);
        if (!members.equals(lockedMembers)) throw new MembershipChanged();
        List<String> roles = jdbc.query("""
                SELECT role FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getString("role"), tableId, actor);
        if (roles.isEmpty()) throw Refusal.notFound("Table not found.");
        if (!roles.getFirst().equals("HOST")) throw Refusal.forbidden("Only the host can delete a table.");
        if (tables.getFirst() && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM table_archive_members WHERE table_id = ? AND user_id = ?)
                """, Boolean.class, tableId, actor))) throw Refusal.notFound("Table not found.");
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "table.archive.v1", tableId.toString());
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (tables.getFirst()) throw new AlreadyArchived();
        if (openBets.atTable(tableId)) throw new OpenBetsHere();
        UUID session = standings.recordSession(tableId, actor, Standings.Reason.CLOSED);
        chatMessages.settlementCard(tableId, session);

        jdbc.update("""
                INSERT INTO table_archive_members (table_id, user_id)
                SELECT table_id, user_id FROM table_members WHERE table_id = ?
                """, tableId);
        jdbc.update("UPDATE table_invites SET status = 'CANCELLED' WHERE table_id = ? AND status IN ('PENDING', 'DECLINED')", tableId);
        jdbc.update("UPDATE tables SET archived_at = clock_timestamp() WHERE id = ?", tableId);
        outbox.append(OutboxEvent.TABLE_ARCHIVED, tableId, Map.of("tableId", tableId));
        return WriteOutcome.DONE;
    }

    private List<UUID> memberIds(UUID tableId) {
        return jdbc.query("SELECT user_id FROM table_members WHERE table_id = ? ORDER BY user_id",
                (rs, row) -> rs.getObject("user_id", UUID.class), tableId);
    }
}
