package com.p2picks.app.tables;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.PostgresText;
import com.p2picks.app.points.StartingPoints;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableCreationController {
    private static final int MAX_MEMBERS = 100;
    private final TableCreationService tables;
    private final TableReadController tableReads;

    TableCreationController(TableCreationService tables, TableReadController tableReads) {
        this.tables = tables;
        this.tableReads = tableReads;
    }

    @PostMapping("/tables")
    ResponseEntity<?> create(@AuthenticationPrincipal Jwt jwt,
            @RetryKey String key, @RequestBody JsonNode input) {
        var body = JsonBodies.read(input, CreateBody.class);
        String name = PostgresText.trim(body.name());
        String emoji = body.emoji();
        List<UUID> members = body.memberIds() == null ? List.of() : ids(body.memberIds(), false);
        if (!TableProfileValidation.validEmoji(emoji)) throw new JsonBodies.Unreadable();
        var problem = TableProfileValidation.nameProblem(name);
        if (problem.isPresent()) return error(400, "bad_request", problem.get());
        if (AbusiveLanguage.contains(name)) return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        if (!StartingPoints.valid(body.startingPointsCents())) {
            return error(400, "bad_request", StartingPoints.MESSAGE);
        }
        TableCreationService.Result result = tables.create(jwt, key, name, emoji, body.startingPointsCents(),
                members);
        ResponseEntity<?> table = tableReads.get(jwt, result.tableId());
        if (!table.getStatusCode().is2xxSuccessful()) return table;
        return ResponseEntity.status(201)
                .body(new CreatedTable(table.getBody(), result.members()));
    }

    @PostMapping("/tables/{tableId}/members")
    ResponseEntity<?> add(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key, @RequestBody JsonNode input) {
        List<UUID> members = ids(JsonBodies.read(input, AddBody.class).userIds(), true);
        TableCreationService.Result result = tables.add(jwt, tableId, key, members);
        return ResponseEntity.ok().body(result.members());
    }

    record CreateBody(@JsonProperty(required = true) String name, @JsonProperty(required = true) String emoji,
            @JsonProperty(required = true) Integer startingPointsCents, List<String> memberIds) {}

    record AddBody(@JsonProperty(required = true) List<String> userIds) {}

    /** Up to {@link #MAX_MEMBERS} different people (at least one when {@code required}); anything else is unreadable. */
    private static List<UUID> ids(List<String> values, boolean required) {
        if (values.size() > MAX_MEMBERS || required && values.isEmpty()) throw new JsonBodies.Unreadable();
        Set<UUID> ids = new java.util.LinkedHashSet<>();
        for (String value : values) {
            if (!ids.add(JsonBodies.uuid(value))) throw new JsonBodies.Unreadable();
        }
        return List.copyOf(ids);
    }

    private record CreatedTable(Object table, List<TableCreationService.MemberOutcome> outcomes) {}
}
