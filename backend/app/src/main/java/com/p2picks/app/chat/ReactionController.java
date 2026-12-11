package com.p2picks.app.chat;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.ibm.icu.lang.UCharacter;
import com.ibm.icu.lang.UProperty;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReactionController {
    private final ReactionService reactions;

    ReactionController(ReactionService reactions) {
        this.reactions = reactions;
    }

    @PutMapping("/messages/{messageId}/reaction")
    ResponseEntity<?> put(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        if (!input.isObject() || input.size() != 1 || !input.path("emoji").isTextual()
                || !UCharacter.hasBinaryProperty(input.path("emoji").textValue(), UProperty.RGI_EMOJI)) {
            return error(400, "bad_request", "Reaction must be one supported emoji.");
        }
        return change(jwt, messageId, input.path("emoji").textValue(), key);
    }

    @DeleteMapping("/messages/{messageId}/reaction")
    ResponseEntity<?> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RetryKey String key) {
        return change(jwt, messageId, null, key);
    }

    private ResponseEntity<?> change(Jwt jwt, UUID messageId, String emoji, String key) {
        reactions.change(jwt, messageId, emoji, key);
        return ResponseEntity.noContent().build();
    }
}
