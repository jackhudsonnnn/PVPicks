package com.p2picks.app.tables;


import com.p2picks.app.common.ApiErrors;
import com.p2picks.app.common.IdempotencyGuard;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableMemberRemovalController {
    private final TableMemberRemovalService removals;

    TableMemberRemovalController(TableMemberRemovalService removals) {
        this.removals = removals;
    }

    @DeleteMapping("/tables/{tableId}/members/{userId}")
    ResponseEntity<?> remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (body != null && body.length != 0) return ApiErrors.unreadable();
        return removals.remove(jwt, tableId, userId, key).noContent("Table or member not found.", "Only a host can remove members.");
    }
}
