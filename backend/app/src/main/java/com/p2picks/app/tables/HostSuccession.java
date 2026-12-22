package com.p2picks.app.tables;

import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who hosts a table: exactly one member (owner decision, 2026-12-13; `table_members_one_host_idx`). The host hands it
 * to someone, or, when the host leaves, is frozen or is deleted, it goes to the member with the most seniority: the
 * earliest-joined active player (`joined_at`, then user id). Callers hold the table's lock.
 */
@Component
class HostSuccession {
    private final JdbcTemplate jdbc;
    private final Outbox outbox;
    private final ChatMessageWriter chatMessages;

    HostSuccession(JdbcTemplate jdbc, Outbox outbox, ChatMessageWriter chatMessages) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.chatMessages = chatMessages;
    }

    /** Who would take over if {@code leaving} went: the most senior active player other than them. */
    Optional<UUID> next(UUID tableId, UUID leaving) {
        return jdbc.query("""
                SELECT m.user_id FROM table_members m JOIN users u ON u.id = m.user_id
                WHERE m.table_id = ? AND m.user_id IS DISTINCT FROM ?::uuid
                  AND u.status = 'ACTIVE' AND u.role = 'PLAYER'
                ORDER BY m.joined_at, m.user_id LIMIT 1
                """, (rs, row) -> rs.getObject("user_id", UUID.class), tableId, leaving).stream().findFirst();
    }

    /**
     * Makes {@code to} the host in place of {@code from} (null when the old host's membership is already gone). The
     * old host becomes a member, keeping every permission, and their pending invitations for the table are cancelled;
     * the new host gets every permission. Announced in chat by name.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void hand(UUID tableId, UUID from, UUID to) {
        if (from != null) {
            jdbc.update("UPDATE table_members SET role = 'MEMBER' WHERE table_id = ? AND user_id = ? AND role = 'HOST'",
                    tableId, from);
            jdbc.update("""
                    UPDATE table_invites SET status = 'CANCELLED'
                    WHERE table_id = ? AND from_id = ? AND status IN ('PENDING', 'DECLINED')
                    """, tableId, from);
        }
        int promoted = jdbc.update("""
                UPDATE table_members SET role = 'HOST', can_bet = true, can_text = true,
                    can_react = true, can_send_gifs = true, can_poll = true WHERE table_id = ? AND user_id = ?
                """, tableId, to);
        if (promoted != 1) throw new IllegalStateException("New host is not a member");
        outbox.append(OutboxEvent.TABLE_HOST_CHANGED, tableId, Map.of("tableId", tableId));
        chatMessages.attributedSystem(tableId, "A member is now the host", "host_changed", to);
    }

    /** The table's host and whether their account is active; empty once the host's membership is gone. */
    Optional<Host> current(UUID tableId) {
        List<Host> hosts = jdbc.query("""
                SELECT m.user_id, u.status = 'ACTIVE' AS active FROM table_members m JOIN users u ON u.id = m.user_id
                WHERE m.table_id = ? AND m.role = 'HOST' FOR UPDATE OF m
                """, (rs, row) -> new Host(rs.getObject("user_id", UUID.class), rs.getBoolean("active")), tableId);
        return hosts.stream().findFirst();
    }

    record Host(UUID userId, boolean active) {}
}
