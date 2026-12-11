package com.p2picks.app.tables;


import com.p2picks.app.common.RetryKey;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableHostController {
    private final TableHostService hosts;

    TableHostController(TableHostService hosts) {
        this.hosts = hosts;
    }

    @PutMapping("/tables/{tableId}/hosts/{userId}")
    ResponseEntity<?> promote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RetryKey String key) {
        return set(jwt, tableId, userId, key, true);
    }

    @DeleteMapping("/tables/{tableId}/hosts/{userId}")
    ResponseEntity<?> demote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RetryKey String key) {
        return set(jwt, tableId, userId, key, false);
    }

    private ResponseEntity<?> set(Jwt jwt, UUID tableId, UUID target, String key, boolean host) {
        hosts.set(jwt, tableId, target, host, key);
        return ResponseEntity.noContent().build();
    }
}
