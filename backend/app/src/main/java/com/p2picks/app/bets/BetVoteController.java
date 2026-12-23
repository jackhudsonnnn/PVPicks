package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.Refusal;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BetVoteController {
    private final BetVoteService votes;

    BetVoteController(BetVoteService votes) {
        this.votes = votes;
    }

    /** Your thumb on a bet: up, down, or null to clear it. A repeat leaves the same state, so it takes no retry key. */
    @PutMapping("/bets/{betId}/vote")
    ResponseEntity<?> vote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId, @RequestBody JsonNode input) {
        votes.vote(jwt, betId, parse(input));
        return ResponseEntity.noContent().build();
    }

    /** {@code {"vote": "up" | "down" | null}} and nothing else, as -1, 0 or 1. */
    static int parse(JsonNode input) {
        if (input == null || !input.isObject() || input.size() != 1 || !input.has("vote")) throw bad();
        JsonNode vote = input.get("vote");
        if (vote.isNull()) return 0;
        if (vote.isTextual() && vote.asText().equals("up")) return 1;
        if (vote.isTextual() && vote.asText().equals("down")) return -1;
        throw bad();
    }

    private static Refusal bad() {
        return new Refusal(400, "bad_request", "Vote up, down or null.");
    }
}
