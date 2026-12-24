package com.p2picks.app.points;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * The starting points model (domain rules, "Starting points"): points, top-ups, Settle table, standings recorded on
 * leaving and removal, the host's Settled tick and who sees standings.
 */
class PointsIntegrationTest extends IntegrationTestSupport {
    @Autowired
    TablePoints tablePoints;

    /** A table of 10 starting points: its host first, then the members. Usernames get a random suffix. */
    private record Table(UUID id, UUID host, List<UUID> members, Map<UUID, Cookie> sessions) {
        Cookie as(UUID user) {
            return sessions.get(user);
        }

        UUID member(int i) {
            return members.get(i);
        }
    }

    private Table table(int members) throws Exception {
        String suffix = Integer.toString(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999));
        UUID table = UUID.randomUUID();
        UUID host = user("ph" + suffix);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Points', 'T', 1000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, host);
        Map<UUID, Cookie> sessions = new HashMap<>();
        sessions.put(host, loginAs("ph" + suffix));
        List<UUID> ids = new java.util.ArrayList<>();
        for (int i = 0; i < members; i++) {
            UUID member = user("pm" + i + suffix);
            jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table, member);
            sessions.put(member, loginAs("pm" + i + suffix));
            ids.add(member);
        }
        return new Table(table, host, List.copyOf(ids), sessions);
    }

    private UUID user(String username) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')", id,
                username);
        return id;
    }

    private MockHttpServletResponse send(HttpMethod method, String path, Cookie session, String key, String body)
            throws Exception {
        return mvc.perform(keyedRequest(method, path, session, csrf(), key, body)).andReturn().getResponse();
    }

    private JsonNode read(String path, Cookie session) throws Exception {
        return json.readTree(mvc.perform(get(path).cookie(session)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    private JsonNode balance(Table table, UUID member) throws Exception {
        for (JsonNode row : read("/tables/" + table.id() + "/balances", table.as(table.host()))) {
            assertThat(OpenApiSchemas.load("TableBalance").validate(row)).isEmpty();
            if (row.path("userId").asText().equals(member.toString())) return row;
        }
        throw new AssertionError("No balance for " + member);
    }

    private String code(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString()).path("code").asText();
    }

    private JsonNode message(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString()).path("message");
    }

    @Test
    void pointsCountResultsTopUpsAndWhatsInPlayButNeverAnOpenPick() throws Exception {
        Table t = table(2);
        UUID ann = t.member(0);
        UUID bob = t.member(1);
        // Ann won 3 from Bob; she has 1 riding on a locked pot.
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 300, 300);
        insertBet(t.id(), ann, t.host(), "PENDING", false, true, 100, 0);
        // Bob is in an open bet for 5: that's not in anyone's points, only in his own free points.
        UUID open = insertBet(t.id(), bob, t.host(), "ACTIVE", false, true, 500, 0);

        assertThat(balance(t, ann).path("pointsCents").asLong()).isEqualTo(1200);
        assertThat(balance(t, ann).path("resultsCents").asLong()).isEqualTo(300);
        assertThat(balance(t, bob).path("pointsCents").asLong()).isEqualTo(700);
        assertThat(balance(t, bob).path("resultsCents").asLong()).isEqualTo(-300);
        assertThat(balance(t, t.host()).path("pointsCents").asLong()).isEqualTo(1000);

        // A 3-point pick doesn't fit Bob's 2 free points.
        UUID other = insertBet(t.id(), ann, t.host(), "ACTIVE", false, false, 300, 0);
        jdbc.update("UPDATE bets SET locks_at = now() + interval '1 hour' WHERE id = ?", other);
        MockHttpServletResponse refused = send(HttpMethod.PUT, "/bets/" + other + "/pick", t.as(bob), "pick",
                "{\"choice\":\"Yes\"}");
        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(code(refused)).isEqualTo("not_enough_points");
        assertThat(message(refused).asText()).isEqualTo("You have 2 points free here; this needs 3 points.");

        // Open bets count by who's in, not by who has picked: someone in without a pick (the host's No guess) holds
        // the same as a pick, so free points never tell anyone who has picked (fairness audit, 2026-12-22).
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", open, t.host());
        assertThat(tablePoints.of(t.host(), t.id()).orElseThrow().openCents()).isEqualTo(BigInteger.valueOf(500));
        assertThat(tablePoints.of(bob, t.id()).orElseThrow().openCents()).isEqualTo(BigInteger.valueOf(500));
    }

    @Test
    void aTopUpGivesBackWhatAMemberIsDownButNeverWhatsInPlayOrTheHost() throws Exception {
        Table t = table(3);
        UUID ann = t.member(0);
        UUID bob = t.member(1);
        UUID cat = t.member(2);
        // Ann lost 4 to Bob and has 2 riding on a locked pot; Cat is even with 1 riding.
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 400, -400);
        insertBet(t.id(), ann, t.host(), "PENDING", false, true, 200, 0);
        insertBet(t.id(), cat, t.host(), "PENDING", false, true, 100, 0);
        String path = "/tables/" + t.id() + "/members/" + ann + "/top-up";
        assertThat(balance(t, ann).path("pointsCents").asLong()).isEqualTo(400);
        // A top-up gives back what she's down, never what's in play: once her pot lands she's at most at the start
        // plus what she wins.
        assertThat(balance(t, ann).path("topUpAvailableCents").asLong()).isEqualTo(400);
        assertThat(balance(t, cat).path("pointsCents").asLong()).isEqualTo(900);
        assertThat(balance(t, cat).path("topUpAvailableCents").asLong()).isZero();
        MockHttpServletResponse inPlay = send(HttpMethod.POST, "/tables/" + t.id() + "/members/" + cat + "/top-up",
                t.as(t.host()), "in-play", null);
        assertThat(inPlay.getStatus()).isEqualTo(409);
        assertThat(code(inPlay)).isEqualTo("top_up_not_needed");
        assertThat(message(inPlay).asText()).isEqualTo("They aren't down here, so there's nothing to top up.");

        assertThat(send(HttpMethod.POST, path, t.as(bob), "member", null).getStatus()).isEqualTo(403);
        Cookie outsider = loginAs(jdbc.queryForObject("SELECT username::text FROM users WHERE id = ?", String.class,
                table(0).host()));
        assertThat(send(HttpMethod.POST, path, outsider, "outsider", null).getStatus()).isEqualTo(404);

        MockHttpServletResponse done = send(HttpMethod.POST, path, t.as(t.host()), "top-up", null);
        assertThat(done.getStatus()).isEqualTo(200);
        assertThat(json.readTree(done.getContentAsString()).path("amountCents").asLong()).isEqualTo(400);
        MockHttpServletResponse replay = send(HttpMethod.POST, path, t.as(t.host()), "top-up", null);
        assertThat(json.readTree(replay.getContentAsString()).path("amountCents").asLong()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM top_ups WHERE table_id = ?", Integer.class, t.id()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT text FROM chat_messages WHERE table_id = ? AND system_event = 'top_up' AND system_subject_id = ?
                """, String.class, t.id(), ann)).isEqualTo("A member was topped up by 4 points");
        assertThat(eventCount("table.points.changed.v1", t.id())).isEqualTo(1);

        JsonNode after = balance(t, ann);
        assertThat(after.path("pointsCents").asLong()).isEqualTo(800);
        assertThat(after.path("topUpsCents").asLong()).isEqualTo(400);
        assertThat(after.path("topUpAvailableCents").asLong()).isZero();
        assertThat(after.path("resultsCents").asLong()).as("results don't change").isEqualTo(-400);

        MockHttpServletResponse again = send(HttpMethod.POST, path, t.as(t.host()), "again", null);
        assertThat(again.getStatus()).isEqualTo(409);
        assertThat(code(again)).isEqualTo("top_up_not_needed");
        insertBet(t.id(), t.host(), bob, "SETTLED", false, true, 500, -500);
        assertThat(balance(t, t.host()).path("topUpAvailableCents").asLong()).as("the host's way back is Settle table")
                .isZero();
        MockHttpServletResponse self = send(HttpMethod.POST, "/tables/" + t.id() + "/members/" + t.host() + "/top-up",
                t.as(t.host()), "self", null);
        assertThat(self.getStatus()).isEqualTo(409);
        assertThat(code(self)).isEqualTo("top_up_self");
        assertThat(message(self).asText())
                .isEqualTo("Hosts can't top themselves up. Settle the table to put everyone back at the start.");
    }

    @Test
    void settleTableRecordsEveryoneOnOneCardAndPutsThemBackAtTheStart() throws Exception {
        Table t = table(2);
        UUID ann = t.member(0);
        UUID bob = t.member(1);
        // Ann won 2.50 from Bob, the host topped Bob up, and Ann has 1 on a locked pot that's still running.
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 250, 250);
        assertThat(send(HttpMethod.POST, "/tables/" + t.id() + "/members/" + bob + "/top-up", t.as(t.host()), "up",
                null).getStatus()).isEqualTo(200);
        UUID running = insertBet(t.id(), ann, bob, "PENDING", false, true, 100, 0);
        String path = "/tables/" + t.id() + "/settle-points";

        assertThat(send(HttpMethod.POST, path, t.as(ann), "member", null).getStatus()).isEqualTo(403);
        MockHttpServletResponse done = send(HttpMethod.POST, path, t.as(t.host()), "settle", null);
        assertThat(done.getStatus()).isEqualTo(201);
        JsonNode session = json.readTree(done.getContentAsString());
        assertThat(OpenApiSchemas.load("PointsSession").validate(session)).isEmpty();
        Map<String, long[]> lines = new HashMap<>();
        session.path("standings").forEach(line -> lines.put(line.path("userId").asText(),
                new long[] {line.path("netCents").asLong(), line.path("topUpsCents").asLong()}));
        assertThat(lines).hasSize(3);
        assertThat(lines.get(ann.toString())).containsExactly(250, 0);
        assertThat(lines.get(bob.toString())).containsExactly(-250, 250);
        assertThat(lines.get(t.host().toString())).containsExactly(0, 0);
        // Up first.
        assertThat(session.path("standings").get(0).path("userId").asText()).isEqualTo(ann.toString());

        MockHttpServletResponse replay = send(HttpMethod.POST, path, t.as(t.host()), "settle", null);
        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(json.readTree(replay.getContentAsString()).path("id").asText())
                .isEqualTo(session.path("id").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_sessions WHERE table_id = ?", Integer.class,
                t.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM chat_messages WHERE table_id = ? AND kind = 'settlement' AND session_id = ?
                """, Integer.class, t.id(), UUID.fromString(session.path("id").asText()))).isEqualTo(1);

        // Everyone is back at the start, less what's still in play; top-ups start over.
        assertThat(balance(t, ann).path("pointsCents").asLong()).isEqualTo(900);
        assertThat(balance(t, bob).path("pointsCents").asLong()).isEqualTo(1000);
        assertThat(balance(t, bob).path("topUpsCents").asLong()).isZero();
        assertThat(balance(t, bob).path("resultsCents").asLong()).isZero();

        // The running pot ends after the session: its result counts toward the next one.
        jdbc.update("UPDATE bets SET status = 'SETTLED', closed_at = clock_timestamp() WHERE id = ?", running);
        appendDelta(running, t.id(), ann, bob, 100);
        assertThat(balance(t, ann).path("pointsCents").asLong()).isEqualTo(1100);
        MockHttpServletResponse second = send(HttpMethod.POST, path, t.as(t.host()), "settle-2", null);
        assertThat(second.getStatus()).isEqualTo(201);
        // With nothing new it's refused (no all-even card), and the settles read says so ahead, to the host only.
        MockHttpServletResponse third = send(HttpMethod.POST, path, t.as(t.host()), "settle-3", null);
        assertThat(third.getStatus()).isEqualTo(409);
        assertThat(code(third)).isEqualTo("settle_nothing_to_record");
        assertThat(message(third).asText())
                .isEqualTo("No points have moved since the last settle, so settle once a bet with points ends.");
        JsonNode hostSettles = read("/tables/" + t.id() + "/settles", t.as(t.host()));
        assertThat(hostSettles.path("viewerCanSettle").asBoolean()).isFalse();
        assertThat(hostSettles.path("settleNote").asText()).startsWith("No points have moved");
        JsonNode annSettles = read("/tables/" + t.id() + "/settles", t.as(ann));
        assertThat(annSettles.path("viewerCanSettle").asBoolean()).isFalse();
        assertThat(annSettles.path("settleNote").isNull()).isTrue();
        // Everyone sees every settle, newest first, each with the tickets whose points it recorded.
        assertThat(annSettles.path("items")).hasSize(2);
        assertThat(annSettles.path("items").get(1).path("id").asText()).isEqualTo(session.path("id").asText());
        String firstTickets = "/tables/" + t.id() + "/settles/" + session.path("id").asText() + "/tickets";
        JsonNode tickets = read(firstTickets, t.as(ann));
        assertThat(tickets.path("items")).hasSize(1);
        JsonNode ticket = tickets.path("items").get(0);
        assertThat(ticket.path("results")).hasSize(2);
        assertThat(ticket.at("/results/0/userId").asText()).isEqualTo(ann.toString());
        assertThat(ticket.at("/results/0/deltaCents").asLong()).isEqualTo(250);
        assertThat(ticket.at("/results/1/deltaCents").asLong()).isEqualTo(-250);
        JsonNode secondTickets = read("/tables/" + t.id() + "/settles/" + annSettles.path("items").get(0)
                .path("id").asText() + "/tickets", t.as(t.host()));
        assertThat(secondTickets.path("items")).extracting(item -> item.path("betId").asText())
                .containsExactly(running.toString());
        Table other = table(0);
        assertThat(mvc.perform(get(firstTickets.replace(t.id().toString(), other.id().toString()))
                .cookie(other.as(other.host()))).andReturn().getResponse().getStatus()).as("another table's settle")
                .isEqualTo(404);
        assertThat(mvc.perform(get(firstTickets).cookie(other.as(other.host()))).andReturn().getResponse()
                .getStatus()).as("not a member").isEqualTo(404);
        // Results that cancel out (Ann wins 0.50 from Bob, then loses it back) still moved points: they're recorded,
        // so both become final.
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 50, 50);
        UUID back = insertBet(t.id(), ann, bob, "SETTLED", false, true, 50, -50);
        assertThat(balance(t, ann).path("resultsCents").asLong()).isZero();
        assertThat(read("/tables/" + t.id() + "/settles", t.as(t.host())).path("viewerCanSettle").asBoolean())
                .isTrue();
        assertThat(send(HttpMethod.POST, path, t.as(t.host()), "settle-3b", null).getStatus()).isEqualTo(201);
        assertThat(read("/bets/" + back, t.as(t.host())).path("resultFinal").asBoolean()).isTrue();
        // Ann wins 3 more from Bob and leaves: her Left standing has her +3, so the next card alone doesn't add up
        // (Bob down 3, the host even).
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 300, 300);
        assertThat(send(HttpMethod.DELETE, "/tables/" + t.id() + "/members/" + ann, t.as(ann), "leave", null)
                .getStatus()).isEqualTo(204);
        MockHttpServletResponse fourth = send(HttpMethod.POST, path, t.as(t.host()), "settle-4", null);
        Map<String, Long> afterLeave = new HashMap<>();
        json.readTree(fourth.getContentAsString()).path("standings")
                .forEach(line -> afterLeave.put(line.path("userId").asText(), line.path("netCents").asLong()));
        assertThat(afterLeave).containsOnly(Map.entry(bob.toString(), -300L), Map.entry(t.host().toString(), 0L));
        // Its chat card lists Ann last, marked as having left, so the card alone adds up to zero (owner decision,
        // 2026-12-22); the previous cards' leavers aren't on it.
        JsonNode card = null;
        for (JsonNode message : read("/chat/" + t.id() + "/messages", t.as(t.host())).path("items")) {
            if (message.path("kind").asText().equals("settlement")) card = message;
        }
        assertThat(card).isNotNull();
        assertThat(OpenApiSchemas.load("ChatMessage").validate(card)).isEmpty();
        JsonNode cardLines = card.path("sessionSummary").path("standings");
        assertThat(cardLines).hasSize(3);
        JsonNode last = cardLines.get(2);
        assertThat(last.path("userId").asText()).isEqualTo(ann.toString());
        assertThat(last.path("departed").asText()).isEqualTo("left");
        assertThat(last.path("netCents").asLong()).isEqualTo(300);
        assertThat(cardLines.get(0).has("departed")).isFalse();
        long total = 0;
        for (JsonNode line : cardLines) total += line.path("netCents").asLong();
        assertThat(total).isZero();
        // Every card, with the Left and Removed standings recorded since the previous one, adds up to zero: points
        // only move between players.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (
                    SELECT COALESCE(s.session_id, (SELECT ts.id FROM table_sessions ts
                                                  WHERE ts.table_id = s.table_id AND ts.created_at > s.created_at
                                                  ORDER BY ts.created_at LIMIT 1)) AS card
                    FROM standings s WHERE s.table_id = ? GROUP BY 1 HAVING sum(s.net_cents) <> 0) x
                """, Integer.class, t.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_sessions WHERE table_id = ?", Integer.class,
                t.id())).isEqualTo(4);
        JsonNode settles = read("/tables/" + t.id() + "/settles", t.as(bob));
        for (JsonNode settle : settles.path("items")) {
            assertThat(OpenApiSchemas.load("PastSettle").validate(settle)).isEmpty();
        }
        assertThat(settles.path("items").get(0).path("standings")).isEqualTo(cardLines);
    }

    @Test
    void startingPointsAreWholePointsSetByTheHostAndNeverBelowWhatsRiding() throws Exception {
        Table t = table(2);
        UUID ann = t.member(0);
        String path = "/tables/" + t.id() + "/starting-points";
        for (int bad : new int[] {0, 150, 10_000_100}) {
            MockHttpServletResponse refused = send(HttpMethod.PUT, path, t.as(t.host()), "bad-" + bad,
                    "{\"startingPointsCents\":" + bad + "}");
            assertThat(refused.getStatus()).isEqualTo(400);
            assertThat(message(refused).asText()).isEqualTo(StartingPoints.MESSAGE);
        }
        assertThat(send(HttpMethod.PUT, path, t.as(ann), "member", "{\"startingPointsCents\":2000}").getStatus())
                .isEqualTo(403);

        // Ann lost 5 and has 4.50 riding: the start can't go below 9.50, so 10 whole points.
        insertBet(t.id(), ann, t.member(1), "SETTLED", false, true, 500, -500);
        insertBet(t.id(), ann, t.host(), "PENDING", false, true, 450, 0);
        MockHttpServletResponse low = send(HttpMethod.PUT, path, t.as(t.host()), "low", "{\"startingPointsCents\":900}");
        assertThat(low.getStatus()).isEqualTo(409);
        assertThat(code(low)).isEqualTo("starting_points_too_low");
        assertThat(message(low).asText())
                .isEqualTo("Someone here has more riding than that, so the starting points can't go below 10.");

        assertThat(send(HttpMethod.PUT, path, t.as(t.host()), "raise", "{\"startingPointsCents\":2000}").getStatus())
                .isEqualTo(204);
        // Everyone moves by the same amount.
        assertThat(balance(t, ann).path("pointsCents").asLong()).isEqualTo(1050);
        assertThat(balance(t, t.member(1)).path("pointsCents").asLong()).isEqualTo(2500);
        assertThat(read("/tables/" + t.id(), t.as(ann)).path("startingPointsCents").asLong()).isEqualTo(2000);
    }

    @Test
    void leavingEvenStillRecordsAStandingSoTheirResultsAreFinal() throws Exception {
        Table t = table(2);
        UUID ann = t.member(0);
        UUID bob = t.member(1);
        UUID won = insertBet(t.id(), ann, bob, "SETTLED", false, true, 100, 100);
        UUID lost = insertBet(t.id(), ann, bob, "SETTLED", false, true, 100, -100);
        assertThat(read("/bets/" + won, t.as(t.host())).path("resultFinal").asBoolean()).isFalse();

        assertThat(send(HttpMethod.DELETE, "/tables/" + t.id() + "/members/" + ann, t.as(ann), "leave", null)
                .getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForMap("""
                SELECT host_id, reason, net_cents, top_ups_cents FROM standings WHERE table_id = ? AND user_id = ?
                """, t.id(), ann)).containsEntry("host_id", t.host()).containsEntry("reason", "left")
                .containsEntry("net_cents", 0L).containsEntry("top_ups_cents", 0L);
        // Nobody can change a result of someone who's gone: both are final now.
        assertThat(read("/bets/" + won, t.as(t.host())).path("resultFinal").asBoolean()).isTrue();
        assertThat(read("/bets/" + lost, t.as(t.host())).path("resultFinal").asBoolean()).isTrue();
        // Bob's own results with Ann are final too (they're the same bets), and his points don't move.
        assertThat(balance(t, bob).path("resultsCents").asLong()).isZero();
    }

    @Test
    void onlyTheHostAStandingIsWithTicksItEvenAfterHandingOver() throws Exception {
        Table t = table(2);
        UUID ann = t.member(0);
        UUID bob = t.member(1);
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 200, -200);
        assertThat(send(HttpMethod.POST, "/tables/" + t.id() + "/settle-points", t.as(t.host()), "settle", null)
                .getStatus()).isEqualTo(201);
        UUID annStanding = jdbc.queryForObject("SELECT id FROM standings WHERE table_id = ? AND user_id = ?",
                UUID.class, t.id(), ann);
        UUID hostStanding = jdbc.queryForObject("SELECT id FROM standings WHERE table_id = ? AND user_id = ?",
                UUID.class, t.id(), t.host());
        assertThat(send(HttpMethod.PUT, "/tables/" + t.id() + "/host/" + bob, t.as(t.host()), "handover", null)
                .getStatus()).isEqualTo(204);

        String tick = "/standings/" + annStanding + "/settled";
        // The new host wasn't party to it; Ann can't tick her own.
        assertThat(send(HttpMethod.PUT, tick, t.as(bob), "bob", "{\"settled\":true}").getStatus()).isEqualTo(404);
        MockHttpServletResponse player = send(HttpMethod.PUT, tick, t.as(ann), "ann", "{\"settled\":true}");
        assertThat(player.getStatus()).isEqualTo(403);
        assertThat(message(player).asText()).isEqualTo("Only the host this standing is with can mark it as settled.");
        assertThat(send(HttpMethod.PUT, tick, t.as(t.host()), "tick", "{\"settled\":true}").getStatus())
                .isEqualTo(204);
        assertThat(send(HttpMethod.PUT, tick, t.as(t.host()), "tick", "{\"settled\":true}").getStatus())
                .isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT settled_by FROM standings WHERE id = ?", UUID.class, annStanding))
                .isEqualTo(t.host());
        assertThat(eventCount("table.standing.settled.v1", t.id(),
                Map.of("tableId", t.id().toString(), "userId", ann.toString(), "hostId", t.host().toString())))
                .isEqualTo(1);
        assertThat(send(HttpMethod.PUT, tick, t.as(t.host()), "untick", "{\"settled\":false}").getStatus())
                .isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT settled_at IS NULL FROM standings WHERE id = ?", Boolean.class,
                annStanding)).isTrue();
        // A host's own standing is against nobody.
        assertThat(send(HttpMethod.PUT, "/standings/" + hostStanding + "/settled", t.as(t.host()), "own",
                "{\"settled\":true}").getStatus()).isEqualTo(404);

        // Once they've left, nobody can tick it.
        assertThat(send(HttpMethod.DELETE, "/tables/" + t.id() + "/members/" + t.host(), t.as(t.host()), "leave",
                null).getStatus()).isEqualTo(204);
        assertThat(send(HttpMethod.PUT, tick, t.as(t.host()), "gone", "{\"settled\":true}").getStatus())
                .isEqualTo(404);
    }

    @Test
    void standingsShowOnlyToTheirPlayerAndTheHostTheyAreWith() throws Exception {
        Table t = table(2);
        UUID ann = t.member(0);
        UUID bob = t.member(1);
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 300, 300);
        assertThat(send(HttpMethod.POST, "/tables/" + t.id() + "/settle-points", t.as(t.host()), "settle", null)
                .getStatus()).isEqualTo(201);
        String path = "/tables/" + t.id() + "/standings";

        JsonNode hostView = read(path, t.as(t.host()));
        assertThat(hostView.path("items")).hasSize(3);
        for (JsonNode item : hostView.path("items")) {
            assertThat(OpenApiSchemas.load("Standing").validate(item)).isEmpty();
        }
        // Still to tick: Ann's and Bob's, not the host's own or an even one.
        // Only the host's own (their result against everyone else's).
        assertThat(read(path + "?mine=true", t.as(t.host())).path("items").findValuesAsText("userId"))
                .containsExactly(t.host().toString());
        JsonNode open = read(path + "?open=true", t.as(t.host()));
        assertThat(open.path("items").findValuesAsText("userId"))
                .containsExactlyInAnyOrder(ann.toString(), bob.toString());

        JsonNode bobView = read(path, t.as(bob));
        assertThat(bobView.path("items")).hasSize(1);
        assertThat(bobView.path("items").get(0).path("userId").asText()).isEqualTo(bob.toString());
        assertThat(bobView.path("items").get(0).path("netCents").asLong()).isEqualTo(-300);
        assertThat(read(path + "?open=true", t.as(bob)).path("items")).isEmpty();

        Table elsewhere = table(0);
        mvc.perform(get(path).cookie(elsewhere.as(elsewhere.host()))).andExpect(status().isNotFound());
        mvc.perform(get(path + "?cursor=nonsense").cookie(t.as(bob))).andExpect(status().isBadRequest());
    }

    @Test
    void removalRecordsTheStandingAgainstTheHostAndOthersBetsDontHoldAnyone() throws Exception {
        Table t = table(2);
        UUID ann = t.member(0);
        UUID bob = t.member(1);
        insertBet(t.id(), ann, bob, "SETTLED", false, true, 100, -100);
        // Bob's open bet with the host doesn't hold Ann.
        insertBet(t.id(), bob, t.host(), "ACTIVE", false, true, 100, 0);
        assertThat(send(HttpMethod.DELETE, "/tables/" + t.id() + "/members/" + ann, t.as(t.host()), "remove", null)
                .getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForMap("SELECT host_id, reason, net_cents FROM standings WHERE user_id = ?", ann))
                .containsEntry("host_id", t.host()).containsEntry("reason", "removed").containsEntry("net_cents", -100L);
        // The host sees it to tick; it isn't on any card.
        assertThat(read("/tables/" + t.id() + "/standings?open=true", t.as(t.host())).path("items")
                .findValuesAsText("userId")).containsExactly(ann.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ? AND kind = 'settlement'",
                Integer.class, t.id())).isZero();
    }
}
