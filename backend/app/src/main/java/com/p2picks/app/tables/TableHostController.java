package com.p2picks.app.tables;


import com.p2picks.app.common.ApiErrors;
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
class TableHostController {
    private final TableHostService hosts;

    TableHostController(TableHostService hosts) {
        this.hosts = hosts;
    }

    @PutMapping("/tables/{tableId}/hosts/{userId}")
    ResponseEntity<?> promote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        return set(jwt, tableId, userId, key, body, true);
    }

    @DeleteMapping("/tables/{tableId}/hosts/{userId}")
    ResponseEntity<?> demote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        return set(jwt, tableId, userId, key, body, false);
    }

    private ResponseEntity<?> set(Jwt jwt, UUID tableId, UUID target, String key, byte[] body, boolean host) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (body != null && body.length != 0) return ApiErrors.unreadable();
        return hosts.set(jwt, tableId, target, host, key).noContent("Table or member not found.", "Only a host can change hosts.");
    }
}
