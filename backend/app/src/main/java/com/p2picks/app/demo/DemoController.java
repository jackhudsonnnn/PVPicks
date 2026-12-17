package com.p2picks.app.demo;

import com.p2picks.app.common.ApiErrors;
import static com.p2picks.app.common.ApiErrors.error;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.security.PasswordlessSignIn;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The demo's passwordless sign-in and the Dev page's reset. These paths 404 unless the demo is on (dev profile only).
 * Sign-in is open: in the demo, anyone who can reach the dev backend may be anyone.
 */
@RestController
@ConditionalOnProperty(name = "pvpicks.demo.enabled", havingValue = "true")
class DemoController {
    private final JdbcTemplate jdbc;
    private final PasswordlessSignIn signIn;
    private final DemoReset reset;
    private final org.springframework.beans.factory.ObjectProvider<DemoBots> bots;

    DemoController(JdbcTemplate jdbc, PasswordlessSignIn signIn, DemoReset reset,
            org.springframework.beans.factory.ObjectProvider<DemoBots> bots) {
        this.jdbc = jdbc;
        this.signIn = signIn;
        this.reset = reset;
        this.bots = bots;
    }

    /**
     * Signs in as {@code userId} without a code, or as the demo admin without one: the dev sign-in page's stand-in for
     * Google sign-in opens the admin portal, whose players each have Sign in as.
     */
    @PostMapping("/dev/demo/sign-in")
    ResponseEntity<?> signIn(@RequestBody(required = false) JsonNode input, HttpServletRequest request,
            HttpServletResponse response) {
        String requested = input == null ? "" : input.path("userId").asText("");
        UUID userId;
        try {
            userId = requested.isEmpty()
                    ? jdbc.query("SELECT id FROM users WHERE username = ?", (rs, row) -> rs.getObject("id", UUID.class),
                            DemoRoster.ADMIN).stream().findFirst().orElse(null)
                    : UUID.fromString(requested);
        } catch (IllegalArgumentException invalid) {
            return ApiErrors.unreadable();
        }
        if (userId == null) return error(404, "not_found", "The demo admin isn't here. Reset the demo from the Dev page.");
        return switch (signIn.signIn(userId, request, response)) {
            case SIGNED_IN -> ResponseEntity.noContent().build();
            case FROZEN -> error(403, "account_frozen", "This account is frozen. Talk to the admin.");
            case NO_SUCH_ACCOUNT -> error(404, "not_found", "That account isn't here anymore. Pick another from the admin portal.");
        };
    }

    /** What the demo world holds now, and what the bots have done; the Dev page shows its section when this answers. */
    @GetMapping("/dev/demo")
    ResponseEntity<?> status() {
        DemoReset.Summary world = jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM users WHERE status = 'ACTIVE') AS users,
                       (SELECT count(*) FROM follows) AS follows,
                       (SELECT count(*) FROM blocks) AS blocks,
                       (SELECT count(*) FROM tables WHERE archived_at IS NULL) AS tables
                """, (rs, row) -> new DemoReset.Summary(rs.getInt("users"), rs.getInt("follows"),
                        rs.getInt("blocks"), rs.getInt("tables")));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("users", world.users());
        body.put("follows", world.follows());
        body.put("blocks", world.blocks());
        body.put("tables", world.tables());
        DemoBots running = bots.getIfAvailable();
        body.put("bots", running == null ? null : running.status());
        return ResponseEntity.ok().body(body);
    }

    /** Wipes app data and reseeds the demo world; every session ends, the caller's included. */
    @PostMapping("/dev/demo/reset")
    ResponseEntity<?> reset(HttpServletRequest request, HttpServletResponse response) {
        DemoReset.Summary summary = reset.reset();
        signIn.signOut(request, response);
        return ResponseEntity.ok().body(summary);
    }
}
