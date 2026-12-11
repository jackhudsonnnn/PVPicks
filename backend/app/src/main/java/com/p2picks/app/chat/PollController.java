package com.p2picks.app.chat;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.PostgresText;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
class PollController {
    private static final String NOT_FOUND = "Table or poll not found.";
    private static final String FORBIDDEN = "The host has turned off polls for you at this table.";

    private final PollService polls;

    PollController(PollService polls) {
        this.polls = polls;
    }

    @PostMapping("/tables/{tableId}/polls")
    ResponseEntity<?> create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        if (!input.isObject() || input.size() != 2 || !input.path("question").isTextual()
                || !input.path("options").isArray()) {
            return error(400, "bad_request", "A poll needs a question and its options.");
        }
        String question = PostgresText.trim(input.path("question").textValue());
        List<String> options = new ArrayList<>();
        for (JsonNode option : input.path("options")) {
            if (!option.isTextual()) return error(400, "bad_request", "A poll needs a question and its options.");
            options.add(PostgresText.trim(option.textValue()));
        }
        if (!PostgresText.valid(question) || !options.stream().allMatch(PostgresText::valid)) {
            return ApiErrors.unreadable();
        }
        var problem = ChatForms.POLL_QUESTION.problem(question).or(() -> ChatForms.POLL_OPTIONS.problem(options));
        if (problem.isPresent()) return error(400, "bad_request", problem.get());
        if (AbusiveLanguage.contains(question) || AbusiveLanguage.containsAny(options)) {
            return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        }
        PollService.Created result = polls.create(jwt, tableId, key, question, options);
        return ResponseEntity.status(201).body(result.message());
    }

    @PutMapping("/messages/{messageId}/vote")
    ResponseEntity<?> vote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        if (!input.isObject() || input.size() != 1 || !input.path("option").isInt()
                || input.path("option").intValue() < 0
                || input.path("option").intValue() >= ChatForms.POLL_OPTIONS.count().max()) {
            return error(400, "bad_request", "Vote for one of the poll's options.");
        }
        return change(jwt, messageId, input.path("option").intValue(), key);
    }

    @DeleteMapping("/messages/{messageId}/vote")
    ResponseEntity<?> unvote(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID messageId,
            @RetryKey String key) {
        return change(jwt, messageId, null, key);
    }

    private ResponseEntity<?> change(Jwt jwt, UUID messageId, Integer option, String key) {
        polls.vote(jwt, messageId, option, key);
        return ResponseEntity.noContent().build();
    }

}
