package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.List;

/**
 * A sports bet as its mode judges it: the mode, whether overtime counts, the choices in the order the proposal built
 * them, when it started counting ({@code lockedAt}: lock, moved to the bet's start by resolution; null while picks
 * are open) and its stored {@code config}. Each mode reads its own settings from {@code config}
 * ({@link SportsMode}), so a new mode adds no fields here.
 */
record SportsBet(String mode, boolean includesOvertime, List<String> choices, Instant lockedAt, JsonNode config) {
    SportsBet {
        choices = List.copyOf(choices);
        if (config == null) config = JsonNodeFactory.instance.objectNode();
    }

    SportsMode definition() {
        return SportsModes.of(mode);
    }

    /** Copy counting from {@code start}. */
    SportsBet countedFrom(Instant start) {
        return new SportsBet(mode, includesOvertime, choices, start, config);
    }

    /** The choice at {@code index}, as a winner. */
    SportsOutcome.Result.Winner winner(int index) {
        return new SportsOutcome.Result.Winner(choices.get(index));
    }
}
