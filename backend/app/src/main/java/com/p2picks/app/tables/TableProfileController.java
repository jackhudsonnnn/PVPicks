package com.p2picks.app.tables;

import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.PostgresText;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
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
            @RetryKey String key, @RequestBody JsonNode input) {
        var body = JsonBodies.read(input, ProfileBody.class);
        if (body.name() == null && body.emoji() == null) throw new JsonBodies.Unreadable();
        String name = body.name() == null ? null : PostgresText.trim(body.name());
        String emoji = body.emoji();
        if (emoji != null && !TableProfileValidation.validEmoji(emoji)) return ApiErrors.unreadable();
        if (name != null) {
            var problem = TableProfileValidation.nameProblem(name);
            if (problem.isPresent()) return error(400, "bad_request", problem.get());
        }
        if (AbusiveLanguage.contains(name)) return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        profiles.update(jwt, tableId, new TableProfileService.Changes(name, emoji), key);
        return tableReads.get(jwt, tableId);
    }

    /** Either or both; a field left out stays as it is. */
    record ProfileBody(String name, String emoji) {}
}
