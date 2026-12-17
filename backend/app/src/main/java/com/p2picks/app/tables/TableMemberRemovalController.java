package com.p2picks.app.tables;


import com.p2picks.app.common.RetryKey;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableMemberRemovalController {
    private final TableMemberRemovalService removals;

    TableMemberRemovalController(TableMemberRemovalService removals) {
        this.removals = removals;
    }

    @DeleteMapping("/tables/{tableId}/members/{userId}")
    ResponseEntity<?> remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RetryKey String key) {
        removals.remove(jwt, tableId, userId, key);
        return ResponseEntity.noContent().build();
    }
}
