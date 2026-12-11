package com.p2picks.app.tables;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.IdempotencyGuard;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableQuickPickController {
    private final TableQuickPickService quickPicks;

    TableQuickPickController(TableQuickPickService quickPicks) {
        this.quickPicks = quickPicks;
    }

    @PutMapping("/tables/{tableId}/quick-picks")
    ResponseEntity<?> enabled(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (!input.isObject() || input.size() != 1 || !input.path("enabled").isBoolean()) {
            return ApiErrors.unreadable();
        }
        return change(jwt, tableId, key, input.path("enabled").booleanValue()
                ? TableQuickPickService.Action.ENABLE : TableQuickPickService.Action.DISABLE);
    }

    @PostMapping("/tables/{tableId}/quick-picks/share")
    ResponseEntity<?> share(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        return withoutBody(jwt, tableId, key, body, TableQuickPickService.Action.SHARE);
    }

    @DeleteMapping("/tables/{tableId}/quick-picks/share")
    ResponseEntity<?> stopSharing(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        return withoutBody(jwt, tableId, key, body, TableQuickPickService.Action.STOP_SHARING);
    }

    @PostMapping("/tables/{tableId}/quick-picks/rotate")
    ResponseEntity<?> rotate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        return withoutBody(jwt, tableId, key, body, TableQuickPickService.Action.ROTATE);
    }

    private ResponseEntity<?> withoutBody(Jwt jwt, UUID tableId, String key, byte[] body,
            TableQuickPickService.Action action) {
        if (body != null && body.length != 0) return ApiErrors.unreadable();
        return change(jwt, tableId, key, action);
    }

    private ResponseEntity<?> change(Jwt jwt, UUID tableId, String key, TableQuickPickService.Action action) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        TableQuickPickService.Result result = quickPicks.change(jwt, tableId, action, key);
        if (!result.outcome().succeeded()) {
            return result.outcome().error("Table not found.", "Only a host can change Quick Pick settings.");
        }
        return action == TableQuickPickService.Action.ROTATE
                ? ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("code", result.code()))
                : ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
