package com.p2picks.app.tables;

import static com.p2picks.app.common.ApiErrors.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.RetryKey;
import com.p2picks.app.settlement.PointsLimits;
import java.math.BigInteger;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Points limits at a table (domain rules, "Points limits"): yours to read, and the three ways to set one. */
@RestController
class TablePointsLimitController {
    /** The most a limit can be, in cents: the largest whole number of points that fits a Postgres integer. */
    static final int MAX_CENTS = 2147483600;

    private final TablePointsLimitService service;
    private final PointsLimits limits;

    TablePointsLimitController(TablePointsLimitService service, PointsLimits limits) {
        this.service = service;
        this.limits = limits;
    }

    /** Your three limits here, which one applies, what you're down counting open bets and the room that leaves. */
    @GetMapping("/tables/{tableId}/my-points-limit")
    ResponseEntity<?> mine(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId) {
        UUID userId = UUID.fromString(jwt.getSubject());
        var found = limits.limits(userId, tableId);
        if (found.isEmpty()) return error(404, "not_found", "Table not found.");
        PointsLimits.Limits mine = found.get();
        BigInteger down = limits.committed(userId, tableId);
        Integer effective = mine.effectiveCents();
        PointsLimits.Source source = mine.source();
        return ResponseEntity.ok().body(new MyLimit(mine.tableCents(), mine.hostCents(), mine.ownCents(), effective,
                source == null ? null : source.value(), down.longValueExact(),
                effective == null ? null : Math.max(0, effective - down.longValueExact())));
    }

    @PutMapping("/tables/{tableId}/my-points-limit")
    ResponseEntity<?> setOwn(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @RetryKey String key,
            @RequestBody JsonNode input) {
        Parsed limit = parse(input);
        if (limit.problem() != null) return limit.problem();
        service.setOwn(jwt, tableId, limit.cents(), key);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/tables/{tableId}/points-limit")
    ResponseEntity<?> setTable(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @RetryKey String key,
            @RequestBody JsonNode input) {
        Parsed limit = parse(input);
        if (limit.problem() != null) return limit.problem();
        service.setTable(jwt, tableId, limit.cents(), key);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/tables/{tableId}/members/{userId}/points-limit")
    ResponseEntity<?> setMember(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @PathVariable UUID userId, @RetryKey String key, @RequestBody JsonNode input) {
        Parsed limit = parse(input);
        if (limit.problem() != null) return limit.problem();
        service.setMember(jwt, tableId, userId, limit.cents(), key);
        return ResponseEntity.noContent().build();
    }

    private static Parsed parse(JsonNode input) {
        JsonNode value = JsonBodies.read(input, LimitBody.class).limitCents();
        if (value.isNull()) return new Parsed(null, null);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0
                || value.intValue() > MAX_CENTS || value.intValue() % 100 != 0) {
            return new Parsed(null, error(400, "bad_request",
                    "The points limit must be a whole number of points, 0 to 21474836, or none."));
        }
        return new Parsed(value.intValue(), null);
    }

    private record Parsed(Integer cents, ResponseEntity<?> problem) {}

    /** limitCents is required but may be JSON null (a JsonNode field holds it as NullNode): no limit. */
    record LimitBody(@JsonProperty(required = true) JsonNode limitCents) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record MyLimit(Integer tableCents, Integer hostCents, Integer ownCents, Integer effectiveCents,
            String appliedBy, long downCents, Long roomCents) {}
}
