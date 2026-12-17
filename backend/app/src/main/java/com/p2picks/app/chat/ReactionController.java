package com.p2picks.app.chat;

import com.p2picks.app.common.Refusal;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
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
            @RequestBody JsonNode input) {
        return change(jwt, messageId, JsonBodies.read(input, ReactionBody.class).emoji());
    }

    @DeleteMapping("/messages/{messageId}/reaction")
    ResponseEntity<?> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId) {
        return change(jwt, messageId, null);
    }

    private ResponseEntity<?> change(Jwt jwt, UUID messageId, String emoji) {
        reactions.change(jwt, messageId, emoji);
        return ResponseEntity.noContent().build();
    }

    record ReactionBody(@JsonProperty(required = true) String emoji) {
        ReactionBody {
            if (emoji != null && !UCharacter.hasBinaryProperty(emoji, UProperty.RGI_EMOJI)) {
                throw new Refusal(400, "bad_request", "Reaction must be one supported emoji.");
            }
        }
    }
}
