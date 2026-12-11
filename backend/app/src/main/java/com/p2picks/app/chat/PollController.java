package com.p2picks.app.chat;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.PostgresText;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
class PollController {
    private static final String NOT_FOUND = "Table or poll not found.";
    private static final String FORBIDDEN = "The host has turned off polls for you at this table.";
    static final int QUESTION_LIMIT = 200;
    static final int OPTION_LIMIT = 80;
    static final int MIN_OPTIONS = 2;
    static final int MAX_OPTIONS = 6;

    private final PollService polls;

    PollController(PollService polls) {
        this.polls = polls;
    }

    @PostMapping("/tables/{tableId}/polls")
    ResponseEntity<?> create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (!input.isObject() || input.size() != 2 || !input.path("question").isTextual()
                || !input.path("options").isArray()) {
            return error(400, "bad_request", "A poll needs a question and its options.");
        }
        String question = clean(input.path("question").textValue(), QUESTION_LIMIT);
        if (question == null) {
            return error(400, "bad_request", "The question must be 1 to " + QUESTION_LIMIT + " characters.");
        }
        List<String> options = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode option : input.path("options")) {
            String text = option.isTextual() ? clean(option.textValue(), OPTION_LIMIT) : null;
            if (text == null || !seen.add(text.toLowerCase(Locale.ROOT))) {
                return error(400, "bad_request",
                        "Options must be different, each 1 to " + OPTION_LIMIT + " characters.");
            }
            options.add(text);
        }
        if (options.size() < MIN_OPTIONS || options.size() > MAX_OPTIONS) {
            return error(400, "bad_request", "A poll has " + MIN_OPTIONS + " to " + MAX_OPTIONS + " options.");
        }
        if (AbusiveLanguage.contains(question) || AbusiveLanguage.containsAny(options)) {
            return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        }
        PollService.Created result = polls.create(jwt, tableId, key, question, options);
        if (!result.outcome().succeeded()) return result.outcome().error(NOT_FOUND, FORBIDDEN);
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(result.message());
    }

    @PutMapping("/messages/{messageId}/vote")
    ResponseEntity<?> vote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (!input.isObject() || input.size() != 1 || !input.path("option").isInt()
                || input.path("option").intValue() < 0 || input.path("option").intValue() >= MAX_OPTIONS) {
            return error(400, "bad_request", "Vote for one of the poll's options.");
        }
        return change(jwt, messageId, input.path("option").intValue(), key);
    }

    @DeleteMapping("/messages/{messageId}/vote")
    ResponseEntity<?> unvote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (body != null && body.length != 0) {
            return ApiErrors.unreadable();
        }
        return change(jwt, messageId, null, key);
    }

    private ResponseEntity<?> change(Jwt jwt, UUID messageId, Integer option, String key) {
        return polls.vote(jwt, messageId, option, key).noContent(NOT_FOUND, FORBIDDEN);
    }

    /** Trimmed text of 1 to {@code limit} characters that PostgreSQL can store, or null. */
    private static String clean(String value, int limit) {
        String text = PostgresText.trim(value);
        return !text.isEmpty() && PostgresText.valid(text) && text.codePointCount(0, text.length()) <= limit
                ? text : null;
    }
}
