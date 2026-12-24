package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MvcResult;

class AuthIntegrationTest extends IntegrationTestSupport {
    @Test
    void writesRequireOriginAndCsrfAndLogoutRevokesSession() throws Exception {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, 'login_user', 2, 'ADMIN', 'ACTIVE')",
                userId);
        Cookie session = loginAs("login_user");
        MvcResult me = mvc.perform(get("/me").cookie(session)).andExpect(status().isOk()).andReturn();
        JsonNode current = json.readTree(me.getResponse().getContentAsString());
        assertThat(current.path("username").asText()).isEqualTo("login_user");
        assertThat(current.path("role").asText()).isEqualTo("ADMIN");
        assertThat(OpenApiSchemas.load("CurrentUser").validate(current)).isEmpty();
        Cookie tampered = new Cookie("session", "x" + session.getValue().substring(1));
        // A session the server won't accept is cleared from the browser, and never blocks the public config.
        MvcResult rejected = mvc.perform(get("/me").cookie(tampered)).andExpect(status().isUnauthorized()).andReturn();
        assertThat(rejected.getResponse().getHeaders("Set-Cookie"))
                .anySatisfy(header -> assertThat(header).startsWith("session=").contains("Max-Age=0"));
        mvc.perform(get("/config").cookie(tampered)).andExpect(status().isOk());
        Csrf csrf = csrf();
        // No Origin, a foreign Origin, or no CSRF header: refused before the write.
        mvc.perform(post("/auth/logout").header("X-CSRF-TOKEN", csrf.token()).cookie(session, csrf.cookie()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/auth/logout").header("Origin", "http://evil.example")
                        .header("X-CSRF-TOKEN", csrf.token()).cookie(session, csrf.cookie()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/auth/logout").header("Origin", "http://127.0.0.1:8080").cookie(session, csrf.cookie()))
                .andExpect(status().isForbidden());
        // A token from before rotation is refused with its own code, so the app fetches a new one and resends.
        Csrf rotated = csrf();
        mvc.perform(post("/auth/logout").header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", csrf.token()).cookie(session, rotated.cookie()))
                .andExpect(status().isForbidden())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("bad_csrf"));
        mvc.perform(post("/auth/logout").header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", rotated.token()).cookie(session, rotated.cookie()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/me").cookie(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void signingOutOfOtherDevicesKeepsThisSessionAndEndsTheRest() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'others_user', 1, 'PLAYER', 'ACTIVE'), (?, 'others_seen', 1, 'PLAYER', 'ACTIVE')
                """, userId, otherUser);
        Cookie here = loginAs("others_user");
        Cookie phone = loginAs("others_user");
        Cookie laptop = loginAs("others_user");
        Cookie bystander = loginAs("others_seen");
        Csrf csrf = csrf();
        MvcResult result = mvc.perform(post("/auth/logout-others").header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", csrf.token()).cookie(here, csrf.cookie()))
                .andExpect(status().isOk()).andReturn();
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        assertThat(body.path("ended").asInt()).isEqualTo(2);
        assertThat(OpenApiSchemas.load("LogoutOthersResult").validate(body)).isEmpty();
        // This session still works and keeps its cookie; the others and other people's are untouched or ended.
        assertThat(result.getResponse().getHeaders("Set-Cookie")).noneMatch(h -> h.startsWith("session="));
        mvc.perform(get("/me").cookie(here)).andExpect(status().isOk());
        mvc.perform(get("/me").cookie(phone)).andExpect(status().isUnauthorized());
        mvc.perform(get("/me").cookie(laptop)).andExpect(status().isUnauthorized());
        mvc.perform(get("/me").cookie(bystander)).andExpect(status().isOk());
        // A repeat ends none; a missing CSRF header is refused before the write.
        mvc.perform(post("/auth/logout-others").header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", csrf.token()).cookie(here, csrf.cookie()))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.ended")
                        .value(0));
        mvc.perform(post("/auth/logout-others").header("Origin", "http://127.0.0.1:8080").cookie(here, csrf.cookie()))
                .andExpect(status().isForbidden());
    }

    @Test
    void authenticatedRequestsKeepTheCsrfTokenUntilSignInOrLogout() throws Exception {
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, 'csrfkeep', 1, 'PLAYER', 'ACTIVE')",
                UUID.randomUUID());
        Cookie session = loginAs("csrfkeep");
        Csrf csrf = csrf();
        MvcResult read = mvc.perform(get("/me").cookie(session, csrf.cookie())).andExpect(status().isOk()).andReturn();
        assertThat(read.getResponse().getHeaders("Set-Cookie")).noneMatch(cookie -> cookie.startsWith("XSRF-TOKEN="));
        for (String body : new String[] {"{\"friends\":\"closed\",\"following\":\"open\",\"followers\":\"closed\"}",
                "{\"friends\":\"open\",\"following\":\"closed\",\"followers\":\"closed\"}"}) {
            MvcResult update = mvc.perform(invitePreferencesPut(session, csrf, UUID.randomUUID().toString(), body))
                    .andExpect(status().isNoContent()).andReturn();
            assertThat(update.getResponse().getHeaders("Set-Cookie")).noneMatch(cookie -> cookie.startsWith("XSRF-TOKEN="));
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    Sessions sessions;

    @Test
    void signingInAsAnAccountWorksButNotForFrozenOrMissingAccounts() throws Exception {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, 'pwless_user', 1, 'PLAYER', 'ACTIVE')",
                userId);
        String token = sessions.signInAs(userId, null);
        mvc.perform(get("/me").cookie(new Cookie("session", token))).andExpect(status().isOk());
        assertThat(sessions.signInAs(UUID.randomUUID(), null)).isNull();
        jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", userId);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> sessions.signInAs(userId, null))
                .isInstanceOf(Sessions.Frozen.class);
        // The demo's endpoints exist only with the demo on; here they're open but absent. A stale session cookie
        // (e.g. after a demo reset wiped sessions) doesn't turn them into a 401.
        mvc.perform(get("/dev/demo").cookie(new Cookie("session", "stale.token.value")))
                .andExpect(status().isNotFound());
        // The Dev page works signed out in dev: with dev data off here, its paths are absent, not unauthorized.
        mvc.perform(get("/dev/sports")).andExpect(status().isNotFound());
        mvc.perform(get("/dev/demo")).andExpect(status().isNotFound());
    }

    @Test
    void freezingOrExpiryEndsASession() throws Exception {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, 'frozen_user', 1, 'ADMIN', 'ACTIVE')",
                userId);
        Cookie session = loginAs("frozen_user");
        mvc.perform(get("/me").cookie(session)).andExpect(status().isOk());
        jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", userId);
        mvc.perform(get("/me").cookie(session)).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", userId);
        mvc.perform(get("/me").cookie(session)).andExpect(status().isOk());
        jdbc.update("""
                UPDATE auth_sessions SET created_at = now() - interval '1 minute', expires_at = now() - interval '1 second'
                WHERE user_id = ?
                """, userId);
        mvc.perform(get("/me").cookie(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void adminRoutesRequireAnActiveAdministratorAndUseTheCurrentDatabaseRole() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'roleplayer', 1, 'PLAYER', 'ACTIVE'),
                       (?, 'roleadmin', 1, 'ADMIN', 'ACTIVE')
                """, userId,
                adminId);
        mvc.perform(get("/admin")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/perf/live")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/users/" + userId + "/audit")).andExpect(status().isUnauthorized());

        Cookie session = loginAs("roleplayer");
        mvc.perform(get("/admin").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/perf/live").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/users/" + userId + "/audit").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/security-probe").cookie(session)).andExpect(status().isForbidden());
        Csrf actionCsrf = csrf();
        mvc.perform(post("/admin/security-probe").cookie(session, actionCsrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", actionCsrf.token()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/tables").cookie(session)).andExpect(status().isOk());

        session = loginAs("roleadmin");
        mvc.perform(get("/admin/security-probe").cookie(session)).andExpect(status().isNoContent());
        JsonNode admin = json.readTree(mvc.perform(get("/me").cookie(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(admin.path("role").asText()).isEqualTo("ADMIN");
        mvc.perform(get("/tables").cookie(session)).andExpect(status().isForbidden());
        mvc.perform(post("/tables").cookie(session, actionCsrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", actionCsrf.token())
                        .header("Idempotency-Key", "admin-create")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Blocked\",\"emoji\":\"🏈\",\"startingPointsCents\":10000}"))
                .andExpect(status().isForbidden());
        JsonNode live = json.readTree(mvc.perform(get("/admin/perf/live").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("PerfLive").validate(live)).isEmpty();
        mvc.perform(post("/admin/security-probe").cookie(session, actionCsrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/security-probe").cookie(session, actionCsrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", actionCsrf.token()))
                .andExpect(status().isNoContent());
        Cookie anotherAdminSession = loginAs("roleadmin");
        Csrf logoutCsrf = csrf();
        mvc.perform(post("/auth/logout").cookie(anotherAdminSession, logoutCsrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", logoutCsrf.token()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/me").cookie(anotherAdminSession)).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", adminId);
        mvc.perform(get("/admin/users/" + userId + "/audit").cookie(session)).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", adminId);
        jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE user_id = ?", adminId);
        mvc.perform(get("/admin/users/" + userId + "/audit").cookie(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void accountRolesAreImmutableWithoutBlockingOtherUpdates() {
        UUID player = UUID.randomUUID();
        UUID admin = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'fixedplayer', 1, 'PLAYER', 'ACTIVE'),
                       (?, 'fixedadmin', 1, 'ADMIN', 'ACTIVE')
                """, player, admin);
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", player))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET role = 'PLAYER' WHERE id = ?", admin))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update("UPDATE users SET role = role, hue = 2 WHERE id = ?", player)).isEqualTo(1);
        assertThat(jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", admin)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, player))
                .isEqualTo("PLAYER");
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, admin))
                .isEqualTo("ADMIN");
    }
}
