package com.p2picks.app.tables;


import com.p2picks.app.common.RetryKey;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableArchiveController {
    private final TableArchiveService archives;

    TableArchiveController(TableArchiveService archives) {
        this.archives = archives;
    }

    @GetMapping("/tables/archives")
    ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().body(archives.list(jwt));
    }

    @DeleteMapping("/tables/{tableId}")
    ResponseEntity<?> archive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key) {
        archives.archive(jwt, tableId, key);
        return ResponseEntity.noContent().build();
    }
}
