package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.FakeGoogle;
import com.p2picks.app.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Signing in with Google (ADR 0008), against {@link FakeGoogle}. */
class GoogleSignInIntegrationTest extends IntegrationTestSupport {
    private final FakeGoogle google = FakeGoogle.get();

    @Autowired
    private JwtEncoder encoder;

    /** The browser's state after Google sends it back: the redirect and the cookies it set. */
    private record Returned(String location, MockHttpServletResponse response) {
        Cookie cookie(String name) {
            return response.getCookie(name);
        }
    }

    /** Continue with Google, sign in there as this identity, and come back. */
    private Returned signInWithGoogle(String sub, String email, boolean verified) throws Exception {
        MvcResult started = mvc.perform(get("/auth/oauth2/google")).andExpect(status().isFound()).andReturn();
        String location = started.getResponse().getRedirectedUrl();
        assertThat(location).startsWith(google.issuer() + "/authorize?");
        Map<String, String> query = query(URI.create(location).getRawQuery());
        assertThat(query).containsEntry("client_id", FakeGoogle.CLIENT_ID)
                .containsEntry("scope", "openid email").containsEntry("code_challenge_method", "S256")
                .containsKeys("state", "nonce", "code_challenge")
                .containsEntry("redirect_uri", "http://127.0.0.1:8080/api/auth/oauth2/callback/google");
        String code = UUID.randomUUID().toString();
        google.authorize(code, new FakeGoogle.Identity(sub, email, verified, query.get("nonce")));
        MvcResult back = mvc.perform(get("/auth/oauth2/callback/google").param("code", code)
                .param("state", query.get("state")).cookie(started.getResponse().getCookie("google_request")))
                .andExpect(status().isFound()).andReturn();
        return new Returned(back.getResponse().getRedirectedUrl(), back.getResponse());
    }

