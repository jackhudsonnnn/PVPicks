package com.p2picks.app.social;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;

import com.p2picks.app.common.RetryKey;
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
        invitations.respond(jwt, inviteId, JsonBodies.read(input, RespondBody.class).accept(), key);
        return ResponseEntity.noContent().build();
    }

    record RespondBody(@JsonProperty(required = true) boolean accept) {}
}
