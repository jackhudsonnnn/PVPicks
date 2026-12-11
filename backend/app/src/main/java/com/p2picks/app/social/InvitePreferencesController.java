package com.p2picks.app.social;


import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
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
    private final InvitePreferencesService settings;
    private final JdbcTemplate jdbc;

    InvitePreferencesController(InvitePreferencesService settings, JdbcTemplate jdbc) {
        this.settings = settings;
        this.jdbc = jdbc;
    }

    @GetMapping("/me/invite-preferences")
    ResponseEntity<?> invitePreferences(@AuthenticationPrincipal Jwt jwt) {
        List<InvitePreferences> saved = jdbc.query(
                "SELECT friends, following FROM invite_preferences WHERE user_id = ?",
                (rs, row) -> new InvitePreferences(rs.getString("friends"), rs.getString("following")),
                UUID.fromString(jwt.getSubject()));
        // Nothing saved yet: the defaults.
        return ResponseEntity.ok().body(saved.isEmpty() ? new InvitePreferences("open", "request") : saved.getFirst());
    }

    @PutMapping("/me/invite-preferences")
    ResponseEntity<?> replace(
            @AuthenticationPrincipal Jwt jwt,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        if (!input.isObject() || input.size() != 2 || !input.path("friends").isTextual()
                || !input.path("following").isTextual()
                || !MODES.contains(input.path("friends").textValue())
                || !MODES.contains(input.path("following").textValue())) {
            return ApiErrors.unreadable();
        }
        var preferences = new InvitePreferencesService.Preferences(
                input.path("friends").textValue(), input.path("following").textValue());
        settings.replace(jwt, key, preferences);
        return ResponseEntity.noContent().build();
    }

    private record InvitePreferences(String friends, String following) {}
}
