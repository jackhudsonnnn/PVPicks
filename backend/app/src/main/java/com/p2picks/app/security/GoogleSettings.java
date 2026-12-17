package com.p2picks.app.security;

import com.p2picks.app.common.AppMode;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Google sign-in's settings (ADR 0008). It's on when a client id is set, in any mode but LAN, whose players sign in
 * with codes. {@code GET /config} tells the app whether to show the real Continue with Google button.
 *
 * <p>The app's address ({@code PVPICKS_ORIGIN}) is where Google sends the browser back: the backend is served under
 * {@code /api} there (Caddy in production, Vite in dev), so the return address registered with Google is {@code
 * <origin>/api/auth/oauth2/callback/google}.
 */
@Component
public class GoogleSettings {
    private final String clientId;
    private final String clientSecret;
    private final Set<String> admins;
    private final String origin;
    private final boolean enabled;
    private final String issuer;
    private final String authorizationUri;
    private final String tokenUri;
    private final String jwkSetUri;

    GoogleSettings(AppMode mode,
            @Value("${pvpicks.google.client-id:}") String clientId,
            @Value("${pvpicks.google.client-secret:}") String clientSecret,
            @Value("${pvpicks.google.admins:}") String admins,
            @Value("${pvpicks.google.issuer:https://accounts.google.com}") String issuer,
            @Value("${pvpicks.google.authorization-uri:https://accounts.google.com/o/oauth2/v2/auth}") String authorizationUri,
            @Value("${pvpicks.google.token-uri:https://oauth2.googleapis.com/token}") String tokenUri,
            @Value("${pvpicks.google.jwk-set-uri:https://www.googleapis.com/oauth2/v3/certs}") String jwkSetUri,
            @Value("${PVPICKS_ORIGIN:${PVPICKS_DEV_ORIGIN:http://127.0.0.1:8080}}") String origin) {
        this.clientId = clientId.strip();
        this.clientSecret = clientSecret.strip();
        this.enabled = !this.clientId.isEmpty() && mode != AppMode.LAN;
        if (enabled && this.clientSecret.isEmpty()) {
            throw new IllegalStateException("pvpicks.google.client-secret must be set with the client id");
        }
        this.admins = Arrays.stream(admins.split(",")).map(String::strip).filter(email -> !email.isEmpty())
                .map(email -> email.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        this.issuer = issuer;
        this.authorizationUri = authorizationUri;
        this.tokenUri = tokenUri;
        this.jwkSetUri = jwkSetUri;
        this.origin = origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin;
    }

    /** Whether players and admins sign in with Google here. */
    public boolean enabled() {
        return enabled;
    }

    /** Whether a Google-verified email belongs to an admin ({@code pvpicks.google.admins}, case ignored). */
    boolean admin(String verifiedEmail) {
        return verifiedEmail != null && admins.contains(verifiedEmail.toLowerCase(Locale.ROOT));
    }

    String clientId() {
        return clientId;
    }

    String clientSecret() {
        return clientSecret;
    }

    String issuer() {
        return issuer;
    }

    String authorizationUri() {
        return authorizationUri;
    }

    String tokenUri() {
        return tokenUri;
    }

    String jwkSetUri() {
        return jwkSetUri;
    }

    /** An address in the app, such as {@code /welcome}, for redirects after Google. */
    String app(String path) {
        return origin + path;
    }

    /** Where Google sends the browser back, as registered in the Google Cloud console. */
    String redirectUri() {
        return origin + "/api/auth/oauth2/callback/google";
    }
}
