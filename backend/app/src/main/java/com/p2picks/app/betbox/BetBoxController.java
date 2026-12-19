package com.p2picks.app.betbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.ApiErrors;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /bet-box}: whether typing a bet is offered, its length limit and its tips (worded from the server's real
 * defaults); {@code POST /tables/{tableId}/bet-box}: a typed bet read into the propose form's terms (never a bet), and
 * {@code POST /tables/{tableId}/bet-box/{entryId}/next-step}: what the player did with it, for the bet entry log.
 */
@RestController
class BetBoxController {
    private final BetBoxService service;

    BetBoxController(BetBoxService service) {
        this.service = service;
    }

    /** What the box shows: whether it's offered, the longest message, and five tips. */
    record Info(boolean available, int maxChars, java.util.List<String> tips) {}

    @GetMapping("/bet-box")
    Info info() {
        var limits = com.p2picks.app.bets.ProposalDrafts.LIMITS;
        return new Info(service.available(), BetBoxPipeline.MAX_CHARS, java.util.List.of(
                "Name the team or player and the number: \"Celtics -4.5\", \"Curry over 4.5 threes\". No number? "
                        + "It uses the suggested line.",
                "Say the points: \"for 2 points\", or \"4fun\" for none. Say nothing and it uses your last wager "
                        + "here (" + BetBoxPipeline.points(limits.wagerDefault()) + " the first time).",
                "Nicknames work: \"Joker\", \"SGA\", \"Niners\".",
                "Anything else becomes a custom question. Give the options (\"Sam, Priya or Max?\") or ask a yes/no.",
                "Read wrong? Pick the league or mode above and send it again. Nothing goes out until you tap Send."));
    }

    @PostMapping("/tables/{tableId}/bet-box")
    ResponseEntity<?> read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestBody JsonNode input) {
        JsonNode message = input.path("message");
        if (!message.isTextual()) return ApiErrors.error(400, "bad_request", "Type the bet you'd like to set up.");
        JsonNode hints = input.path("hints");
        if (!hints.isMissingNode() && !hints.isNull() && !hints.isObject()) return ApiErrors.unreadable();
        String league = text(hints.path("league"));
        String mode = text(hints.path("mode"));
        Integer window = hints.path("windowSec").canConvertToInt() && hints.path("windowSec").isIntegralNumber()
                ? hints.path("windowSec").intValue() : null;
        return ResponseEntity.ok(service.read(jwt, tableId, message.textValue(),
                new BetBoxPipeline.Hints(league, mode, window)));
    }

    @PostMapping("/tables/{tableId}/bet-box/{entryId}/next-step")
    ResponseEntity<?> nextStep(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @PathVariable UUID entryId, @RequestBody JsonNode input) {
        if (!input.path("step").isTextual()) return ApiErrors.unreadable();
        service.nextStep(jwt, tableId, entryId, input.path("step").textValue());
        return ResponseEntity.noContent().build();
    }

    private static String text(JsonNode node) {
        return node.isTextual() && !node.textValue().isBlank() ? node.textValue() : null;
    }
}
