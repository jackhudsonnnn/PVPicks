package com.p2picks.app.chat;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.security.MutationAuthentication;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChatSendService {
    private static final String OPERATION = "chat.message.send.v1";

    public record Submission(String kind, String content) {}
    public record Result(WriteOutcome outcome, ChatWindowService.Message message) {}

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final Outbox outbox;

    ChatSendService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            Outbox outbox) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.outbox = outbox;
    }

    @Transactional
    public Result send(Jwt jwt, UUID tableId, String key, Submission submission) {
        UUID userId = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        List<UUID> tables = jdbc.query("""
                SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> rs.getObject("id", UUID.class), tableId);
        if (tables.isEmpty()) throw Refusal.notFound("Table or message not found.");
        List<Boolean> permissions = jdbc.query("""
                SELECT CASE WHEN ? = 'text' THEN can_text ELSE can_send_gifs END AS allowed
                FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getBoolean("allowed"), submission.kind(), tableId, userId);
        if (permissions.isEmpty()) throw Refusal.notFound("Table or message not found.");
        if (!permissions.getFirst()) throw Refusal.forbidden("The host has turned off chat for you at this table.");
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, OPERATION,
                tableId + "|" + submission.kind() + "|" + submission.content(), IdempotencyGuard.SuccessStatus.CREATED);
        UUID messageId;
        OffsetDateTime createdAt;
        WriteOutcome outcome;
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            messageId = idempotency.responseReference(userId, key, OPERATION);
            List<OffsetDateTime> times = jdbc.query("""
                    SELECT created_at FROM chat_messages
                    WHERE id = ? AND table_id = ? AND author_id = ? AND kind = ?
                      AND (text = ? OR gif_id = ?) FOR SHARE
                    """, (rs, row) -> rs.getObject("created_at", OffsetDateTime.class),
                    messageId, tableId, userId, submission.kind(), submission.content(), submission.content());
            if (times.isEmpty()) throw Refusal.notFound("Table or message not found.");
            createdAt = times.getFirst();
            outcome = WriteOutcome.REPLAYED;
        } else {
            messageId = UUID.randomUUID();
            createdAt = jdbc.queryForObject("""
                    INSERT INTO chat_messages (id, table_id, kind, author_id, text, gif_id)
                    VALUES (?, ?, ?, ?, ?, ?) RETURNING created_at
                    """, OffsetDateTime.class, messageId, tableId, submission.kind(), userId,
                    submission.kind().equals("text") ? submission.content() : null,
                    submission.kind().equals("gif") ? submission.content() : null);
            if (createdAt == null) throw new IllegalStateException("Created chat message has no timestamp");
            idempotency.saveResponseReference(userId, key, OPERATION, messageId);
            outbox.append(OutboxEvent.CHAT_MESSAGE_CREATED, tableId,
                    Map.of("tableId", tableId, "messageId", messageId, "kind", submission.kind()));
            outcome = WriteOutcome.DONE;
        }
        return new Result(outcome, new ChatWindowService.Message(messageId, tableId, submission.kind(), createdAt,
                userId, submission.kind().equals("text") ? submission.content() : null,
                submission.kind().equals("gif") ? submission.content() : null, null, null, null, null, null, List.of()));
    }
}
