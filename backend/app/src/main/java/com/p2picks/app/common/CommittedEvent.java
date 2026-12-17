package com.p2picks.app.common;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * An {@link Outbox} event after its transaction committed, as every instance hears it: published as a Spring event
 * by {@code delivery.RealtimeListener}, in commit order, before realtime clients are told to refetch. Listen for it to
 * drop a per-instance cache that the event makes stale.
 *
 * @param envelope {@code id}, {@code aggregateType}, {@code aggregateId}, {@code eventType}, {@code createdAt} and
 *                 {@code payload}
 */
public record CommittedEvent(JsonNode envelope) {
    public String eventType() {
        return envelope.path("eventType").asText();
    }

    public JsonNode payload() {
        return envelope.path("payload");
    }
}
