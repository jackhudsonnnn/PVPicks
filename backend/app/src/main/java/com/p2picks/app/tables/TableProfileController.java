package com.p2picks.app.tables;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.PostgresText;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableProfileController {
    private final TableProfileService profiles;
    private final TableReadController tableReads;

    TableProfileController(TableProfileService profiles, TableReadController tableReads) {
        this.profiles = profiles;
        this.tableReads = tableReads;
    }

    @PatchMapping("/tables/{tableId}")
    ResponseEntity<?> update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (!input.isObject() || input.isEmpty() || input.size() > 2
                || input.has("name") && !input.get("name").isTextual()
                || input.has("emoji") && !input.get("emoji").isTextual()
                || input.size() != (input.has("name") ? 1 : 0) + (input.has("emoji") ? 1 : 0)) {
            return ApiErrors.unreadable();
        }
        String name = input.has("name") ? PostgresText.trim(input.get("name").textValue()) : null;
        String emoji = input.has("emoji") ? input.get("emoji").textValue() : null;
        if (name != null && !TableProfileValidation.validName(name)
                || emoji != null && !TableProfileValidation.validEmoji(emoji)) {
            return ApiErrors.unreadable();
        }
        if (AbusiveLanguage.contains(name)) return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        WriteOutcome outcome = profiles.update(jwt, tableId, new TableProfileService.Changes(name, emoji), key);
        return outcome.succeeded() ? tableReads.get(jwt, tableId)
                : outcome.error("Table not found.", "Only a host can change table details.");
    }
}
