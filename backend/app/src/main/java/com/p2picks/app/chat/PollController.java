package com.p2picks.app.chat;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.PostgresText;
import java.util.List;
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
        var body = JsonBodies.read(input, PollBody.class);
        String question = PostgresText.trim(body.question());
        List<String> options = body.options().stream().map(PostgresText::trim).toList();
        if (!PostgresText.valid(question) || !options.stream().allMatch(PostgresText::valid)) {
            throw new JsonBodies.Unreadable();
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
        int option = JsonBodies.read(input, VoteBody.class).option();
        if (option < 0 || option >= ChatForms.POLL_OPTIONS.count().max()) {
            return error(400, "bad_request", "Vote for one of the poll's options.");
        }
        return change(jwt, messageId, option, key);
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


    record PollBody(@JsonProperty(required = true) String question,
            @JsonProperty(required = true) List<String> options) {}

    record VoteBody(@JsonProperty(required = true) int option) {}
}
