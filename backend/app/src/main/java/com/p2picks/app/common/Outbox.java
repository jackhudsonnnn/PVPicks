package com.p2picks.app.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only publisher of domain events. An event is a PostgreSQL {@code NOTIFY} on {@value #CHANNEL}, sent inside the
 * transaction that makes the change it describes: PostgreSQL delivers it only if that transaction commits, after the
 * commit, in commit order, to every listening instance ({@code delivery.RealtimeListener}). Nothing is stored, so an
 * instance that isn't listening at that moment misses it; the only consumer is realtime, whose clients refetch when
 * they reconnect (ADR 0002).
 */
@Component
public class Outbox {
    public static final String CHANNEL = "p2picks_events";
    /** PostgreSQL refuses a notification payload of 8000 bytes or more; events carry IDs, so this is far off. */
    static final int MAX_BYTES = 7900;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public Outbox(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * @param aggregateId identifies what the event is about (see {@link OutboxEvent})
     * @param payload JSON object fields: strings, or numbers such as {@code BigInteger} cents
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(OutboxEvent event, Object aggregateId, Map<String, ?> payload) {
        ObjectNode envelope = json.createObjectNode()
                .put("id", UUID.randomUUID().toString())
                .put("aggregateType", event.aggregateType())
                .put("aggregateId", aggregateId.toString())
                .put("eventType", event.eventType())
                .put("createdAt", Instant.now().toString());
        envelope.set("payload", json.valueToTree(payload));
        String body;
        try {
            body = json.writeValueAsString(envelope);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unserializable event payload for " + event, exception);
        }
        if (body.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException("Event payload too large for " + event);
        }
        jdbc.query("SELECT pg_notify(?, ?)", rs -> null, CHANNEL, body);
    }
}
