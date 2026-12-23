package com.p2picks.app.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The admin deletes a player outright; their open bets wash (owner decisions, 2026-11-18). */
class AdminDeletionIntegrationTest extends IntegrationTestSupport {
    private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private String name(String prefix) {
        return prefix + Long.toString(ThreadLocalRandom.current().nextLong(1L << 30), 36);
    }

    private Cookie admin() throws Exception {
        String username = name("adm");
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 4, 'ADMIN', 'ACTIVE')",
                UUID.randomUUID(), username);
        return loginAs(username);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, Cookie session, Object body)
            throws Exception {
        Csrf csrf = csrf();
        request.cookie(session, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(request).andReturn().getResponse();
    }

    /** A player, as Google sign-up makes one (the admin no longer creates players). */
    private UUID create(Cookie admin, String username) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 2, 'PLAYER', 'ACTIVE')", id,
                username);
        return id;
    }

    private UUID table(UUID host, UUID... members) {
        UUID table = UUID.randomUUID();
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            code.append(CODE_ALPHABET.charAt(ThreadLocalRandom.current().nextInt(CODE_ALPHABET.length())));
        }
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Party', '🏈', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, host);
        for (UUID member : members) {
            jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, member);
        }
        return table;
    }

    private void pick(UUID bet, UUID user, String choice) {
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", bet, user);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, ?)", bet, user, choice);
    }

    private String status(UUID bet) {
        return jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet);
    }

    @Test
    void deletingAPlayerWashesTheirOpenBetsAndFreesTheirName() throws Exception {
        Cookie admin = admin();
        UUID host = create(admin, name("hst"));
        String doomedName = name("gon");
        UUID doomed = create(admin, doomedName);
        UUID bystander = create(admin, name("bys"));
        UUID table = table(host, doomed, bystander);

        // An Active bet they picked in, a Pending one they picked in, and one they're not part of.
        UUID active = insertBet(table, doomed, host, "ACTIVE", false, true, 100, 0);
        pick(active, bystander, "No");
        UUID pending = insertBet(table, doomed, host, "PENDING", false, true, 100, 0);
        pick(pending, bystander, "No");
        UUID untouched = insertBet(table, bystander, host, "PENDING", false, true, 100, 0);
        pick(untouched, host, "No");

        Cookie player = loginAs(jdbc.queryForObject("SELECT username::text FROM users WHERE id = ?", String.class,
                host));
        assertThat(send(delete("/admin/players/" + doomed), player, null).getStatus()).isEqualTo(403);
        assertThat(send(delete("/admin/players/" + UUID.randomUUID()), admin, null).getStatus()).isEqualTo(404);

        MockHttpServletResponse deleted = send(delete("/admin/players/" + doomed), admin, null);
        assertThat(deleted.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(deleted.getContentAsString());
        assertThat(body.path("washedBets").asInt()).isEqualTo(2);

        assertThat(status(active)).isEqualTo("WASHED");
        assertThat(status(pending)).isEqualTo("WASHED");
        assertThat(jdbc.queryForObject("SELECT wash_reason FROM bets WHERE id = ?", String.class, pending))
                .isEqualTo("A player's account was deleted");
        assertThat(status(untouched)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE bet_id IN (?, ?)", Integer.class,
                active, pending)).isZero();
        assertThat(jdbc.queryForObject("SELECT text FROM chat_messages WHERE table_id = ? AND kind = 'system' "
                + "AND text LIKE '%washed%' LIMIT 1", String.class, table)).contains("account was deleted");
        assertThat(jdbc.queryForMap("SELECT status, username FROM users WHERE id = ?", doomed))
                .containsEntry("status", "DELETED").containsEntry("username", null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE user_id = ?", Integer.class, doomed))
                .isZero();

        // The name is free again, and deleting twice finds nobody.
        create(admin, doomedName);
        assertThat(send(delete("/admin/players/" + doomed), admin, null).getStatus()).isEqualTo(404);
    }

    @Test
    void aDeletedPlayersResultIsRecordedAsTheyLeaveAndTheHostCanTickIt() throws Exception {
        Cookie admin = admin();
        UUID host = create(admin, name("hst"));
        UUID doomed = create(admin, name("gon"));
        UUID winner = create(admin, name("win"));
        UUID table = table(host, doomed, winner);
        // The doomed player lost 1.50 to the winner on a resolved bet.
        UUID settled = insertBet(table, doomed, host, "SETTLED", false, true, 150, 0);
        pick(settled, winner, "No");
        appendDelta(settled, table, doomed, winner, -150);

        assertThat(send(delete("/admin/players/" + doomed), admin, null).getStatus()).isEqualTo(200);

        // Leaving every table recorded their standing there, against the host.
        var standing = jdbc.queryForMap("""
                SELECT id, host_id, reason, net_cents FROM standings WHERE table_id = ? AND user_id = ?
                """, table, doomed);
        assertThat(standing.get("host_id")).isEqualTo(host);
        assertThat(standing.get("reason")).isEqualTo("left");
        assertThat(((Number) standing.get("net_cents")).longValue()).isEqualTo(-150);

        // The host ticks it on their own: Settled needs nothing from the deleted player.
        Cookie hostCookie = loginAs(jdbc.queryForObject("SELECT username::text FROM users WHERE id = ?",
                String.class, host));
        assertThat(mvc.perform(keyedRequest(org.springframework.http.HttpMethod.PUT,
                "/standings/" + standing.get("id") + "/settled", hostCookie, csrf(), "deleted-tick",
                "{\"settled\":true}")).andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT settled_at IS NOT NULL FROM standings WHERE id = ?", Boolean.class,
                standing.get("id"))).isTrue();

        // Settle table then records the rest: the winner up 1.50, the host even.
        Csrf csrf = csrf();
        MockHttpServletResponse points = mvc.perform(post("/tables/" + table + "/settle-points")
                        .cookie(hostCookie, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                        .header("X-CSRF-TOKEN", csrf.token()).header("Idempotency-Key", "deleted-points"))
                .andReturn().getResponse();
        assertThat(points.getStatus()).isEqualTo(201);
        JsonNode session = json.readTree(points.getContentAsString());
        assertThat(OpenApiSchemas.load("PointsSession").validate(session)).isEmpty();
        assertThat(session.path("standings")).hasSize(2);
        for (JsonNode line : session.path("standings")) {
            long expected = line.path("userId").asText().equals(winner.toString()) ? 150 : 0;
            assertThat(line.path("netCents").asLong()).isEqualTo(expected);
        }
    }
}
