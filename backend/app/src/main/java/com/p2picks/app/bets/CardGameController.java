package com.p2picks.app.bets;

import static com.p2picks.app.common.ApiErrors.error;
import static com.p2picks.app.common.ApiErrors.unauthorized;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.WriteOutcome;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * A card game (Jackblack, Hold'em), whichever the bet is: the game as you may see it, your seat while the join window
 * is open, and your moves (domain rules, "Jackblack" and "Hold'em"). The rules' refusals are 409
 * {@code <mode>_refused} with the reason.
 */
@RestController
class CardGameController {
    private static final String NOT_FOUND = BetMutationController.NOT_FOUND;
    private final CardGameModes modes;
    private final JdbcTemplate jdbc;

    CardGameController(CardGameModes modes, JdbcTemplate jdbc) {
        this.modes = modes;
        this.jdbc = jdbc;
    }

    /**
     * The game for a current member of its table (or a former member of an archived one); 401 for a dead session, 404
     * for anyone else.
     */
    @GetMapping("/bets/{betId}/game")
    ResponseEntity<?> game(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId) {
        UUID userId = UUID.fromString(jwt.getSubject());
        Boolean session = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM auth_sessions s JOIN users u ON u.id = s.user_id
                    WHERE s.id = ? AND u.id = ? AND s.revoked_at IS NULL AND s.expires_at > now()
                      AND u.status = 'ACTIVE')
                """, Boolean.class, UUID.fromString(jwt.getId()), userId);
        if (!Boolean.TRUE.equals(session)) return unauthorized();
        Optional<CardGameMode> mode = modes.ofBet(betId, userId, true);
        if (mode.isEmpty()) return error(404, "not_found", NOT_FOUND);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mode.get().view(betId, userId));
    }

    @PutMapping("/bets/{betId}/game/seat")
    ResponseEntity<?> join(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        UUID userId = UUID.fromString(jwt.getSubject());
        return modes.ofBet(betId, userId, false).map(mode -> mode.join(jwt, betId, key)).orElse(WriteOutcome.NOT_FOUND)
                .noContent(NOT_FOUND);
    }

    @DeleteMapping("/bets/{betId}/game/seat")
    ResponseEntity<?> leave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        UUID userId = UUID.fromString(jwt.getSubject());
        return modes.ofBet(betId, userId, false).map(mode -> mode.leave(jwt, betId, key)).orElse(WriteOutcome.NOT_FOUND)
                .noContent(NOT_FOUND);
    }

    /** The mode's move: Jackblack {@code {action}}; Hold'em {@code {action}}, or {@code {action: "raise", amount}}. */
    @PostMapping("/bets/{betId}/game/actions")
    ResponseEntity<?> play(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode move) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        // Members only, before the body is read: anyone else gets the 404 a missing bet gets.
        Optional<CardGameMode> mode = modes.ofBet(betId, UUID.fromString(jwt.getSubject()), false);
        if (mode.isEmpty()) return error(404, "not_found", NOT_FOUND);
        try {
            return mode.get().play(jwt, betId, move, key).noContent(NOT_FOUND);
        } catch (IllegalArgumentException invalid) {
            return ApiErrors.unreadable();
        }
    }
}
