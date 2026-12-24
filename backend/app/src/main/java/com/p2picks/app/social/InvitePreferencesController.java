package com.p2picks.app.social;


import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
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
class InvitePreferencesController {
    private static final Set<String> MODES = Set.of("open", "request", "closed");
    /** Hosts who follow you can only send a request: no Open (owner decision, 2026-12-23). */
    private static final Set<String> FOLLOWER_MODES = Set.of("request", "closed");
    private final InvitePreferencesService settings;
    private final JdbcTemplate jdbc;

    InvitePreferencesController(InvitePreferencesService settings, JdbcTemplate jdbc) {
        this.settings = settings;
        this.jdbc = jdbc;
    }

    @GetMapping("/me/invite-preferences")
    ResponseEntity<?> invitePreferences(@AuthenticationPrincipal Jwt jwt) {
        List<InvitePreferences> saved = jdbc.query(
                "SELECT friends, following, followers FROM invite_preferences WHERE user_id = ?",
                (rs, row) -> new InvitePreferences(rs.getString("friends"), rs.getString("following"),
                        rs.getString("followers")),
                UUID.fromString(jwt.getSubject()));
        // Nothing saved yet: the defaults.
        return ResponseEntity.ok().body(saved.isEmpty() ? new InvitePreferences("open", "request", "closed") : saved.getFirst());
    }

    @PutMapping("/me/invite-preferences")
    ResponseEntity<?> replace(
            @AuthenticationPrincipal Jwt jwt,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        var body = JsonBodies.read(input, PreferencesBody.class);
        if (!MODES.contains(body.friends()) || !MODES.contains(body.following()) || !FOLLOWER_MODES.contains(body.followers())) {
            throw new JsonBodies.Unreadable();
        }
        var preferences = new InvitePreferencesService.Preferences(body.friends(), body.following(), body.followers());
        settings.replace(jwt, key, preferences);
        return ResponseEntity.noContent().build();
    }

    private record InvitePreferences(String friends, String following, String followers) {}

    record PreferencesBody(@JsonProperty(required = true) String friends,
            @JsonProperty(required = true) String following, @JsonProperty(required = true) String followers) {}
}
