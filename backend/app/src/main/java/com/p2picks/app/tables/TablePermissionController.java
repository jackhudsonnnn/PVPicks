package com.p2picks.app.tables;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TablePermissionController {
    private final TablePermissionService permissions;

    TablePermissionController(TablePermissionService permissions) {
        this.permissions = permissions;
    }

    @PutMapping("/tables/{tableId}/members/{userId}/permissions")
    ResponseEntity<?> set(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        var body = JsonBodies.read(input, PermissionBody.class);
        TablePermissionService.Permission permission = TablePermissionService.Permission.parse(body.permission());
        if (permission == null) throw new JsonBodies.Unreadable();
        permissions.set(jwt, tableId, userId, permission, body.enabled(), key);
        return ResponseEntity.noContent().build();
    }

    record PermissionBody(@JsonProperty(required = true) String permission,
            @JsonProperty(required = true) boolean enabled) {}
}
