package com.p2picks.app.security;

import com.p2picks.app.common.ApiErrors;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.p2picks.app.common.AppMode;
import jakarta.servlet.DispatcherType;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter;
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
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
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

    /**
     * Checks a token's signature, issuer and timestamps. Decoding is not authentication: a decoded token may belong to
     * a revoked session or a frozen account, so never trust one on its own. Whether its session is still live (and
     * whose role it carries) is one query per request in {@link JwtCookieFilter}; writes lock it again
     * ({@code MutationAuthentication}).
     */
    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtKey, AppMode mode) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtKey).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> shape = jwt -> {
            try {
                UUID.fromString(jwt.getId());
                UUID.fromString(jwt.getSubject());
            } catch (IllegalArgumentException | NullPointerException exception) {
                return OAuth2TokenValidatorResult.failure(INVALID_SESSION);
            }
            return jwt.getExpiresAt() == null || jwt.getIssuedAt() == null
                    ? OAuth2TokenValidatorResult.failure(INVALID_SESSION) : OAuth2TokenValidatorResult.success();
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator(issuer(mode)), shape));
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
        repository.setCookieName(cookies.name("XSRF-TOKEN"));
        repository.setCookieCustomizer(cookie -> cookie.path("/").httpOnly(true).sameSite("Strict")
                .secure(cookies.secure()));
        return repository;
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http, JwtDecoder decoder, CsrfTokenRepository csrfRepository, JdbcTemplate jdbc,
            AppMode mode, SessionCookies sessionCookies, Sessions sessions, GoogleSignIn google,
            @Value("${PVPICKS_ORIGIN:${PVPICKS_DEV_ORIGIN:http://127.0.0.1:8080}}") String allowedOrigin)
            throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, exception) -> {
            ApiErrors.write(response, 401, "unauthorized", ApiErrors.SIGNED_OUT);
        };
        // A browser opening the handbook without an admin session goes to the admin sign-in.
        AuthenticationEntryPoint entry = (request, response, exception) -> {
            if (isDocs(request)) response.sendRedirect("/admin");
            else unauthorized.commence(request, response, exception);
        };
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(cors -> cors.disable())
                // Only the app's own pages may load API responses (and the handbook), whatever proxy is in front.
                .headers(headers -> headers.crossOriginResourcePolicy(policy -> policy.policy(
                        CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy.SAME_ORIGIN)))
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
                        authorize.requestMatchers(HttpMethod.GET, "/docs", "/docs/**").hasRole("ADMIN")
                                .requestMatchers(HttpMethod.HEAD, "/docs", "/docs/**").hasRole("ADMIN")
                                .requestMatchers("/docs", "/docs/**", "/dev/**").denyAll();
                    }
                    if (!passwordSignIn(mode)) {
                        // Production admins sign in with Google only (owner decision, 2026-12-17; ADR 0008).
                        authorize.requestMatchers("/auth/login", "/auth/password").denyAll();
                    }
                    if (codeSignIn(mode)) {
                        authorize.requestMatchers(HttpMethod.POST, "/auth/code").permitAll();
                    } else {
                        // Short codes are for LAN parties only; the internet-facing production host never takes them
                        // (owner decision, 2026-12-02).
                        authorize.requestMatchers("/auth/code").denyAll();
                    }
                    // Google sign-in's start and return, and the sign-up after it (GoogleSignIn); each refuses when
                    // Google sign-in is off.
                    authorize.requestMatchers(HttpMethod.GET, "/auth/oauth2/**", "/auth/google/pending").permitAll()
                            .requestMatchers(HttpMethod.POST, "/auth/google/sign-up").permitAll();
                    authorize.requestMatchers(HttpMethod.GET, "/auth/csrf", "/actuator/health", "/config").permitAll()
                            .requestMatchers(HttpMethod.POST, "/auth/login").permitAll()
                            .requestMatchers(HttpMethod.POST, "/auth/password").authenticated()
                            .requestMatchers(HttpMethod.GET, "/me").authenticated()
                            .requestMatchers(HttpMethod.HEAD, "/me").authenticated()
                            .requestMatchers(HttpMethod.POST, "/auth/logout").authenticated()
                            // Browser timings: players and admins both report them (admin.PerfController).
                            .requestMatchers(HttpMethod.POST, "/perf").authenticated()
                            .requestMatchers("/admin", "/admin/**").hasRole("ADMIN")
                            .anyRequest().hasRole("PLAYER");
                })
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .addFilterBefore(new OriginFilter(allowedOrigin, mode == AppMode.LAN), org.springframework.security.web.csrf.CsrfFilter.class)
                .addFilterAfter(new JwtCookieFilter(decoder, jdbc, entry, sessionCookies, sessions), org.springframework.security.web.csrf.CsrfFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(entry)
                        .accessDeniedHandler((request, response, exception) -> {
                            if (isDocs(request)) {
                                response.sendRedirect("/admin");
                                return;
                            }
                            // A refused CSRF token is its own code: the app refetches the token (rotated by a sign-in
                            // in another tab) and sends the write once more.
                            String code = exception instanceof CsrfException ? "bad_csrf" : "forbidden";
                            ApiErrors.write(response, 403, code, ApiErrors.BLOCKED);
                        }));
        google.configure(http);
        return http.build();
    }

    /**
     * Whether players may sign in with a sign-in code: on the LAN (and in dev, which tests it), never in production,
     * where 4-character codes would face the whole internet.
     */
    static boolean codeSignIn(AppMode mode) {
        return mode == AppMode.DEV || mode == AppMode.LAN;
    }

    /** Whether admins may sign in with a password: dev and LAN; production admins use Google. */
    static boolean passwordSignIn(AppMode mode) {
        return mode == AppMode.DEV || mode == AppMode.LAN;
    }

    private static boolean isDocs(jakarta.servlet.http.HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals("/docs") || path.startsWith("/docs/");
    }
}
