package com.p2picks.app.tables;

import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.points.Standings;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What tables do when an account stops being active (frozen or deleted). Callers hold the account's user lock
 * and run inside their transaction; this locks each affected table (users, then table, the documented order).
 *
 * <p>Host recovery: a table whose host is frozen or gone gets a new host, the member who joined earliest among
 * those still active (`HostSuccession`), announced in chat like any handover; a frozen host becomes a member. If nobody active is left, the table is archived
 * (former members keep read-only chat for 90 days), even with open bets, since no one could settle them.
 */
@Component
public class TableAccountChanges {
    private final JdbcTemplate jdbc;
    private final ChatMessageWriter chatMessages;
    private final Outbox outbox;
    private final HostSuccession succession;
    private final Standings standings;

    TableAccountChanges(JdbcTemplate jdbc, ChatMessageWriter chatMessages, Outbox outbox, HostSuccession succession,
                        Standings standings) {
        this.jdbc = jdbc;
        this.chatMessages = chatMessages;
        this.outbox = outbox;
        this.succession = succession;
        this.standings = standings;
    }

    /**
     * The account was frozen: it stays a member everywhere, but tables it hosted get a new host, and requests to or
     * from it are cancelled, waiting or declined, as a Closed setting would cancel them. So a host can't tell a freeze
     * from that setting by a request that still stands.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deactivated(UUID userId) {
        for (UUID table : hostedTables(userId)) {
            lockTable(table);
            recoverHost(table);
        }
        jdbc.update("""
                UPDATE table_invites SET status = 'CANCELLED'
                WHERE (user_id = ? OR from_id = ?) AND status IN ('PENDING', 'DECLINED')
                """, userId, userId);
    }

    /**
     * The account is being deleted: it leaves every current table, which records its standing there (its archived
     * memberships are dropped too), pending invitations to or from it are cancelled, and tables it hosted are
     * recovered. A host hands over first, as leaving does, so their standing is recorded with the new host; with
     * nobody active to take over, the table closes as a host's delete would: every member's standing in one session
     * and its card, then the table is archived.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(UUID userId) {
        List<HostedOrNot> tables = jdbc.query("""
                SELECT m.table_id, m.role = 'HOST' AS hosting FROM table_members m JOIN tables t ON t.id = m.table_id
                WHERE m.user_id = ? AND t.archived_at IS NULL ORDER BY m.table_id
                """, (rs, row) -> new HostedOrNot(rs.getObject("table_id", UUID.class), rs.getBoolean("hosting")),
                userId);
        for (HostedOrNot membership : tables) {
            UUID table = membership.tableId();
            lockTable(table);
            Optional<UUID> next = membership.hosting() ? succession.next(table, userId) : Optional.empty();
            if (next.isPresent()) succession.hand(table, userId, next.get());
            if (membership.hosting() && next.isEmpty()) {
                chatMessages.settlementCard(table, standings.recordSession(table, userId, Standings.Reason.CLOSED));
            } else {
                standings.recordMember(table, userId, Standings.Reason.LEFT);
            }
            jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, userId);
            chatMessages.system(table, "A member was removed");
            outbox.append(OutboxEvent.TABLE_MEMBER_REMOVED, table, Map.of("tableId", table, "removedUserId", userId));
            recoverHost(table);
        }
        jdbc.update("DELETE FROM table_members WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM table_archive_members WHERE user_id = ?", userId);
        jdbc.update("""
                UPDATE table_invites SET status = 'CANCELLED'
                WHERE (user_id = ? OR from_id = ?) AND status IN ('PENDING', 'DECLINED')
                """, userId, userId);
    }

    private record HostedOrNot(UUID tableId, boolean hosting) {}

    private List<UUID> hostedTables(UUID userId) {
        return jdbc.query("""
                SELECT m.table_id FROM table_members m JOIN tables t ON t.id = m.table_id
                WHERE m.user_id = ? AND m.role = 'HOST' AND t.archived_at IS NULL ORDER BY m.table_id
                """, (rs, row) -> rs.getObject("table_id", UUID.class), userId);
    }

    private void lockTable(UUID tableId) {
        jdbc.query("SELECT id FROM tables WHERE id = ? FOR UPDATE", rs -> { }, tableId);
    }

    /** Gives the table to its earliest-joined active member if its host is frozen or gone, or archives it. */
    private void recoverHost(UUID tableId) {
        Optional<HostSuccession.Host> host = succession.current(tableId);
        if (host.isPresent() && host.get().active()) return;
        UUID from = host.map(HostSuccession.Host::userId).orElse(null);
        Optional<UUID> next = succession.next(tableId, from);
        if (next.isPresent()) {
            succession.hand(tableId, from, next.get());
            return;
        }
        jdbc.update("""
                INSERT INTO table_archive_members (table_id, user_id)
                SELECT table_id, user_id FROM table_members WHERE table_id = ?
                ON CONFLICT DO NOTHING
                """, tableId);
        jdbc.update("UPDATE table_invites SET status = 'CANCELLED' WHERE table_id = ? AND status IN ('PENDING', 'DECLINED')", tableId);
        jdbc.update("UPDATE tables SET archived_at = clock_timestamp() WHERE id = ?", tableId);
        outbox.append(OutboxEvent.TABLE_ARCHIVED, tableId, Map.of("tableId", tableId));
    }
}
