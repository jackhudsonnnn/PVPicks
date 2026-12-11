package com.p2picks.app.bets;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
            @RetryKey String key) throws Exception {
        CardGameRematch.Result result;
        try {
            result = rematches.runItBack(jwt, betId, key);
        } catch (DataIntegrityViolationException exception) {
            // Someone else ran it back at the same moment: tapping again joins theirs.
            return error(409, "rematch_refused", "Someone just ran it back. Tap again to join.");
        }
        ResponseEntity<?> bet = reads.get(jwt, result.betId());
        return bet.getStatusCode().is2xxSuccessful()
                ? ResponseEntity.status(result.created() ? 201 : 200)
                        .body(bet.getBody())
                : bet;
    }
}
