package com.p2picks.app.tables;

import com.p2picks.app.common.RetryKey;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableHostController {
    private final TableHostService hosts;

    TableHostController(TableHostService hosts) {
        this.hosts = hosts;
    }

    /** The host makes {@code userId} the host instead (the client confirms first); they become a member. */
    @PutMapping("/tables/{tableId}/host/{userId}")
    ResponseEntity<?> handOver(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RetryKey String key) {
        hosts.handOver(jwt, tableId, userId, key);
        return ResponseEntity.noContent().build();
    }
}
