package com.p2picks.app.social;


import com.p2picks.app.common.RetryKey;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SocialMutationController {
    private final SocialMutationService social;

    SocialMutationController(SocialMutationService social) {
        this.social = social;
    }

    @PostMapping("/follows/{userId}")
    ResponseEntity<?> follow(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RetryKey String key) {
        return mutate(jwt, userId, key, SocialMutationService.Operation.FOLLOW);
    }

    @DeleteMapping("/follows/{userId}")
    ResponseEntity<?> unfollow(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RetryKey String key) {
        return mutate(jwt, userId, key, SocialMutationService.Operation.UNFOLLOW);
    }

    @PostMapping("/blocks/{userId}")
    ResponseEntity<?> block(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RetryKey String key) {
        return mutate(jwt, userId, key, SocialMutationService.Operation.BLOCK);
    }

    @DeleteMapping("/blocks/{userId}")
    ResponseEntity<?> unblock(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RetryKey String key) {
        return mutate(jwt, userId, key, SocialMutationService.Operation.UNBLOCK);
    }

    private ResponseEntity<?> mutate(
            Jwt jwt, UUID target, String key, SocialMutationService.Operation operation) {
        social.mutate(jwt, target, key, operation);
        return ResponseEntity.noContent().build();
    }
}
