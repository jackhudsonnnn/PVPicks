package com.p2picks.app.chat;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.lang.UProperty;
import com.p2picks.app.common.IdempotencyGuard;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReactionController {
    private final ReactionService reactions;

    ReactionController(ReactionService reactions) {
        this.reactions = reactions;
    }

    @PutMapping("/messages/{messageId}/reaction")
    ResponseEntity<?> put(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) {
            return ApiErrors.badKey();
        }
        if (!input.isObject() || input.size() != 1 || !input.path("emoji").isTextual()
                || !UCharacter.hasBinaryProperty(input.path("emoji").textValue(), UProperty.RGI_EMOJI)) {
            return error(400, "bad_request", "Reaction must be one supported emoji.");
        }
        return change(jwt, messageId, input.path("emoji").textValue(), key);
    }

    @DeleteMapping("/messages/{messageId}/reaction")
    ResponseEntity<?> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        if (!IdempotencyGuard.validKey(key)) {
            return ApiErrors.badKey();
        }
        if (body != null && body.length != 0) {
            return ApiErrors.unreadable();
        }
        return change(jwt, messageId, null, key);
    }

    private ResponseEntity<?> change(Jwt jwt, UUID messageId, String emoji, String key) {
        return reactions.change(jwt, messageId, emoji, key)
                .noContent("Message not found.", "The host has turned off reactions for you at this table.");
    }
}
