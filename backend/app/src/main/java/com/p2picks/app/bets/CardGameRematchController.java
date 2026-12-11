package com.p2picks.app.bets;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.p2picks.app.common.IdempotencyGuard;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** "Run it back" on a finished Jackblack or Hold'em game: start its rematch, or join the one already running. */
@RestController
class CardGameRematchController {
    private final CardGameRematch rematches;
    private final BetReadController reads;

    CardGameRematchController(CardGameRematch rematches, BetReadController reads) {
        this.rematches = rematches;
        this.reads = reads;
    }

    @PostMapping("/bets/{betId}/rematch")
    ResponseEntity<?> runItBack(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) throws Exception {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        CardGameRematch.Result result;
        try {
            result = rematches.runItBack(jwt, betId, key);
        } catch (DataIntegrityViolationException exception) {
            // Someone else ran it back at the same moment: tapping again joins theirs.
            return error(409, "rematch_refused", "Someone just ran it back. Tap again to join.");
        }
        if (!result.outcome().succeeded()) return result.outcome().error(BetMutationController.NOT_FOUND);
        ResponseEntity<?> bet = reads.get(jwt, result.betId());
        return bet.getStatusCode().is2xxSuccessful()
                ? ResponseEntity.status(result.created() ? 201 : 200).cacheControl(CacheControl.noStore())
                        .body(bet.getBody())
                : bet;
    }
}
