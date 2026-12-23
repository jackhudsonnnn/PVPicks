package com.p2picks.app.moderation;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.Refusal;

import com.p2picks.app.common.RetryKey;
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
    private final ReportService reports;

    ReportController(ReportService reports) {
        this.reports = reports;
    }

    @PostMapping("/reports")
    ResponseEntity<?> submit(
            @AuthenticationPrincipal Jwt jwt,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        reports.submit(jwt, key, parse(input));
        return ResponseEntity.status(201).build();
    }

    record ReportBody(@JsonProperty(required = true) String targetId, @JsonProperty(required = true) String reason,
            @JsonProperty(required = true) String note, String tableId, String messageId, String betId) {}

    private static ReportService.Submission parse(JsonNode input) {
        var body = JsonBodies.read(input, ReportBody.class);
        if (!REASONS.contains(body.reason())) throw new JsonBodies.Unreadable();
        String note = PostgresText.trim(body.note());
        if (!PostgresText.valid(note)) throw new JsonBodies.Unreadable();
        ReportForms.note(body.reason()).problem(note).ifPresent(problem -> {
            throw new Refusal(400, "bad_request", problem);
        });
        UUID table = body.tableId() == null ? null : JsonBodies.uuid(body.tableId());
        UUID message = body.messageId() == null ? null : JsonBodies.uuid(body.messageId());
        UUID bet = body.betId() == null ? null : JsonBodies.uuid(body.betId());
        // A message or a bet is reported where it was posted, and a report attaches one of them at most.
        if ((message != null || bet != null) && table == null) throw new JsonBodies.Unreadable();
        if (message != null && bet != null) throw new JsonBodies.Unreadable();
        return new ReportService.Submission(JsonBodies.uuid(body.targetId()), body.reason(), note, table, message,
                bet);
    }
}
