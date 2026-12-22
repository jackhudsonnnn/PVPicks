package com.p2picks.app.suggestions;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.JsonBodies;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /tables/{tableId}/suggestions}: the next page of the table's suggested bets for this feed session (a POST:
 * each page records what it served); {@code POST /tables/{tableId}/suggestions/seen}: how long tickets were on screen.
 * Never creates a bet: sending one is an ordinary proposal with its {@code suggestionId}.
 */
@RestController
class SuggestionController {
    private final SuggestionService service;

    SuggestionController(SuggestionService service) {
        this.service = service;
    }

    /** One feed session (an opening of the feed) and its filters; a filter left out or null is Any. */
    record PageBody(@JsonProperty(required = true) UUID session, String league, String gameId, String mode) {}

    record SeenBody(@JsonProperty(required = true) List<SeenItem> items) {}

    record SeenItem(@JsonProperty(required = true) UUID suggestionId, @JsonProperty(required = true) int seenMs) {}

    @PostMapping("/tables/{tableId}/suggestions")
    SuggestionService.Page page(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestBody JsonNode input) {
        PageBody body = JsonBodies.read(input, PageBody.class);
        service.countPage(jwt);
        return service.page(jwt, tableId, body.session(),
                new SuggestionService.Filters(blankless(body.league()), blankless(body.gameId()),
                        blankless(body.mode())));
    }

    @PostMapping("/tables/{tableId}/suggestions/seen")
    ResponseEntity<Void> seen(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestBody JsonNode input) {
        SeenBody body = JsonBodies.read(input, SeenBody.class);
        service.seen(jwt, tableId, body.items().stream()
                .map(item -> new SuggestionService.Seen(item.suggestionId(), item.seenMs())).toList());
        return ResponseEntity.noContent().build();
    }

    private static String blankless(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
