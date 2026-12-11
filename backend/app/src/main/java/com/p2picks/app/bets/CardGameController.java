package com.p2picks.app.bets;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A card game (Jackblack, Hold'em), whichever the bet is: the game as you may see it, your seat while the join window
 * is open, and your moves (domain rules, "Jackblack" and "Hold'em"). The rules' refusals are 409
 * {@code <mode>_refused} with the reason.
 */
@RestController
class CardGameController {
    private final CardGameModes modes;

    CardGameController(CardGameModes modes) {
        this.modes = modes;
    }

    /**
     * The game for a current member of its table (or a former member of an archived one); 404 for anyone else.
     */
    @GetMapping("/bets/{betId}/game")
    ResponseEntity<?> game(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId) {
        UUID userId = UUID.fromString(jwt.getSubject());
        Optional<CardGameMode> mode = modes.ofBet(betId, userId, true);
        if (mode.isEmpty()) return error(404, "not_found", BetRefusals.NOT_FOUND);
        return ResponseEntity.ok().body(mode.get().view(betId, userId));
    }

    @PutMapping("/bets/{betId}/game/seat")
    ResponseEntity<?> join(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RetryKey String key) {
        UUID userId = UUID.fromString(jwt.getSubject());
        modes.ofBet(betId, userId, false).orElseThrow(BetRefusals::notFound).join(jwt, betId, key);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/bets/{betId}/game/seat")
    ResponseEntity<?> leave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RetryKey String key) {
        UUID userId = UUID.fromString(jwt.getSubject());
        modes.ofBet(betId, userId, false).orElseThrow(BetRefusals::notFound).leave(jwt, betId, key);
        return ResponseEntity.noContent().build();
    }

    /** The mode's move: Jackblack {@code {action}}; Hold'em {@code {action}}, or {@code {action: "raise", amount}}. */
    @PostMapping("/bets/{betId}/game/actions")
    ResponseEntity<?> play(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RetryKey String key, @RequestBody JsonNode move) {
        // Members only, before the body is read: anyone else gets the 404 a missing bet gets.
        Optional<CardGameMode> mode = modes.ofBet(betId, UUID.fromString(jwt.getSubject()), false);
        if (mode.isEmpty()) return error(404, "not_found", BetRefusals.NOT_FOUND);
        try {
            mode.get().play(jwt, betId, move, key);
        return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException invalid) {
            return ApiErrors.unreadable();
        }
    }
}
