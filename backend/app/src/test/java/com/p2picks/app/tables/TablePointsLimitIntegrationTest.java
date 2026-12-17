package com.p2picks.app.tables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import com.p2picks.app.settlement.PointsLimits;
import jakarta.servlet.http.Cookie;
import java.security.SecureRandom;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

class TablePointsLimitIntegrationTest extends IntegrationTestSupport {
    private static final String CODES = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private PointsLimits limits;

    @Autowired
    private TablePointsLimitService service;

    /** A host, a member and a table, signed in. */
    private record Setup(UUID host, UUID member, UUID table, Cookie hostCookie, Cookie memberCookie, Csrf csrf,
            String memberName) {}

    private Setup setup() throws Exception {
        StringBuilder prefix = new StringBuilder("pl");
        for (int i = 0; i < 6; i++) prefix.append((char) ('a' + RANDOM.nextInt(26)));
        UUID host = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        String hash = passwords.encode("a secure test password");
        jdbc.update("""
                INSERT INTO users (id, username, hue, password_hash, role, status) VALUES
                (?, ?, 1, ?, 'PLAYER', 'ACTIVE'), (?, ?, 1, ?, 'PLAYER', 'ACTIVE')
                """, host, prefix + "h", hash, member, prefix + "m", hash);
        jdbc.update("INSERT INTO tables (id, name, emoji, quickpick_code) VALUES (?, 'Limits', 'T', ?)", table, code());
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, member);
        return new Setup(host, member, table, loginAs(prefix + "h"), loginAs(prefix + "m"), csrf(), prefix + "m");
    }

    private static String code() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 6; i++) code.append(CODES.charAt(RANDOM.nextInt(CODES.length())));
        return code.toString();
    }

    private JsonNode mine(Cookie cookie, UUID table) throws Exception {
        MvcResult result = mvc.perform(get("/tables/" + table + "/my-points-limit").cookie(cookie))
                .andExpect(status().isOk()).andReturn();
        assertThat(result.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("MyPointsLimit").validate(body)).isEmpty();
        return body;
    }

    private JsonNode table(Cookie cookie, UUID table) throws Exception {
        return json.readTree(mvc.perform(get("/tables/" + table).cookie(cookie)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private MvcResult putLimit(Cookie cookie, Csrf csrf, String path, String key, String body) throws Exception {
        return mvc.perform(pointsLimitPut(cookie, csrf, path, key, body)).andReturn();
    }

    /** {@link PointsLimits#blocked} in a transaction of its own. */
    private Optional<PointsLimits.Source> check(UUID user, UUID table, UUID bet, long risk, boolean forFun) {
        Optional<PointsLimits.Source> source = new TransactionTemplate(transactions)
                .execute(status -> limits.blocked(user, table, bet, risk, forFun));
        return source;
    }

    private static String cents(Integer cents) {
        return "{\"limitCents\":" + (cents == null ? "null" : cents) + "}";
    }

    @Test
    void whatYoureDownCountsOnlyThisTableAndEverythingStillRidingOnIt() throws Exception {
        Setup s = setup();
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO tables (id, name, emoji, quickpick_code) VALUES (?, 'Other', 'T', ?)", other, code());
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                other, s.host(), other, s.member());
        UUID corrected = insertDebtBet(s.table(), s.member(), s.host(), "SETTLED", false, false, false, 100, -300);
        appendDebtDelta(corrected, s.table(), s.member(), s.host(), 50);
        insertDebtBet(s.table(), s.member(), s.host(), "SETTLED", false, false, false, 100, 100);
        insertDebtBet(s.table(), s.member(), s.host(), "SETTLED", false, false, true, 100, -5000);
        insertDebtBet(s.table(), s.member(), s.host(), "PENDING", false, true, false, 150, 0);
        insertDebtBet(s.table(), s.member(), s.host(), "PENDING", false, false, false, 700, 0);
        insertDebtBet(s.table(), s.member(), s.host(), "PENDING", true, true, false, 1000, 0);
        insertDebtBet(s.table(), s.member(), s.host(), "ACTIVE", false, true, false, 1000, 0);
        insertDebtReceipt(s.table(), s.host(), s.member(), s.host(), 400, "sent");
        insertDebtReceipt(s.table(), s.host(), s.host(), s.member(), 100, "unpaid");
        insertDebtReceipt(s.table(), s.host(), s.member(), s.host(), 9000, "paid");
        insertDebtBet(other, s.member(), s.host(), "SETTLED", false, false, false, 100, -2000);
        insertDebtReceipt(other, s.host(), s.member(), s.host(), 700, "unpaid");

        // Results -150 (a correction included; points-settled and 4fun left out), riding 150 locked + 1000 open:
        // 1300 down at the table. The host is owed 400 by a send still in its window and owes back 100: 300 more.
        mvc.perform(get("/tables/" + s.table() + "/my-points-limit")).andExpect(status().isUnauthorized());
        JsonNode mine = mine(s.memberCookie(), s.table());
        assertThat(mine.path("downCents").asLong()).isEqualTo(1600);
        assertThat(mine.path("effectiveCents").isNull()).isTrue();
        assertThat(mine.path("appliedBy").isNull()).isTrue();
        assertThat(mine.path("roomCents").isNull()).as("no limit, no room to show").isTrue();
        assertThat(mine(s.memberCookie(), other).path("downCents").asLong()).isEqualTo(2700);
        assertThat(mine(s.hostCookie(), s.table()).path("downCents").asLong()).as("up, so not down").isZero();

        UUID outsider = UUID.randomUUID();
        jdbc.update("INSERT INTO tables (id, name, emoji, quickpick_code) VALUES (?, 'Theirs', 'T', ?)", outsider,
                code());
        mvc.perform(get("/tables/" + outsider + "/my-points-limit").cookie(s.memberCookie()))
                .andExpect(status().isNotFound());
        jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", other);
        mvc.perform(get("/tables/" + other + "/my-points-limit").cookie(s.memberCookie()))
                .andExpect(status().isNotFound());
    }

    @Test
    void theLowestOfTheThreeAppliesAndNoneGoesBelowWhatsRiding() throws Exception {
        Setup s = setup();
        insertDebtBet(s.table(), s.member(), s.host(), "ACTIVE", false, true, false, 1000, 0);
        insertDebtBet(s.table(), s.member(), s.host(), "PENDING", false, true, false, 550, 0);
        String own = "/tables/" + s.table() + "/my-points-limit";
        String member = "/tables/" + s.table() + "/members/" + s.member() + "/points-limit";
        String whole = "/tables/" + s.table() + "/points-limit";

        for (String bad : new String[] {"{}", "{\"limitCents\":-100}", "{\"limitCents\":150}",
                "{\"limitCents\":\"100\"}", "{\"limitCents\":2147483700}", "{\"limitCents\":1.5}"}) {
            assertThat(putLimit(s.memberCookie(), s.csrf(), own, "bad-" + bad.hashCode(), bad).getResponse()
                    .getStatus()).as(bad).isEqualTo(400);
        }

        // Your own: never below the 15.50 you have riding, so 16 is the lowest.
        MvcResult low = putLimit(s.memberCookie(), s.csrf(), own, "own-low", cents(1500));
        assertThat(low.getResponse().getStatus()).isEqualTo(409);
        JsonNode refusal = json.readTree(low.getResponse().getContentAsString());
        assertThat(refusal.path("code").asText()).isEqualTo("points_limit_too_low");
        assertThat(refusal.path("message").asText())
                .isEqualTo("You're 15.50 points down here counting open bets, so your limit can't go below 16.");
        assertThat(putLimit(s.memberCookie(), s.csrf(), own, "own-1", cents(5000)).getResponse().getStatus())
                .isEqualTo(204);
        assertThat(putLimit(s.memberCookie(), s.csrf(), own, "own-1", cents(5000)).getResponse().getStatus())
                .as("a retry replays").isEqualTo(204);
        assertThat(putLimit(s.memberCookie(), s.csrf(), own, "own-1", cents(6000)).getResponse().getStatus())
                .as("a key is for one request").isEqualTo(409);
        JsonNode mine = mine(s.memberCookie(), s.table());
        assertThat(mine.path("ownCents").asInt()).isEqualTo(5000);
        assertThat(mine.path("appliedBy").asText()).isEqualTo("own");
        assertThat(mine.path("roomCents").asLong()).isEqualTo(3450);

        // A host's limit for the member: members can't set it; it applies when it's the lowest.
        assertThat(putLimit(s.memberCookie(), s.csrf(), member, "member-self", cents(3000)).getResponse()
                .getStatus()).isEqualTo(403);
        MvcResult hostLow = putLimit(s.hostCookie(), s.csrf(), member, "member-low", cents(1000));
        assertThat(json.readTree(hostLow.getResponse().getContentAsString()).path("message").asText())
                .as("someone else's exact amount stays private: only the floor")
                .isEqualTo(s.memberName() + " has more riding than that here counting open bets, so their limit "
                        + "can't go below 16.");
        assertThat(putLimit(s.hostCookie(), s.csrf(), member, "member-1", cents(3000)).getResponse().getStatus())
                .isEqualTo(204);
        mine = mine(s.memberCookie(), s.table());
        assertThat(mine.path("hostCents").asInt()).isEqualTo(3000);
        assertThat(mine.path("effectiveCents").asInt()).isEqualTo(3000);
        assertThat(mine.path("appliedBy").asText()).isEqualTo("host");

        // The table's: everyone's, never below the most anyone has riding. A tie goes to the table's.
        assertThat(putLimit(s.memberCookie(), s.csrf(), whole, "table-member", cents(3000)).getResponse()
                .getStatus()).isEqualTo(403);
        MvcResult tableLow = putLimit(s.hostCookie(), s.csrf(), whole, "table-low", cents(1500));
        assertThat(json.readTree(tableLow.getResponse().getContentAsString()).path("message").asText())
                .isEqualTo("Someone here has more riding than that counting open bets, so the table's limit "
                        + "can't go below 16.");
        assertThat(putLimit(s.hostCookie(), s.csrf(), whole, "table-1", cents(3000)).getResponse().getStatus())
                .isEqualTo(204);
        assertThat(mine(s.memberCookie(), s.table()).path("appliedBy").asText()).isEqualTo("table");
        assertThat(mine(s.hostCookie(), s.table()).path("appliedBy").asText()).as("hosts too").isEqualTo("table");

        // A host can limit any member, hosts and themselves included, and remove a limit.
        assertThat(putLimit(s.hostCookie(), s.csrf(), "/tables/" + s.table() + "/members/" + s.host()
                + "/points-limit", "host-self", cents(0)).getResponse().getStatus()).isEqualTo(204);
        assertThat(mine(s.hostCookie(), s.table()).path("appliedBy").asText()).isEqualTo("host");
        assertThat(putLimit(s.hostCookie(), s.csrf(), whole, "table-off", cents(null)).getResponse().getStatus())
                .isEqualTo(204);
        assertThat(mine(s.memberCookie(), s.table()).path("tableCents").isNull()).isTrue();

        // Exactly what's riding is allowed.
        assertThat(putLimit(s.memberCookie(), s.csrf(), own, "own-exact", cents(1600)).getResponse().getStatus())
                .isEqualTo(204);
        assertThat(mine(s.memberCookie(), s.table()).path("roomCents").asLong()).isEqualTo(50);

        UUID outsider = UUID.randomUUID();
        jdbc.update("INSERT INTO tables (id, name, emoji, quickpick_code) VALUES (?, 'Theirs', 'T', ?)", outsider,
                code());
        assertThat(putLimit(s.memberCookie(), s.csrf(), "/tables/" + outsider + "/my-points-limit", "outsider",
                cents(100)).getResponse().getStatus()).isEqualTo(404);
        assertThat(putLimit(s.hostCookie(), s.csrf(), "/tables/" + s.table() + "/members/" + UUID.randomUUID()
                + "/points-limit", "nobody", cents(100)).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void hostsSeeOnlyTheLimitsTheySetAndEveryoneSeesTheTables() throws Exception {
        Setup s = setup();
        jdbc.update("UPDATE table_members SET own_points_limit_cents = 700, host_points_limit_cents = 900 "
                + "WHERE table_id = ? AND user_id = ?", s.table(), s.member());
        jdbc.update("UPDATE tables SET points_limit_cents = 5000 WHERE id = ?", s.table());
        JsonNode hostView = table(s.hostCookie(), s.table());
        assertThat(hostView.path("pointsLimitCents").asInt()).isEqualTo(5000);
        assertThat(hostView.path("memberPointsLimits").path(s.member().toString()).asInt()).isEqualTo(900);
        assertThat(hostView.path("memberPointsLimits").has(s.host().toString())).isFalse();
        assertThat(hostView.toString()).doesNotContain("700");
        JsonNode memberView = table(s.memberCookie(), s.table());
        assertThat(memberView.path("pointsLimitCents").asInt()).isEqualTo(5000);
        assertThat(memberView.has("memberPointsLimits")).isFalse();
        jdbc.update("UPDATE tables SET points_limit_cents = NULL WHERE id = ?", s.table());
        JsonNode none = table(s.memberCookie(), s.table());
        assertThat(none.has("pointsLimitCents")).as("sent as null").isTrue();
        assertThat(none.path("pointsLimitCents").isNull()).isTrue();
    }

    @Test
    void changesTellOnlyThoseWhoMaySeeThem() throws Exception {
        Setup s = setup();
        mvc.perform(pointsLimitPut(s.hostCookie(), s.csrf(), "/tables/" + s.table() + "/points-limit", "t",
                cents(100))).andExpect(status().isNoContent());
        mvc.perform(pointsLimitPut(s.hostCookie(), s.csrf(), "/tables/" + s.table() + "/members/" + s.member()
                + "/points-limit", "m", cents(200))).andExpect(status().isNoContent());
        mvc.perform(pointsLimitPut(s.memberCookie(), s.csrf(), "/tables/" + s.table() + "/my-points-limit", "o",
                cents(300))).andExpect(status().isNoContent());
        mvc.perform(pointsLimitPut(s.memberCookie(), s.csrf(), "/tables/" + s.table() + "/my-points-limit", "o2",
                cents(300))).andExpect(status().isNoContent());
        assertThat(events(null, s.table()).stream()
                .filter(event -> List.of("table.settings.changed.v1", "table.member.points_limit.changed.v1")
                        .contains(event.path("eventType").asText()))
                .map(event -> event.path("eventType").asText() + ":"
                        + (event.path("payload").has("own") ? event.path("payload").path("own").asText() : "-"))
                .toList()).containsExactly("table.settings.changed.v1:-",
                "table.member.points_limit.changed.v1:false", "table.member.points_limit.changed.v1:true");
    }

    @Test
    void checksNameTheLimitThatAppliesAndSkip4funAndTheBetBeingReplaced() throws Exception {
        Setup s = setup();
        UUID open = insertDebtBet(s.table(), s.member(), s.host(), "ACTIVE", false, true, false, 400, 0);
        jdbc.update("UPDATE table_members SET own_points_limit_cents = 500 WHERE table_id = ? AND user_id = ?",
                s.table(), s.member());
        assertThat(check(s.member(), s.table(), null, 100, false)).isEmpty();
        assertThat(check(s.member(), s.table(), null, 101, false))
                .contains(PointsLimits.Source.OWN);
        assertThat(check(s.member(), s.table(), null, 10_000, true))
                .as("4fun").isEmpty();
        assertThat(check(s.member(), s.table(), open, 500, false))
                .as("the bet's own pick is replaced, not added").isEmpty();
        jdbc.update("UPDATE table_members SET host_points_limit_cents = 450 WHERE table_id = ? AND user_id = ?",
                s.table(), s.member());
        assertThat(check(s.member(), s.table(), null, 100, false))
                .contains(PointsLimits.Source.HOST);
        jdbc.update("UPDATE tables SET points_limit_cents = 450 WHERE id = ?", s.table());
        assertThat(check(s.member(), s.table(), null, 100, false))
                .as("a tie goes to the table's").contains(PointsLimits.Source.TABLE);
        assertThat(PointsLimits.Source.HOST.noun()).isEqualTo("the points limit the host set for you here");
        assertThat(new PointsLimits.Limits(null, null, null).source()).isNull();
        assertThat(Optional.ofNullable(new PointsLimits.Limits(300, null, 200).effectiveCents())).contains(200);
    }

    @Test
    void loweringALimitWaitsForAPickInFlightAndThenCountsIt() throws Exception {
        Setup s = setup();
        Jwt jwt = decoder.decode(s.memberCookie().getValue());
        var picked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            // A pick in flight: it holds the table's lock, as every writer that adds risk does, and adds 10.00.
            var pick = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM tables WHERE id = ? FOR UPDATE", UUID.class, s.table());
                insertDebtBet(s.table(), s.member(), s.host(), "ACTIVE", false, true, false, 1000, 0);
                picked.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            assertThat(picked.await(10, TimeUnit.SECONDS)).isTrue();
            var lower = executor.submit(() -> {
                started.countDown();
                try {
                    return service.setOwn(jwt, s.table(), 500, "race");
                } finally {
                    finished.countDown();
                }
            });
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(finished.await(500, TimeUnit.MILLISECONDS)).as("waits for the table").isFalse();
            release.countDown();
            pick.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> lower.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(TablePointsLimitService.TooLow.class);
            assertThat(jdbc.queryForObject("""
                    SELECT own_points_limit_cents FROM table_members WHERE table_id = ? AND user_id = ?
                    """, Integer.class, s.table(), s.member())).isNull();
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void schemaStoresNoneZeroAndPositiveLimitsOnly() throws Exception {
        Setup s = setup();
        jdbc.update("UPDATE tables SET points_limit_cents = 0 WHERE id = ?", s.table());
        assertThatThrownBy(() -> jdbc.update("UPDATE tables SET points_limit_cents = -1 WHERE id = ?", s.table()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE table_members SET host_points_limit_cents = -1 WHERE table_id = ?",
                s.table())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE table_members SET own_points_limit_cents = -1 WHERE table_id = ?",
                s.table())).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
