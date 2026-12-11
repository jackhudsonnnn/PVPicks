package com.p2picks.app.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.p2picks.app.common.AppMode;
import jakarta.servlet.DispatcherType;
import java.time.Duration;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;

@Configuration(proxyBeanMethods = false)
class SessionSecurity {

    /** The token issuer, one per mode, so a token minted in one mode never validates in another. */
    static String issuer(AppMode mode) {
        return "p2picks-" + mode.id();
    }
    private static final OAuth2Error INVALID_SESSION = new OAuth2Error("invalid_token", "Invalid session", null);

    @Bean
    SecretKey jwtKey(@Value("${PVPICKS_SESSION_SECRET}") String encoded) {
        byte[] key = Base64.getDecoder().decode(encoded);
        if (key.length < 32) {
            throw new IllegalArgumentException("PVPICKS_SESSION_SECRET must encode at least 32 bytes");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtKey));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtKey, JdbcTemplate jdbc, AppMode mode) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtKey).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> sessionValidator = jwt -> {
            UUID sessionId;
            UUID userId;
            try {
                sessionId = UUID.fromString(jwt.getId());
                userId = UUID.fromString(jwt.getSubject());
            } catch (IllegalArgumentException | NullPointerException exception) {
                return OAuth2TokenValidatorResult.failure(INVALID_SESSION);
            }
            if (jwt.getExpiresAt() == null || jwt.getIssuedAt() == null) {
                return OAuth2TokenValidatorResult.failure(INVALID_SESSION);
            }
            Integer count = jdbc.queryForObject("""
                    SELECT count(*) FROM auth_sessions s JOIN users u ON u.id = s.user_id
                    WHERE s.id = ? AND s.user_id = ? AND s.revoked_at IS NULL
                      AND s.expires_at > now() AND u.status = 'ACTIVE'
                    """, Integer.class, sessionId, userId);
            return count != null && count == 1
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(INVALID_SESSION);
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator(issuer(mode)), sessionValidator));
        return decoder;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository(SessionCookies cookies) {
        CookieCsrfTokenRepository repository = new CookieCsrfTokenRepository();
        repository.setHeaderName("X-CSRF-TOKEN");
        repository.setCookieCustomizer(cookie -> cookie.path("/").httpOnly(true).sameSite("Strict")
                .secure(cookies.secure()));
        return repository;
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http, JwtDecoder decoder, CsrfTokenRepository csrfRepository, JdbcTemplate jdbc,
            AppMode mode, SessionCookies sessionCookies,
            @Value("${PVPICKS_ORIGIN:${PVPICKS_DEV_ORIGIN:http://127.0.0.1:8080}}") String allowedOrigin)
            throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, exception) -> {
            response.setStatus(401);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"code\":\"unauthorized\",\"message\":\"" + com.p2picks.app.common.ApiErrors.SIGNED_OUT + "\"}");
        };
        // A browser opening the handbook without an admin session goes to the admin sign-in.
        AuthenticationEntryPoint entry = (request, response, exception) -> {
            if (isDocs(request)) response.sendRedirect("/admin");
            else unauthorized.commence(request, response, exception);
        };
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(cors -> cors.disable())
                // The session cookie authenticates every request, so Spring would treat each one as a new
                // login and rotate the CSRF token. Login and logout rotate it explicitly instead.
                .csrf(csrf -> csrf.csrfTokenRepository(csrfRepository)
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .authorizeHttpRequests(authorize -> {
                    // The servlet's error dispatch renders an error for a request that already passed these rules.
                    // The session filter doesn't run again there, so without this a signed-in player's 500 (or any
                    // error that reaches it) would answer 401. A request to /error itself is still a REQUEST.
                    authorize.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    if (mode == AppMode.DEV) {
                        authorize.requestMatchers(HttpMethod.GET, "/docs", "/docs/**").permitAll()
                                .requestMatchers(HttpMethod.HEAD, "/docs", "/docs/**").permitAll()
                                // The Dev page works signed out (dev only): the demo's picker already lets anyone be
                                // anyone, and these controllers exist only with dev data or the demo on. CSRF and
                                // same-origin checks still apply to its POSTs.
                                .requestMatchers("/dev/**").permitAll();
                    } else {
                        // The handbook is for the admin on LAN and in production (owner decision, 2026-11-21): it
                        // describes security and operations. The admin portal links to it.
                        authorize.requestMatchers(HttpMethod.GET, "/docs", "/docs/**").access((authentication,
                                        context) -> new AuthorizationDecision(
                                        isActiveRole(authentication.get(), jdbc, "ADMIN")))
                                .requestMatchers(HttpMethod.HEAD, "/docs", "/docs/**").access((authentication,
                                        context) -> new AuthorizationDecision(
                                        isActiveRole(authentication.get(), jdbc, "ADMIN")))
                                .requestMatchers("/docs", "/docs/**", "/dev/**").denyAll();
                    }
                    if (codeSignIn(mode)) {
                        authorize.requestMatchers(HttpMethod.POST, "/auth/code").permitAll();
                    } else {
                        // Short codes are for LAN parties only; the internet-facing production host never takes them
                        // (owner decision, 2026-12-02).
                        authorize.requestMatchers("/auth/code").denyAll();
                    }
                    authorize.requestMatchers(HttpMethod.GET, "/auth/csrf", "/actuator/health", "/config").permitAll()
                            .requestMatchers(HttpMethod.POST, "/auth/login").permitAll()
                            .requestMatchers(HttpMethod.POST, "/auth/password").authenticated()
                            .requestMatchers(HttpMethod.GET, "/me").authenticated()
                            .requestMatchers(HttpMethod.HEAD, "/me").authenticated()
                            .requestMatchers(HttpMethod.POST, "/auth/logout").authenticated()
                            // Browser timings: players and admins both report them (admin.PerfController).
                            .requestMatchers(HttpMethod.POST, "/perf").authenticated()
                            .requestMatchers("/admin", "/admin/**").access((authentication, context) ->
                                    new AuthorizationDecision(isActiveRole(authentication.get(), jdbc, "ADMIN")))
                            .anyRequest().access((authentication, context) ->
                                    new AuthorizationDecision(isActiveRole(authentication.get(), jdbc, "PLAYER")));
                })
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .addFilterBefore(new OriginFilter(allowedOrigin, mode == AppMode.LAN), org.springframework.security.web.csrf.CsrfFilter.class)
                .addFilterAfter(new JwtCookieFilter(decoder, entry, sessionCookies), org.springframework.security.web.csrf.CsrfFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(entry)
                        .accessDeniedHandler((request, response, exception) -> {
                            if (isDocs(request)) {
                                response.sendRedirect("/admin");
                                return;
                            }
                            response.setStatus(403);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write("{\"code\":\"forbidden\",\"message\":\"That request was blocked. Refresh the page and try again.\"}");
                        }));
        return http.build();
    }

    /**
     * Whether players may sign in with a sign-in code: on the LAN (and in dev, which tests it), never in production,
     * where 4-character codes would face the whole internet.
     */
    static boolean codeSignIn(AppMode mode) {
        return mode == AppMode.DEV || mode == AppMode.LAN;
    }

    private static boolean isDocs(jakarta.servlet.http.HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals("/docs") || path.startsWith("/docs/");
    }

    private static boolean isActiveRole(Authentication authentication, JdbcTemplate jdbc, String role) {
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication) || !authentication.isAuthenticated()) {
            return false;
        }
        Jwt jwt = jwtAuthentication.getToken();
        if (jwt.getSubject() == null || jwt.getId() == null) {
            return false;
        }
        UUID userId;
        UUID sessionId;
        try {
            userId = UUID.fromString(jwt.getSubject());
            sessionId = UUID.fromString(jwt.getId());
        } catch (IllegalArgumentException exception) {
            return false;
        }
        Boolean allowed = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM auth_sessions s JOIN users u ON u.id = s.user_id
                    WHERE s.id = ? AND s.user_id = ? AND s.revoked_at IS NULL
                      AND s.expires_at > now() AND u.status = 'ACTIVE' AND u.role = ?
                )
                """, Boolean.class, sessionId, userId, role);
        return Objects.requireNonNull(allowed, "Role authorization query returned null");
    }
}
