package com.p2picks.app.social;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ShareLinkController {
    private final ShareLinks links;

    ShareLinkController(ShareLinks links) {
        this.links = links;
    }

    @PostMapping("/me/friend-links")
    ResponseEntity<?> friendLink(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.status(HttpStatus.CREATED).body(links.friendLink(jwt));
    }

    @PostMapping("/tables/{tableId}/invite-links")
    ResponseEntity<?> tableLink(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId) {
        return ResponseEntity.status(HttpStatus.CREATED).body(links.tableLink(jwt, tableId));
    }

    @GetMapping("/share-links/{token}")
    ResponseEntity<?> open(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID token) {
        return ResponseEntity.ok().body(links.open(jwt, token));
    }

    @PostMapping("/share-links/{token}/accept")
    ResponseEntity<?> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID token) {
        links.accept(jwt, token);
        return ResponseEntity.noContent().build();
    }
}
