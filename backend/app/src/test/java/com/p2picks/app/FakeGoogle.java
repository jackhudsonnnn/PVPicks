package com.p2picks.app;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * A stand-in for Google's OAuth endpoints, for Google sign-in tests (never the real Google): a token endpoint that
 * answers a code the test {@linkplain #authorize authorized} with an RS256-signed ID token, and the key set to check it.
 */
public final class FakeGoogle {
    public static final String CLIENT_ID = "test-client.apps.googleusercontent.com";
    public static final String CLIENT_SECRET = "test-secret";
    /** The allowlisted admin ({@code pvpicks.google.admins}). */
    public static final String ADMIN_EMAIL = "boss@example.com";

    /** Who a code signs in as, and the nonce from the sign-in it answers. */
    public record Identity(String sub, String email, boolean emailVerified, String nonce) {}

    private static final FakeGoogle INSTANCE = new FakeGoogle();

    private final HttpServer server;
    private final RSAKey key;
    private final Map<String, Identity> codes = new ConcurrentHashMap<>();
    /** The last token request's form, to check PKCE and the redirect URI. */
    private volatile Map<String, String> lastTokenRequest = Map.of();

    private FakeGoogle() {
        try {
            key = new RSAKeyGenerator(2048).keyID("fake-google").generate();
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
        server.createContext("/token", this::token);
        server.createContext("/certs", exchange -> send(exchange, 200, new JWKSet(key.toPublicJWK()).toString()));
        server.start();
    }

    public static FakeGoogle get() {
        return INSTANCE;
    }

    public String issuer() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Turns Google sign-in on against this server. */
    public static void register(DynamicPropertyRegistry registry) {
        FakeGoogle google = get();
        registry.add("pvpicks.google.client-id", () -> CLIENT_ID);
        registry.add("pvpicks.google.client-secret", () -> CLIENT_SECRET);
        registry.add("pvpicks.google.admins", () -> "someone@example.com, " + ADMIN_EMAIL.toUpperCase());
        registry.add("pvpicks.google.issuer", google::issuer);
        registry.add("pvpicks.google.authorization-uri", () -> google.issuer() + "/authorize");
        registry.add("pvpicks.google.token-uri", () -> google.issuer() + "/token");
        registry.add("pvpicks.google.jwk-set-uri", () -> google.issuer() + "/certs");
    }

    /** What Google does when the person signs in: a one-time code for this identity. */
    public void authorize(String code, Identity identity) {
        codes.put(code, identity);
    }

    public Map<String, String> lastTokenRequest() {
        return lastTokenRequest;
    }

    private void token(HttpExchange exchange) throws IOException {
        Map<String, String> form = form(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        lastTokenRequest = form;
        Identity identity = codes.remove(form.getOrDefault("code", ""));
        String expectedAuth = "Basic " + java.util.Base64.getEncoder().encodeToString(
                (CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
        if (identity == null || !expectedAuth.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            send(exchange, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        try {
            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer()).audience(CLIENT_ID)
                    .subject(identity.sub()).claim("email", identity.email())
                    .claim("email_verified", identity.emailVerified()).claim("nonce", identity.nonce())
                    .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).build();
            SignedJWT idToken = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID())
                    .type(JOSEObjectType.JWT).build(), claims);
            idToken.sign(new RSASSASigner(key));
            send(exchange, 200, """
                    {"access_token":"fake-access","token_type":"Bearer","expires_in":3600,"scope":"openid email",
                     "id_token":"%s"}""".formatted(idToken.serialize()));
        } catch (Exception failure) {
            send(exchange, 500, "{}");
        }
    }

    private static Map<String, String> form(String body) {
        Map<String, String> values = new HashMap<>();
        for (String pair : body.split("&")) {
            int equals = pair.indexOf('=');
            if (equals < 0) continue;
            values.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
        }
        return values;
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
