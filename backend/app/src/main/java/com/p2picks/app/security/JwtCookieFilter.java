package com.p2picks.app.security;

import org.springframework.web.util.UrlPathHelper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

final class JwtCookieFilter extends OncePerRequestFilter {
    private final JwtDecoder decoder;
    private final JdbcTemplate jdbc;
    private final AuthenticationEntryPoint unauthorized;
    private final SessionCookies sessionCookies;
    private final Sessions sessions;

    JwtCookieFilter(JwtDecoder decoder, JdbcTemplate jdbc, AuthenticationEntryPoint unauthorized,
            SessionCookies sessionCookies, Sessions sessions) {
        this.sessions = sessions;
        this.decoder = decoder;
        this.jdbc = jdbc;
        this.unauthorized = unauthorized;
        this.sessionCookies = sessionCookies;
    }

    /**
     * Paths that skip the session check: the ways in, the health probe, the public config and the dev-only endpoints.
     * Reads trust this filter to have checked the session (they don't check it again), so nothing private may be
     * served here; {@code JwtCookieFilterTest} pins the list, so adding a path means reviewing it there.
     */
    static final Set<String> SESSION_FREE = Set.of("/auth/login", "/auth/code", "/auth/csrf", "/actuator/health",
            "/config", "/auth/google/pending", "/auth/google/sign-up");
    /** The dev endpoints, and Google sign-in's start and return ({@code GoogleSignIn}). */
    static final Set<String> SESSION_FREE_PREFIXES = Set.of("/dev/", "/auth/oauth2/");

    static boolean sessionFree(String path) {
        return SESSION_FREE.contains(path) || SESSION_FREE_PREFIXES.stream().anyMatch(path::startsWith);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Decoded, as the route rules and the rate limiter see it, so all three agree on the path.
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        // Ways in don't need the old session, and a stale one (e.g. after the demo reset wiped sessions) mustn't
        // block them: sign-in replaces it. The dev endpoints (dev only) work without a session.
        if (sessionFree(path)) {
            chain.doFilter(request, response);
            return;
        }
        List<String> tokens = sessionCookies.sessionTokens(request);
        if (tokens.size() > 1) {
            unauthorized.commence(request, response, new InsufficientAuthenticationException("Ambiguous session"));
            return;
        }
        if (tokens.size() == 1) {
            try {
                Jwt jwt = decoder.decode(tokens.getFirst());
                Live live = live(jwt);
                if (live == null) throw new JwtException("Session ended");
                SecurityContextHolder.getContext().setAuthentication(
                        new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + live.role()))));
                // A player's Google session renews once a day while used, so it lasts 30 days from the last visit.
                if (live.renewable()) sessions.renewIfDue(jwt).ifPresent(renewed -> response.addHeader("Set-Cookie",
                        sessionCookies.session(renewed.token(), renewed.maxAge())));
            } catch (JwtException exception) {
                // A dead session (expired, revoked, or wiped by a reset) is dropped from the browser, so the next
                // request is plainly signed out instead of failing the same way again.
                response.addHeader("Set-Cookie", sessionCookies.cleared());
                unauthorized.commence(request, response, new InsufficientAuthenticationException("Invalid session", exception));
                return;
            }
        }
        chain.doFilter(request, response);
    }

    /**
     * The role of the token's account, and whether its session renews, while the session is live (not revoked or expired, the account active), else
     * null: one query per request, which the authorization rules then read as {@code ROLE_PLAYER} or {@code ROLE_ADMIN}.
     */
    private Live live(Jwt jwt) {
        List<Live> sessions = jdbc.query("""
                SELECT u.role, s.renewable FROM auth_sessions s JOIN users u ON u.id = s.user_id
                WHERE s.id = ? AND s.user_id = ? AND s.revoked_at IS NULL
                  AND s.expires_at > now() AND u.status = 'ACTIVE'
                """, (rs, row) -> new Live(rs.getString("role"), rs.getBoolean("renewable")),
                UUID.fromString(jwt.getId()), UUID.fromString(jwt.getSubject()));
        return sessions.isEmpty() ? null : sessions.getFirst();
    }

    private record Live(String role, boolean renewable) {}
}
