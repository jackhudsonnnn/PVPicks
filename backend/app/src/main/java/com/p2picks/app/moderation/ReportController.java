package com.p2picks.app.moderation;

import com.p2picks.app.common.Refusal;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.PostgresText;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReportController {
    private static final Set<String> REASONS = Set.of("harassment", "settlement", "spam", "offensive", "other");
    private static final Set<String> FIELDS = Set.of("targetId", "reason", "note", "tableId", "messageId");
    private final ReportService reports;

    ReportController(ReportService reports) {
        this.reports = reports;
    }

    @PostMapping("/reports")
    ResponseEntity<?> submit(
            @AuthenticationPrincipal Jwt jwt,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        ReportService.Submission submission = parse(input);
        if (submission == null) return ApiErrors.unreadable();
        reports.submit(jwt, key, submission);
        return ResponseEntity.status(201).build();
    }

    private static ReportService.Submission parse(JsonNode input) {
        if (!input.isObject() || !input.path("targetId").isTextual() || !input.path("reason").isTextual()
                || !input.path("note").isTextual() || !REASONS.contains(input.path("reason").textValue())
                || input.has("tableId") && !input.path("tableId").isTextual()
                || input.has("messageId") && !input.path("messageId").isTextual()) {
            return null;
        }
        var names = input.fieldNames();
        while (names.hasNext()) {
            if (!FIELDS.contains(names.next())) return null;
        }
        String note = PostgresText.trim(input.path("note").textValue());
        String reason = input.path("reason").textValue();
        if (!PostgresText.valid(note)) return null;
        ReportForms.note(reason).problem(note).ifPresent(problem -> {
            throw new Refusal(400, "bad_request", problem);
        });
        try {
            UUID table = input.has("tableId") ? UUID.fromString(input.path("tableId").textValue()) : null;
            UUID message = input.has("messageId") ? UUID.fromString(input.path("messageId").textValue()) : null;
            if (message != null && table == null) return null;
            return new ReportService.Submission(UUID.fromString(input.path("targetId").textValue()), reason, note,
                    table, message);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
