package com.p2picks.app.social;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.IdempotencyGuard;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InvitationResponseController {
    private final InvitationResponseService invitations;

    InvitationResponseController(InvitationResponseService invitations) {
        this.invitations = invitations;
    }

    @PostMapping("/invites/{inviteId}/respond")
    ResponseEntity<?> respond(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID inviteId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) {
            return ApiErrors.badKey();
        }
        if (!input.isObject() || input.size() != 1 || !input.path("accept").isBoolean()) {
            return ApiErrors.unreadable();
        }
        return invitations.respond(jwt, inviteId, input.path("accept").booleanValue(), key)
                .noContent("That invitation isn't available anymore.");
    }
}
