package com.p2picks.app.feedback;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.Refusal;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.PostgresText;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FeedbackController {
    private static final Set<String> KINDS = Set.of("mode", "perk", "gif", "bug", "other");
    private static final Pattern LINK_PREFIX = Pattern.compile("^https?://", Pattern.CASE_INSENSITIVE);
    private final FeedbackService feedback;

    FeedbackController(FeedbackService feedback) {
        this.feedback = feedback;
    }

    @PostMapping("/feedback")
    ResponseEntity<?> submit(
            @AuthenticationPrincipal Jwt jwt,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        feedback.submit(jwt, key, parse(input));
        return ResponseEntity.status(201).build();
    }

    record FeedbackBody(@JsonProperty(required = true) String kind, @JsonProperty(required = true) String text,
            String link) {}

    private static FeedbackService.Submission parse(JsonNode input) {
        var body = JsonBodies.read(input, FeedbackBody.class);
        if (!KINDS.contains(body.kind())) throw new JsonBodies.Unreadable();
        String text = PostgresText.trim(body.text());
        if (!PostgresText.valid(text)) throw new JsonBodies.Unreadable();
        FeedbackForms.TEXT.problem(text).ifPresent(problem -> {
            throw new Refusal(400, "bad_request", problem);
        });
        String link = body.link() == null ? "" : PostgresText.trim(body.link());
        if (!link.isEmpty()) {
            var prefix = LINK_PREFIX.matcher(link);
            if (!PostgresText.valid(link) || !prefix.find() || prefix.end() == link.length()
                    || link.codePoints().anyMatch(PostgresText::jsWhitespace)) {
                throw new Refusal(400, "bad_request", FeedbackForms.LINK.badPattern());
            }
        }
        return new FeedbackService.Submission(body.kind(), text, link.isEmpty() ? null : link);
    }
}
