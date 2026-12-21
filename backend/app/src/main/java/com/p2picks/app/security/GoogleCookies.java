package com.p2picks.app.security;

import com.p2picks.app.common.AppMode;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

/**
 * Google sign-in's two short-lived cookies, signed with the session key so the browser can carry them but not change
 * them. Each has its own issuer, so neither can pass as a session or as the other.
 * <ul>
 *   <li>{@code google_request}: the sign-in in progress (state, nonce, PKCE verifier), from the start until Google
 *   sends the browser back; SameSite=Lax, because that return is a navigation from Google's site. 10 minutes.</li>
 *   <li>{@code google_pending}: what the app finishes at {@code /welcome} after Google: a returning account's
 *   sign-in, a new account's sign-up (the Google id and email the server vouches for), or why sign-in failed.
 *   SameSite=Strict. 10 minutes.</li>
 * </ul>
 */
@Component
class GoogleCookies {
    static final String REQUEST = "google_request";
    static final String PENDING = "google_pending";
    private static final Duration REQUEST_LIFETIME = Duration.ofMinutes(10);
    private static final Duration PENDING_LIFETIME = Duration.ofMinutes(10);

    /** What {@code /welcome} finishes: a returning account's sign-in, a new account to name, or why sign-in failed. */
    sealed interface Pending {
        /** {@code id}: this cookie's own, so it signs in once ({@code GoogleSignUpController}). */
        record SignIn(UUID accountId, String id) implements Pending {}

        record SignUp(String googleSub, String email, boolean admin) implements Pending {}

        record Failed(String message) implements Pending {}
    }

    private final JwtEncoder encoder;
    private final SessionCookies cookies;
    private final String requestIssuer;
    private final String pendingIssuer;
    private final JwtDecoder requests;
    private final JwtDecoder pendings;

    GoogleCookies(JwtEncoder encoder, SecretKey jwtKey, SessionCookies cookies, AppMode mode) {
        this.encoder = encoder;
        this.cookies = cookies;
        this.requestIssuer = SessionSecurity.issuer(mode) + "-google-request";
        this.pendingIssuer = SessionSecurity.issuer(mode) + "-google-pending";
        this.requests = decoder(jwtKey, requestIssuer);
        this.pendings = decoder(jwtKey, pendingIssuer);
    }

    private static JwtDecoder decoder(SecretKey key, String issuer) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(Duration.ZERO),
                new JwtIssuerValidator(issuer)));
        return decoder;
    }

    String request(OAuth2AuthorizationRequest request) {
        JwtClaimsSet.Builder claims = claims(requestIssuer, REQUEST_LIFETIME)
                .claim("state", request.getState())
                .claim("authorizationUri", request.getAuthorizationUri())
                .claim("clientId", request.getClientId())
                .claim("redirectUri", request.getRedirectUri())
                .claim("scopes", java.util.List.copyOf(request.getScopes()))
                .claim("parameters", Map.copyOf(request.getAdditionalParameters()))
                .claim("attributes", Map.copyOf(request.getAttributes()))
                .claim("requestUri", request.getAuthorizationRequestUri());
        return cookie(REQUEST, sign(claims), REQUEST_LIFETIME, "Lax");
    }

    /** The sign-in in progress, if its cookie is present, untampered and unexpired. */
    Optional<OAuth2AuthorizationRequest> request(HttpServletRequest request) {
        return read(request, REQUEST, requests).map(jwt -> OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri(jwt.getClaimAsString("authorizationUri"))
                .clientId(jwt.getClaimAsString("clientId"))
                .redirectUri(jwt.getClaimAsString("redirectUri"))
                .scopes(new LinkedHashSet<>(strings(jwt.getClaimAsStringList("scopes"))))
                .state(jwt.getClaimAsString("state"))
                .additionalParameters(jwt.getClaimAsMap("parameters"))
                .attributes(jwt.getClaimAsMap("attributes"))
                .authorizationRequestUri(jwt.getClaimAsString("requestUri"))
                .build());
    }

    String clearRequest() {
        return cookie(REQUEST, "", Duration.ZERO, "Lax");
    }

    String pending(Pending pending) {
        JwtClaimsSet.Builder claims = claims(pendingIssuer, PENDING_LIFETIME);
        switch (pending) {
            case Pending.SignIn signIn -> claims.claim("kind", "signIn").claim("sub", signIn.accountId().toString())
                    .id(signIn.id());
            case Pending.SignUp signUp -> {
                claims.claim("kind", "signUp").claim("sub", signUp.googleSub()).claim("admin", signUp.admin());
                if (signUp.email() != null) claims.claim("email", signUp.email());
            }
            case Pending.Failed failed -> claims.claim("kind", "failed").claim("message", failed.message());
        }
        return cookie(PENDING, sign(claims), PENDING_LIFETIME, "Strict");
    }

    Optional<Pending> pending(HttpServletRequest request) {
        return read(request, PENDING, pendings).map(jwt -> switch (String.valueOf(jwt.getClaimAsString("kind"))) {
            case "signIn" -> new Pending.SignIn(UUID.fromString(jwt.getSubject()), jwt.getId());
            case "signUp" -> new Pending.SignUp(jwt.getSubject(), jwt.getClaimAsString("email"),
                    Boolean.TRUE.equals(jwt.getClaimAsBoolean("admin")));
            default -> new Pending.Failed(jwt.getClaimAsString("message"));
        });
    }

    String clearPending() {
        return cookie(PENDING, "", Duration.ZERO, "Strict");
    }

    private JwtClaimsSet.Builder claims(String issuer, Duration lifetime) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        return JwtClaimsSet.builder().issuer(issuer).issuedAt(now).expiresAt(now.plus(lifetime));
    }

    private String sign(JwtClaimsSet.Builder claims) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
                .getTokenValue();
    }

    private String cookie(String name, String value, Duration maxAge, String sameSite) {
        return ResponseCookie.from(cookies.name(name), value).httpOnly(true).secure(cookies.secure()).sameSite(sameSite).path("/")
                .maxAge(maxAge).build().toString();
    }

    private Optional<Jwt> read(HttpServletRequest request, String base, JwtDecoder decoder) {
        Cookie[] all = request.getCookies();
        if (all == null) return Optional.empty();
        String name = cookies.name(base);
        return Arrays.stream(all).filter(cookie -> cookie.getName().equals(name)).map(Cookie::getValue)
                .filter(value -> !value.isEmpty()).findFirst().flatMap(value -> {
                    try {
                        return Optional.of(decoder.decode(value));
                    } catch (JwtException invalid) {
                        return Optional.empty();
                    }
                });
    }

    private static Collection<String> strings(java.util.List<String> values) {
        return values == null ? java.util.List.of() : values;
    }
}
