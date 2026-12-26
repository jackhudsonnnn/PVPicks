package com.p2picks.app.social;

import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.MembershipLimits;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.common.Refusal;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A player joins a table by their own choice, accepting a request or a share link: the membership limits, the
 * membership, its event and the chat line. Callers hold the player's user lock and the table's lock, and have checked
 * that the player may join and isn't a member yet.
 */
@Component
class TableJoin {
    private final JdbcTemplate jdbc;
    private final Outbox outbox;
    private final ChatMessageWriter chatMessages;

    TableJoin(JdbcTemplate jdbc, Outbox outbox, ChatMessageWriter chatMessages) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.chatMessages = chatMessages;
    }

    /** Refused at either membership limit, which leaves the request or link as it was. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void join(UUID table, UUID user) {
        if (MembershipLimits.tables(jdbc, user) >= MembershipLimits.TABLES_PER_USER) {
            throw new Refusal(409, "table_limit", MembershipLimits.TABLE_LIMIT_MESSAGE);
        }
        if (MembershipLimits.members(jdbc, table) >= MembershipLimits.MEMBERS_PER_TABLE) {
            throw new Refusal(409, "table_full", MembershipLimits.TABLE_FULL_MESSAGE);
        }
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, user);
        String username = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT username::text FROM users WHERE id = ?", String.class, user));
        outbox.append(OutboxEvent.TABLE_MEMBER_JOINED, table, Map.of("tableId", table, "userId", user));
        chatMessages.system(table, username + " joined the table");
    }
}
