package com.p2picks.app.social;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InvitationResponseController {
    private final InvitationResponseService invitations;

    InvitationResponseController(InvitationResponseService invitations) {
        this.invitations = invitations;
    }

    @PostMapping("/invites/{inviteId}/respond")
    ResponseEntity<?> respond(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID inviteId,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        if (!input.isObject() || input.size() != 1 || !input.path("accept").isBoolean()) {
            return ApiErrors.unreadable();
        }
        invitations.respond(jwt, inviteId, input.path("accept").booleanValue(), key);
        return ResponseEntity.noContent().build();
    }
}
