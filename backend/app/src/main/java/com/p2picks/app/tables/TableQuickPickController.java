package com.p2picks.app.tables;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableQuickPickController {
    private final TableQuickPickService quickPicks;

    TableQuickPickController(TableQuickPickService quickPicks) {
        this.quickPicks = quickPicks;
    }

    @PutMapping("/tables/{tableId}/quick-picks")
    ResponseEntity<?> enabled(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key, @RequestBody JsonNode input) {
        if (!input.isObject() || input.size() != 1 || !input.path("enabled").isBoolean()) {
            return ApiErrors.unreadable();
        }
        return change(jwt, tableId, key, input.path("enabled").booleanValue()
                ? TableQuickPickService.Action.ENABLE : TableQuickPickService.Action.DISABLE);
    }

    @PostMapping("/tables/{tableId}/quick-picks/share")
    ResponseEntity<?> share(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key) {
        return apply(jwt, tableId, key, TableQuickPickService.Action.SHARE);
    }

    @DeleteMapping("/tables/{tableId}/quick-picks/share")
    ResponseEntity<?> stopSharing(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key) {
        return apply(jwt, tableId, key, TableQuickPickService.Action.STOP_SHARING);
    }

    @PostMapping("/tables/{tableId}/quick-picks/rotate")
    ResponseEntity<?> rotate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key) {
        return apply(jwt, tableId, key, TableQuickPickService.Action.ROTATE);
    }

    private ResponseEntity<?> apply(Jwt jwt, UUID tableId, String key,
            TableQuickPickService.Action action) {
        return change(jwt, tableId, key, action);
    }

    private ResponseEntity<?> change(Jwt jwt, UUID tableId, String key, TableQuickPickService.Action action) {
        TableQuickPickService.Result result = quickPicks.change(jwt, tableId, action, key);
        return action == TableQuickPickService.Action.ROTATE
                ? ResponseEntity.ok().body(Map.of("code", result.code()))
                : ResponseEntity.noContent().build();
    }
}
