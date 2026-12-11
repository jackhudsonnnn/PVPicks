package com.p2picks.app.security;

import org.springframework.web.util.UrlPathHelper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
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

    JwtCookieFilter(JwtDecoder decoder, JdbcTemplate jdbc, AuthenticationEntryPoint unauthorized,
            SessionCookies sessionCookies) {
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
            "/config");
    static final String SESSION_FREE_PREFIX = "/dev/";

    static boolean sessionFree(String path) {
        return SESSION_FREE.contains(path) || path.startsWith(SESSION_FREE_PREFIX);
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
        Cookie[] cookies = request.getCookies();
        List<String> tokens = cookies == null ? List.of() : Arrays.stream(cookies)
                .filter(cookie -> cookie.getName().equals("session"))
                .map(Cookie::getValue).toList();
        if (tokens.size() > 1) {
            unauthorized.commence(request, response, new InsufficientAuthenticationException("Ambiguous session"));
            return;
        }
        if (tokens.size() == 1) {
            try {
                Jwt jwt = decoder.decode(tokens.getFirst());
                String role = liveRole(jwt);
                if (role == null) throw new JwtException("Session ended");
                SecurityContextHolder.getContext().setAuthentication(
                        new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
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
     * The role of the token's account while its session is live (not revoked or expired, the account active), else
     * null: one query per request, which the authorization rules then read as {@code ROLE_PLAYER} or {@code ROLE_ADMIN}.
     */
    private String liveRole(Jwt jwt) {
        List<String> roles = jdbc.queryForList("""
                SELECT u.role FROM auth_sessions s JOIN users u ON u.id = s.user_id
                WHERE s.id = ? AND s.user_id = ? AND s.revoked_at IS NULL
                  AND s.expires_at > now() AND u.status = 'ACTIVE'
                """, String.class, UUID.fromString(jwt.getId()), UUID.fromString(jwt.getSubject()));
        return roles.isEmpty() ? null : roles.getFirst();
    }
}
