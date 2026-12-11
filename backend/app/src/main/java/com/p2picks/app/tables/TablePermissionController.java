package com.p2picks.app.tables;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.IdempotencyGuard;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TablePermissionController {
    private final TablePermissionService permissions;

    TablePermissionController(TablePermissionService permissions) {
        this.permissions = permissions;
    }

    @PutMapping("/tables/{tableId}/members/{userId}/permissions")
    ResponseEntity<?> set(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (!input.isObject() || input.size() != 2 || !input.path("permission").isTextual()
                || !input.path("enabled").isBoolean()) {
            return ApiErrors.unreadable();
        }
        TablePermissionService.Permission permission = TablePermissionService.Permission.parse(input.path("permission").textValue());
        if (permission == null) return ApiErrors.unreadable();
        return permissions.set(jwt, tableId, userId, permission, input.path("enabled").booleanValue(), key)
                .noContent("Table or member not found.", "Only a host can change member permissions.");
    }
}
