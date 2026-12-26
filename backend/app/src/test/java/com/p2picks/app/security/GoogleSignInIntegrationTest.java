package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.FakeGoogle;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Signing in with Google (ADR 0008), against {@link FakeGoogle}. */
class GoogleSignInIntegrationTest extends IntegrationTestSupport {
    private final FakeGoogle google = FakeGoogle.get();

    @Autowired
    private SignupRequests requests;

    @Autowired
    private JwtEncoder encoder;

    /** The hourly cleanup of share links, which is internal to the social module. */
    @Autowired
    @Qualifier("invitationExpiry")
    private Object expiry;

    /** Every test signs in from one address, and together they pass its sign-in limits, which aren't tested here. */
    @BeforeEach
    void freshSignInLimits() {
        jdbc.update("DELETE FROM counters WHERE key LIKE 'rate:auth.%'");
    }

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
    void aNewPlayerRequestsAUsernameAndOnceApprovedStaysSignedInForThirtyDays() throws Exception {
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
        MockHttpServletResponse requested = mvc.perform(signUp(pending,
                "{\"username\":\"" + username.toUpperCase() + "\",\"agreed\":true}")).andExpect(status().isAccepted())
                .andReturn().getResponse();
        assertThat(json.readTree(requested.getContentAsString()).path("message").asText())
                .isEqualTo(SignupRequests.REQUESTED);
        assertThat(requested.getCookie("session")).as("nothing is signed in before the admin approves").isNull();
        assertThat(requested.getCookie("google_pending").getMaxAge()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE google_sub = ?", Integer.class, sub)).isZero();
        // One request per Google account.
        JsonNode twice = json.readTree(mvc.perform(signUp(pending, "{\"username\":\"other_name\",\"agreed\":true}"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(twice.path("code").asText()).isEqualTo("already_requested");
        // Signing in again before the admin decides says it's waiting.
        assertThat(pending(signInWithGoogle(sub, "Casey.Q@example.com", true).cookie("google_pending"))
                .path("message").asText()).isEqualTo(SignupRequests.WAITING);

        JsonNode approved = approve(sub);
        assertThat(approved.path("username").asText()).isEqualTo(username);
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT email::text, role, terms_accepted_at IS NOT NULL AS agreed FROM users WHERE google_sub = ?
                """, sub);
        assertThat(row).containsEntry("email", "Casey.Q@example.com").containsEntry("role", "PLAYER")
                .containsEntry("agreed", true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM signup_requests WHERE google_sub = ?", Integer.class, sub))
                .isZero();

        Cookie session = finishedSignIn(sub, "Casey.Q@example.com");
        assertThat(session.getMaxAge()).isEqualTo((int) Duration.ofDays(30).toSeconds());
        JsonNode user = me(session);
        assertThat(user.path("username").asText()).isEqualTo(username);
        assertThat(user.path("role").asText()).isEqualTo("PLAYER");
        assertThat(jdbc.queryForObject("""
                SELECT renewable AND expires_at > now() + interval '29 days' FROM auth_sessions
                WHERE user_id = (SELECT id FROM users WHERE google_sub = ?)
                """, Boolean.class, sub)).isTrue();

        // The old sign-up cookie (a double tap, or a copy) opens nothing: signing in goes through Google.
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
        String username = "gd" + Math.abs(UUID.randomUUID().hashCode() % 1000000);
        Cookie session = joined(sub, "leaving@example.com", username);
        UUID id = UUID.fromString(me(session).path("id").asText());
        // A request left over for the same Google account (filed before it became an admin, say) goes too.
        jdbc.update("INSERT INTO signup_requests (id, google_sub, email, username) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), sub, "leaving@example.com", "gx" + Math.abs(UUID.randomUUID().hashCode() % 1000000));
        Csrf csrf = csrf();
        mvc.perform(post("/me/delete").cookie(session, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token()).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"" + username + "\"}"))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForMap("SELECT status, google_sub, email FROM users WHERE id = ?", id))
                .containsEntry("status", "DELETED").containsEntry("google_sub", null).containsEntry("email", null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM signup_requests WHERE google_sub = ? OR email = ?",
                Integer.class, sub, "leaving@example.com")).isZero();
        // The same Google account can ask to join afresh.
        assertThat(pending(signInWithGoogle(sub, "leaving@example.com", true).cookie("google_pending")).path("kind")
                .asText()).isEqualTo("signUp");
    }

    private Cookie admin() throws Exception {
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES (?, 'reqadmin', 1, 'ADMIN', 'ACTIVE')
                ON CONFLICT (username) DO NOTHING
                """, UUID.randomUUID());
        return loginAs("reqadmin");
    }

    private String requestId(String sub) {
        return jdbc.queryForObject("SELECT id::text FROM signup_requests WHERE google_sub = ?", String.class, sub);
    }

    private MockHttpServletRequestBuilder adminWrite(MockHttpServletRequestBuilder request) throws Exception {
        Csrf csrf = csrf();
        return request.cookie(admin(), csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token());
    }

    /** The admin lets in this Google account's waiting request. */
    private JsonNode approve(String sub) throws Exception {
        JsonNode approved = json.readTree(mvc.perform(adminWrite(post("/admin/signup-requests/" + requestId(sub)
                + "/approve"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(approved.path("accountId").asText()).isNotEmpty();
        return approved;
    }

    /** Continue with Google as a returning account and finish at /welcome: the new session. */
    private Cookie finishedSignIn(String sub, String email) throws Exception {
        Cookie returning = signInWithGoogle(sub, email, true).cookie("google_pending");
        return mvc.perform(finishSignIn(returning, null)).andExpect(status().isNoContent()).andReturn().getResponse()
                .getCookie("session");
    }

    /** A new player: asks to join, the admin approves, and they sign in. */
    private Cookie joined(String sub, String email, String username) throws Exception {
        Cookie pending = signInWithGoogle(sub, email, true).cookie("google_pending");
        mvc.perform(signUp(pending, "{\"username\":\"" + username + "\",\"agreed\":true}"))
                .andExpect(status().isAccepted());
        approve(sub);
        return finishedSignIn(sub, email);
    }

    private void request(String sub, String username) throws Exception {
        Cookie pending = signInWithGoogle(sub, sub + "@example.com", true).cookie("google_pending");
        mvc.perform(signUp(pending, "{\"username\":\"" + username + "\",\"agreed\":true}"))
                .andExpect(status().isAccepted());
    }

    /**
     * Joining needs the admin's approval (owner decision, 2026-12-23): admins list waiting requests and decline them,
     * which keeps nothing (they may ask again); a request holds its username; a request over 30 days old is gone;
     * players can't see the list.
     */
    @Test
    void adminsListAndDeclineRequestsWhichHoldTheirUsernameAndExpire() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        String username = "rq" + Math.abs(UUID.randomUUID().hashCode() % 1000000);
        request(sub, username);

        JsonNode page = json.readTree(mvc.perform(get("/admin/signup-requests").cookie(admin()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode mine = null;
        for (JsonNode item : page.path("items")) if (item.path("username").asText().equals(username)) mine = item;
        assertThat(mine).isNotNull();
        assertThat(OpenApiSchemas.load("SignupRequest").validate(mine)).isEmpty();
        assertThat(mine.path("email").asText()).isEqualTo(sub + "@example.com");
        mvc.perform(get("/admin/signup-requests").param("cursor", "nope").cookie(admin()))
                .andExpect(status().isBadRequest());
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES (?, 'reqplayer', 1, 'PLAYER', 'ACTIVE')
                ON CONFLICT (username) DO NOTHING
                """, UUID.randomUUID());
        mvc.perform(get("/admin/signup-requests").cookie(loginAs("reqplayer"))).andExpect(status().isForbidden());

        // Another Google account can't ask for the same username while it waits.
        Cookie other = signInWithGoogle("google-" + UUID.randomUUID(), "other@example.com", true)
                .cookie("google_pending");
        JsonNode held = json.readTree(mvc.perform(signUp(other, "{\"username\":\"" + username + "\",\"agreed\":true}"))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(held.path("code").asText()).isEqualTo("username_taken");

        String id = requestId(sub);
        for (int i = 0; i < 2; i++) {
            mvc.perform(adminWrite(delete("/admin/signup-requests/" + id))).andExpect(status().isNoContent());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM signup_requests WHERE id = ?::uuid", Integer.class, id))
                .isZero();
        // Reading the list (it shows emails) is audited; a decline is too, with nothing about who it was.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM admin_audit_log WHERE action = 'view_signup_requests' AND subject_id IS NULL
                """, Integer.class)).isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM admin_audit_log WHERE action = 'decline_signup' AND subject_id IS NULL
                  AND query IS NULL AND created_at > now() - interval '1 minute'
                """, Integer.class)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log WHERE query LIKE ? OR query = ?",
                Integer.class, "%" + sub + "%", username)).isZero();
        mvc.perform(adminWrite(post("/admin/signup-requests/" + id + "/approve"))).andExpect(status().isNotFound());
        // Declined, they may ask again.
        assertThat(pending(signInWithGoogle(sub, sub + "@example.com", true).cookie("google_pending")).path("kind")
                .asText()).isEqualTo("signUp");

        // Over 30 days old: not waiting, not listed, and the daily cleanup deletes it.
        String stale = "google-" + UUID.randomUUID();
        request(stale, "st" + Math.abs(UUID.randomUUID().hashCode() % 1000000));
        jdbc.update("UPDATE signup_requests SET created_at = now() - interval '31 days' WHERE google_sub = ?", stale);
        assertThat(pending(signInWithGoogle(stale, stale + "@example.com", true).cookie("google_pending")).path("kind")
                .asText()).isEqualTo("signUp");
        mvc.perform(adminWrite(post("/admin/signup-requests/" + requestId(stale) + "/approve")))
                .andExpect(status().isNotFound());
        requests.deleteExpired();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM signup_requests WHERE google_sub = ?", Integer.class,
                stale)).isZero();
    }

    @Test
    void approvingAuditsTheNewAccountAndRefusesAUsernameTakenMeanwhile() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        String username = "ra" + Math.abs(UUID.randomUUID().hashCode() % 1000000);
        request(sub, username);
        UUID account = UUID.fromString(approve(sub).path("accountId").asText());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM admin_audit_log WHERE action = 'approve_signup' AND subject_id = ? AND query IS NULL
                """, Integer.class, account)).isOne();

        // A player renamed to it while the request waited: approving says so and keeps the request.
        String taken = "google-" + UUID.randomUUID();
        String name = "rt" + Math.abs(UUID.randomUUID().hashCode() % 1000000);
        request(taken, name);
        jdbc.update("UPDATE signup_requests SET username = ? WHERE google_sub = ?", name + "x", taken);
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')",
                UUID.randomUUID(), name + "x");
        JsonNode refused = json.readTree(mvc.perform(adminWrite(post("/admin/signup-requests/" + requestId(taken)
                + "/approve"))).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(refused.path("message").asText()).isEqualTo(SignupRequests.NAME_TAKEN);
        assertThat(requestId(taken)).isNotNull();
    }

    /** A friend link made by a new player, {@code days} old. */
    private UUID linkMadeDaysAgo(int days) throws Exception {
        UUID maker = UUID.randomUUID();
        UUID token = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')", maker,
                "lm" + maker.toString().substring(0, 8));
        jdbc.update("""
                INSERT INTO share_links (id, token_digest, from_id, created_at)
                VALUES (?, sha256(convert_to(?, 'UTF8')), ?, now() - make_interval(days => ?))
                """, UUID.randomUUID(), token.toString(), maker, days);
        return token;
    }

    private void age(UUID token, int days) {
        jdbc.update("""
                UPDATE share_links SET created_at = now() - make_interval(days => ?)
                WHERE token_digest = sha256(convert_to(?, 'UTF8'))
                """, days, token.toString());
    }

    private void requestFrom(String sub, String username, String linkToken) throws Exception {
        Cookie pending = signInWithGoogle(sub, sub + "@example.com", true).cookie("google_pending");
        mvc.perform(signUp(pending, json.writeValueAsString(Map.of("username", username, "agreed", true, "linkToken",
                linkToken)))).andExpect(status().isAccepted());
    }

    private int openLink(UUID token, Cookie session) throws Exception {
        return mvc.perform(get("/share-links/" + token).cookie(session)).andReturn().getResponse().getStatus();
    }

    private static String name(String prefix) {
        return prefix + Math.abs(UUID.randomUUID().hashCode() % 1000000);
    }

    private Integer linksWith(UUID token) {
        return jdbc.queryForObject("SELECT count(*) FROM share_links WHERE token_digest = sha256(convert_to(?, 'UTF8'))",
                Integer.class, token.toString());
    }

    /** Waiting for the admin doesn't use up the link someone signed up from (owner decision, 2026-12-26). */
    @Test
    void lettingSomeoneInStartsTheDaysOfTheLinkTheyCameFromAgain() throws Exception {
        String sub = "google-" + UUID.randomUUID();
        UUID token = linkMadeDaysAgo(6);
        requestFrom(sub, name("rl"), token.toString());
        age(token, 20);
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, 'linkbystander', 1, 'PLAYER', "
                + "'ACTIVE') ON CONFLICT (username) DO NOTHING", UUID.randomUUID());
        assertThat(openLink(token, loginAs("linkbystander"))).as("still over 7 days old for anyone else").isEqualTo(404);
        ReflectionTestUtils.invokeMethod(expiry, "expire");
        assertThat(linksWith(token)).as("kept while the request waits").isOne();

        approve(sub);
        Cookie session = finishedSignIn(sub, sub + "@example.com");
        assertThat(openLink(token, session)).isEqualTo(200);
        Csrf csrf = csrf();
        mvc.perform(post("/share-links/" + token + "/accept").cookie(session, csrf.cookie())
                .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token()))
                .andExpect(status().isNoContent());
        age(token, 7);
        ReflectionTestUtils.invokeMethod(expiry, "expire");
        assertThat(linksWith(token)).isZero();
    }

    @Test
    void aLinkThatIsUsedOldOrNotOneNeverStopsASignUpOrComesBack() throws Exception {
        // Already 7 days old when they asked, or not a link at all: the request is filed without it.
        UUID old = linkMadeDaysAgo(7);
        String late = "google-" + UUID.randomUUID();
        requestFrom(late, name("ro"), old.toString());
        approve(late);
        assertThat(openLink(old, finishedSignIn(late, late + "@example.com"))).isEqualTo(404);
        requestFrom("google-" + UUID.randomUUID(), name("rn"), "not-a-token");

        // Someone else used it meanwhile: it stays used, with its own age.
        UUID used = linkMadeDaysAgo(1);
        String second = "google-" + UUID.randomUUID();
        requestFrom(second, name("ru"), used.toString());
        jdbc.update("""
                UPDATE share_links SET used_by = (SELECT id FROM users WHERE google_sub = ?)
                WHERE token_digest = sha256(convert_to(?, 'UTF8'))
                """, late, used.toString());
        approve(second);
        assertThat(openLink(used, finishedSignIn(second, second + "@example.com"))).isEqualTo(404);

        // Declined: nothing keeps the link, so the hourly cleanup takes it.
        UUID declined = linkMadeDaysAgo(1);
        String refused = "google-" + UUID.randomUUID();
        requestFrom(refused, name("rd"), declined.toString());
        age(declined, 8);
        mvc.perform(adminWrite(delete("/admin/signup-requests/" + requestId(refused))))
                .andExpect(status().isNoContent());
        ReflectionTestUtils.invokeMethod(expiry, "expire");
        assertThat(linksWith(declined)).isZero();

        // Its maker's account deleted (their links go with it): the request stays, and can still be approved.
        UUID gone = linkMadeDaysAgo(1);
        String orphan = "google-" + UUID.randomUUID();
        requestFrom(orphan, name("rg"), gone.toString());
        jdbc.update("DELETE FROM share_links WHERE token_digest = sha256(convert_to(?, 'UTF8'))", gone.toString());
        approve(orphan);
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