    private JsonNode pending(Cookie pending) throws Exception {
        return json.readTree(mvc.perform(get("/auth/google/pending").cookie(pending)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private MockHttpServletRequestBuilder signUp(Cookie pending, String body) throws Exception {
        Csrf csrf = csrf();
        return post("/auth/google/sign-up").cookie(pending, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** {@code /welcome} finishing a returning account's sign-in, with the browser's earlier session if any. */
    private MockHttpServletRequestBuilder finishSignIn(Cookie pending, Cookie earlier) throws Exception {
        Csrf csrf = csrf();
        var request = post("/auth/google/sign-in").cookie(pending, csrf.cookie())
                .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token());
        return earlier == null ? request : request.cookie(earlier);
    }

    private JsonNode me(Cookie session) throws Exception {
        return json.readTree(mvc.perform(get("/me").cookie(session)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    @Test
    void aNewPlayerPicksAUsernameAgreesToTheTermsAndStaysSignedInForThirtyDays() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        Returned back = signInWithGoogle(sub, "Casey.Q@example.com", true);
        assertThat(back.location()).isEqualTo("http://127.0.0.1:8080/welcome");
        assertThat(back.cookie("session")).as("nothing is created before the sign-up").isNull();
        assertThat(google.lastTokenRequest()).containsKey("code_verifier")
                .containsEntry("redirect_uri", "http://127.0.0.1:8080/api/auth/oauth2/callback/google");
        Cookie pending = back.cookie("google_pending");
        assertThat(pending.isHttpOnly()).isTrue();

        JsonNode waiting = pending(pending);
        assertThat(waiting.path("kind").asText()).isEqualTo("signUp");
        assertThat(waiting.path("email").asText()).isEqualTo("Casey.Q@example.com");
        assertThat(waiting.path("suggestedUsername").asText()).isEqualTo("caseyq");
        assertThat(waiting.path("admin").asBoolean()).isFalse();

        mvc.perform(signUp(pending, "{\"username\":\"caseyq\",\"agreed\":false}"))
                .andExpect(status().isBadRequest());
        mvc.perform(signUp(pending, "{\"username\":\"no\",\"agreed\":true}")).andExpect(status().isBadRequest());
        String taken = "gtaken" + Math.abs(UUID.randomUUID().hashCode() % 100000);
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, UUID.randomUUID(), taken);
        JsonNode refused = json.readTree(mvc.perform(signUp(pending, "{\"username\":\"" + taken + "\",\"agreed\":true}"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(refused.path("message").asText()).isEqualTo("Someone already has that username.");

        String username = "gp" + Math.abs(UUID.randomUUID().hashCode() % 1000000);
        MockHttpServletResponse created = mvc.perform(signUp(pending,
                "{\"username\":\"" + username.toUpperCase() + "\",\"agreed\":true}")).andExpect(status().isNoContent())
                .andReturn().getResponse();
        Cookie session = created.getCookie("session");
        assertThat(session.getMaxAge()).isEqualTo((int) Duration.ofDays(30).toSeconds());
        assertThat(created.getCookie("google_pending").getMaxAge()).isZero();
        JsonNode user = me(session);
        assertThat(user.path("username").asText()).isEqualTo(username);
        assertThat(user.path("role").asText()).isEqualTo("PLAYER");
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT email::text, terms_accepted_at IS NOT NULL AS agreed FROM users WHERE google_sub = ?
                """, sub);
        assertThat(row).containsEntry("email", "Casey.Q@example.com").containsEntry("agreed", true);
        assertThat(jdbc.queryForObject("""
                SELECT renewable AND expires_at > now() + interval '29 days' FROM auth_sessions
                WHERE user_id = (SELECT id FROM users WHERE google_sub = ?)
                """, Boolean.class, sub)).isTrue();

        // A repeat of the same sign-up (a double tap, or a copied cookie) opens nothing: signing in goes through Google.
        JsonNode repeat = json.readTree(mvc.perform(signUp(pending, "{\"username\":\"other_name\",\"agreed\":true}"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(repeat.path("code").asText()).isEqualTo("already_signed_up");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE google_sub = ?", Integer.class, sub))
                .isOne();

        // Next time, Google signs straight in from /welcome, and a changed email follows. The return sets no session:
        // the browser holds back its SameSite=Strict session cookie there, so the earlier one couldn't be ended.
        Returned again = signInWithGoogle(sub, "casey@example.org", true);
        assertThat(again.location()).isEqualTo("http://127.0.0.1:8080/welcome");
        assertThat(again.cookie("session")).isNull();
        Cookie returning = again.cookie("google_pending");
        assertThat(pending(returning).path("kind").asText()).isEqualTo("signIn");
        MockHttpServletResponse finished = mvc.perform(finishSignIn(returning, session)).andExpect(status().isNoContent())
                .andReturn().getResponse();
        assertThat(finished.getCookie("google_pending").getMaxAge()).isZero();
        Cookie second = finished.getCookie("session");
        assertThat(me(second).path("username").asText()).isEqualTo(username);
        // Once only: the same cookie again (a double tap, or a copy) signs nobody in.
        mvc.perform(finishSignIn(returning, null)).andExpect(status().isGone());
        // The app's own request carried the earlier session cookie, so that session ended.
        mvc.perform(get("/me").cookie(session)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("""
                SELECT revoked_at IS NOT NULL FROM auth_sessions WHERE id = ?::uuid
                """, Boolean.class, decoder.decode(session.getValue()).getId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT email::text FROM users WHERE google_sub = ?", String.class, sub))
                .isEqualTo("casey@example.org");
    }

    @Test
    void anAllowlistedAdminGetsATwelveHourSessionAndLosesAccessWhenRemoved() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        // An unverified email is never an admin's.
        Returned unverified = signInWithGoogle(sub, FakeGoogle.ADMIN_EMAIL, false);
        assertThat(pending(unverified.cookie("google_pending")).path("admin").asBoolean()).isFalse();

        Returned back = signInWithGoogle(sub, FakeGoogle.ADMIN_EMAIL, true);
        Cookie pending = back.cookie("google_pending");
        assertThat(pending(pending).path("admin").asBoolean()).isTrue();
        String username = "ga" + Math.abs(UUID.randomUUID().hashCode() % 1000000);
        Cookie session = mvc.perform(signUp(pending, "{\"username\":\"" + username + "\",\"agreed\":true}"))
                .andExpect(status().isNoContent()).andReturn().getResponse().getCookie("session");
        assertThat(session.getMaxAge()).isEqualTo((int) Duration.ofHours(12).toSeconds());
        assertThat(me(session).path("role").asText()).isEqualTo("ADMIN");
        assertThat(jdbc.queryForObject("""
                SELECT NOT renewable AND expires_at < now() + interval '13 hours' FROM auth_sessions
                WHERE user_id = (SELECT id FROM users WHERE google_sub = ?)
                """, Boolean.class, sub)).isTrue();

        // An admin whose email is no longer listed can't sign in.
        String former = "google-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status, google_sub, email, terms_accepted_at)
                VALUES (?, ?, 1, 'ADMIN', 'ACTIVE', ?, 'former@example.com', now())
                """, UUID.randomUUID(), "gf" + Math.abs(UUID.randomUUID().hashCode() % 1000000), former);
        Returned refused = signInWithGoogle(former, "former@example.com", true);
        assertThat(refused.location()).isEqualTo("http://127.0.0.1:8080/welcome");
        assertThat(refused.cookie("session")).isNull();
        assertThat(pending(refused.cookie("google_pending")).path("message").asText())
                .isEqualTo("This Google account isn't an admin here anymore.");

        // Another Google account showing the same admin email doesn't become a second admin.
        Cookie impostor = signInWithGoogle("google-" + UUID.randomUUID(), FakeGoogle.ADMIN_EMAIL, true)
                .cookie("google_pending");
        JsonNode taken = json.readTree(mvc.perform(signUp(impostor, "{\"username\":\"gimpostor\",\"agreed\":true}"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(taken.path("code").asText()).isEqualTo("admin_taken");
    }

    @Test
    void aFrozenAccountACancelledSignInAndAMissingRequestEachExplainThemselvesOnce() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status, google_sub, terms_accepted_at)
                VALUES (?, ?, 1, 'PLAYER', 'FROZEN', ?, now())
                """, UUID.randomUUID(), "gz" + Math.abs(UUID.randomUUID().hashCode() % 1000000), sub);
        Cookie frozen = signInWithGoogle(sub, "frozen@example.com", true).cookie("google_pending");
        MockHttpServletResponse shown = mvc.perform(get("/auth/google/pending").cookie(frozen))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(json.readTree(shown.getContentAsString()).path("message").asText())
                .isEqualTo("This account is frozen. Talk to the admin.");
        assertThat(shown.getCookie("google_pending").getMaxAge()).as("shown once").isZero();

        // Cancelled at Google: it sends the browser back with an error instead of a code.
        MvcResult started = mvc.perform(get("/auth/oauth2/google")).andReturn();
        String state = query(URI.create(started.getResponse().getRedirectedUrl()).getRawQuery()).get("state");
        MockHttpServletResponse cancelled = mvc.perform(get("/auth/oauth2/callback/google")
                .param("error", "access_denied").param("state", state)
                .cookie(started.getResponse().getCookie("google_request"))).andExpect(status().isFound())
                .andReturn().getResponse();
        assertThat(cancelled.getRedirectedUrl()).isEqualTo("http://127.0.0.1:8080/welcome");
        assertThat(pending(cancelled.getCookie("google_pending")).path("message").asText())
                .isEqualTo("Google sign-in didn't finish. Try again.");

        // A forged return doesn't wipe a sign-up in progress.
        Cookie signingUp = signInWithGoogle("google-" + UUID.randomUUID(), "new@example.com", true)
                .cookie("google_pending");
        MockHttpServletResponse ignored = mvc.perform(get("/auth/oauth2/callback/google").param("code", "x")
                .param("state", "forged").cookie(signingUp)).andExpect(status().isFound()).andReturn().getResponse();
        assertThat(ignored.getCookie("google_pending")).isNull();

        // A return without the browser's own request cookie (a forged or replayed link) signs nobody in.
        google.authorize("stolen", new FakeGoogle.Identity(sub, null, false, "x"));
        MockHttpServletResponse forged = mvc.perform(get("/auth/oauth2/callback/google").param("code", "stolen")
                .param("state", state)).andExpect(status().isFound()).andReturn().getResponse();
        assertThat(forged.getCookie("session")).isNull();
        assertThat(pending(forged.getCookie("google_pending")).path("kind").asText()).isEqualTo("failed");

        mvc.perform(get("/auth/google/pending")).andExpect(status().isNotFound());
        mvc.perform(signUp(new Cookie("google_pending", "forged"), "{\"username\":\"gnope\",\"agreed\":true}"))
                .andExpect(status().isGone());
        mvc.perform(finishSignIn(new Cookie("google_pending", "forged"), null)).andExpect(status().isGone());
        // A sign-up's cookie doesn't sign anyone in.
        mvc.perform(finishSignIn(signingUp, null)).andExpect(status().isGone());

        // Frozen between Google's return and the finish: refused.
        UUID later = UUID.randomUUID();
        String laterSub = "google-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status, google_sub, terms_accepted_at)
                VALUES (?, ?, 1, 'PLAYER', 'ACTIVE', ?, now())
                """, later, "gl" + Math.abs(UUID.randomUUID().hashCode() % 1000000), laterSub);
        Cookie toFinish = signInWithGoogle(laterSub, "later@example.com", true).cookie("google_pending");
        jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", later);
        mvc.perform(finishSignIn(toFinish, null)).andExpect(status().isGone());
    }

    @Test
    void aGoogleSessionRenewsOnceADayWhileUsedAndOtherSessionsDont() throws Exception {
        UUID player = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status, google_sub, terms_accepted_at)
                VALUES (?, ?, 1, 'PLAYER', 'ACTIVE', ?, now())
                """, player, "gr" + Math.abs(UUID.randomUUID().hashCode() % 1000000),
                "google-" + UUID.randomUUID());
        Cookie renewable = issuedTwoDaysAgo(player, true);
        MockHttpServletResponse renewed = mvc.perform(get("/me").cookie(renewable)).andExpect(status().isOk())
                .andReturn().getResponse();
        Cookie fresh = renewed.getCookie("session");
        assertThat(fresh.getMaxAge()).isEqualTo((int) Duration.ofDays(30).toSeconds());
        assertThat(decoder.decode(fresh.getValue()).getId()).as("the same session")
                .isEqualTo(decoder.decode(renewable.getValue()).getId());
        assertThat(jdbc.queryForObject("""
                SELECT expires_at > now() + interval '29 days' FROM auth_sessions WHERE id = ?::uuid
                """, Boolean.class, decoder.decode(fresh.getValue()).getId())).isTrue();
        // Renewed today, so not again on the next request.
        assertThat(mvc.perform(get("/me").cookie(fresh)).andReturn().getResponse().getCookie("session")).isNull();

        // An old token presented again doesn't renew the session a second time the same day.
        assertThat(mvc.perform(get("/me").cookie(renewable)).andReturn().getResponse().getCookie("session")).isNull();

        // However much it's used, a session ends 90 days after its sign-in.
        Cookie old = issuedTwoDaysAgo(player, true);
        jdbc.update("""
                UPDATE auth_sessions SET created_at = now() - interval '80 days', expires_at = now() + interval '5 days'
                WHERE id = ?::uuid
                """, decoder.decode(old.getValue()).getId());
        Cookie capped = mvc.perform(get("/me").cookie(old)).andReturn().getResponse().getCookie("session");
        assertThat(capped.getMaxAge()).isBetween((int) Duration.ofDays(9).toSeconds(),
                (int) Duration.ofDays(10).toSeconds());

        Cookie fixed = issuedTwoDaysAgo(player, false);
        assertThat(mvc.perform(get("/me").cookie(fixed)).andExpect(status().isOk()).andReturn().getResponse()
                .getCookie("session")).isNull();
    }

    @Test
    void deletingAGoogleAccountForgetsItsGoogleIdAndEmail() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        Cookie pending = signInWithGoogle(sub, "leaving@example.com", true).cookie("google_pending");
        String username = "gd" + Math.abs(UUID.randomUUID().hashCode() % 1000000);
        Cookie session = mvc.perform(signUp(pending, "{\"username\":\"" + username + "\",\"agreed\":true}"))
                .andExpect(status().isNoContent()).andReturn().getResponse().getCookie("session");
        UUID id = UUID.fromString(me(session).path("id").asText());
        Csrf csrf = csrf();
        mvc.perform(post("/me/delete").cookie(session, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token()).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"" + username + "\"}"))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForMap("SELECT status, google_sub, email FROM users WHERE id = ?", id))
                .containsEntry("status", "DELETED").containsEntry("google_sub", null).containsEntry("email", null);
        // The same Google account can sign up afresh.
        assertThat(signInWithGoogle(sub, "leaving@example.com", true).location()).endsWith("/welcome");
    }

    private Cookie issuedTwoDaysAgo(UUID player, boolean renewable) {
        UUID session = UUID.randomUUID();
        Instant issued = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant expires = Instant.now().plus(renewable ? 28 : 1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update("""
                INSERT INTO auth_sessions (id, user_id, created_at, expires_at, renewable) VALUES (?, ?, ?, ?, ?)
                """, session, player, OffsetDateTime.ofInstant(issued, java.time.ZoneOffset.UTC),
                OffsetDateTime.ofInstant(expires, java.time.ZoneOffset.UTC), renewable);
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("p2picks-dev").subject(player.toString())
                .id(session.toString()).issuedAt(issued).expiresAt(expires).build();
        return new Cookie("session", encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256)
                .build(), claims)).getTokenValue());
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> values = new HashMap<>();
        for (String pair : raw.split("&")) {
            int equals = pair.indexOf('=');
            values.put(pair.substring(0, equals), URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
        }
        return values;
    }
}
