package com.p2picks.app.settlement;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DebtCapController {
    private final DebtCapService caps;
    private final JdbcTemplate jdbc;
    private final DebtQuery debtQuery;

    DebtCapController(DebtCapService caps, JdbcTemplate jdbc, DebtQuery debtQuery) {
        this.caps = caps;
        this.jdbc = jdbc;
        this.debtQuery = debtQuery;
    }

    @GetMapping("/me/debt")
    ResponseEntity<?> debt(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().body(new Debt(debtQuery.read(jwt).longValueExact()));
    }

    @GetMapping("/me/debt-cap")
    ResponseEntity<?> debtCap(@AuthenticationPrincipal Jwt jwt) {
        List<Integer> saved = jdbc.queryForList("SELECT cap_cents FROM debt_caps WHERE user_id = ?", Integer.class,
                UUID.fromString(jwt.getSubject()));
        return ResponseEntity.ok().body(new DebtCap(saved.isEmpty() ? null : saved.getFirst()));
    }

    @PutMapping("/me/debt-cap")
    ResponseEntity<?> replace(@AuthenticationPrincipal Jwt jwt,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        JsonNode value = JsonBodies.read(input, CapBody.class).capCents();
        if (!value.isNull() && (!value.isIntegralNumber() || !value.canConvertToInt()
                || value.intValue() < 0 || value.intValue() % 100 != 0)) {
            return error(400, "bad_request", "The points limit must be a nonnegative whole number of points.");
        }
        Integer capCents = value.isNull() ? null : value.intValue();
        caps.replace(jwt, key, capCents);
        return ResponseEntity.noContent().build();
    }

    private record DebtCap(@JsonInclude(JsonInclude.Include.ALWAYS) Integer capCents) {}

    private record Debt(long debtCents) {}

    /** capCents is required but may be JSON null (a JsonNode field holds it as NullNode): the limit turns off. */
    record CapBody(@JsonProperty(required = true) JsonNode capCents) {}
}
