package com.p2picks.app.security;

import static com.p2picks.app.common.ApiErrors.unauthorized;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthenticationController {
    private final Sessions sessions;
    private final CsrfTokenRepository csrfTokens;
    private final JdbcTemplate jdbc;
    private final SessionCookies cookies;

    AuthenticationController(Sessions sessions, CsrfTokenRepository csrfTokens, JdbcTemplate jdbc,
            SessionCookies cookies) {
        this.sessions = sessions;
        this.csrfTokens = csrfTokens;
        this.jdbc = jdbc;
        this.cookies = cookies;
    }

    @GetMapping("/auth/csrf")
    ResponseEntity<Map<String, String>> csrf(CsrfToken csrf) {
        return ResponseEntity.ok().body(Map.of("token", csrf.getToken()));
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt, HttpServletRequest request, HttpServletResponse response) {
        sessions.revoke(UUID.fromString(jwt.getId()));
        response.addHeader(HttpHeaders.SET_COOKIE, sessionCookie("", Duration.ZERO));
        csrfTokens.saveToken(null, request, response);
        return ResponseEntity.noContent().build();
    }

    /**
     * Signs the account out everywhere but here ("Sign out of other devices"). Their open live connections close at
     * the next session check (delivery.RealtimeSessions).
     */
    @PostMapping("/auth/logout-others")
    ResponseEntity<Map<String, Integer>> logoutOthers(@AuthenticationPrincipal Jwt jwt) {
        int ended = sessions.revokeOthers(UUID.fromString(jwt.getSubject()), UUID.fromString(jwt.getId()));
        return ResponseEntity.ok(Map.of("ended", ended));
    }

    @GetMapping("/me")
    ResponseEntity<?> me(@AuthenticationPrincipal Jwt jwt) {
        var users = jdbc.query("""
                SELECT id, username::text, hue, role FROM users WHERE id = ? AND status = 'ACTIVE'
                """, (rs, row) -> Map.<String, Object>of(
                        "id", rs.getObject("id", UUID.class),
                        "username", rs.getString("username"),
                        "hue", rs.getInt("hue"),
                        // The client shows admins the admin view; admins cannot use player APIs.
                        "role", rs.getString("role")), UUID.fromString(jwt.getSubject()));
        if (users.isEmpty()) {
            return unauthorized();
        }
        return ResponseEntity.ok().body(users.getFirst());
    }

    private String sessionCookie(String value, Duration maxAge) {
        return cookies.session(value, maxAge);
    }
}
