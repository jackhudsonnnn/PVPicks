package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The table page's reads: the live bet set, what the viewer may do, a member's bets and record, and the modes. */
class BetReadModelIntegrationTest extends IntegrationTestSupport {
    private final UUID host = UUID.randomUUID();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID table = UUID.randomUUID();

    private void seed(String prefix) {
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, host, prefix + "h", alice, prefix + "a", bob, prefix + "b");
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Reads', 'T', 1000000)", table);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER'), (?, ?, 'MEMBER')
                """, table, host, table, alice, table, bob);
    }

    /**
     * A U2Pick by the host that Alice picked "Yes" in and Bob picked "No" in, minutes ago, in the given state; a
     * resolved one closed a minute after that. {@code settledAfter}: the host settled the table just after it closed.
     */
    private UUID bet(String status, int minutesAgo, boolean forFun, boolean settledAfter) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents,
                                  locks_at, created_at, settler_rule)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'Q?', '["Yes","No"]'::jsonb, ?,
                        now() + interval '1 hour', now() - make_interval(mins => ?), 'hosts')
                """, id, table, host, forFun ? 0 : 100, minutesAgo);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?)", id, alice, id, bob);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes'), (?, ?, 'No')",
                id, alice, id, bob);
        if (!status.equals("ACTIVE")) {
            jdbc.update("""
                    UPDATE bets SET status = ?, locked_at = now(),
                                    closed_at = CASE WHEN ? IN ('SETTLED', 'WASHED')
                                        THEN now() - make_interval(mins => ? - 1) END,
                                    winning_choice = CASE WHEN ? = 'SETTLED' THEN 'Yes' END
                    WHERE id = ?
                    """, status, status, minutesAgo, status, id);
        }
        if (settledAfter) {
            UUID session = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO table_sessions (id, table_id, host_id, created_at)
                    VALUES (?, ?, ?, now() - make_interval(mins => ? - 1) + interval '30 seconds')
                    """, session, table, host, minutesAgo);
            jdbc.update("""
                    INSERT INTO standings (id, table_id, user_id, host_id, session_id, reason, net_cents,
                                           top_ups_cents, created_at)
                    SELECT gen_random_uuid(), ?, m.user_id, ?, ?, 'settle', 0, 0,
                           now() - make_interval(mins => ? - 1) + interval '30 seconds'
                    FROM table_members m WHERE m.table_id = ?
                    """, table, host, session, minutesAgo, table);
        }
        return id;
    }

    private JsonNode read(String path, Cookie session) throws Exception {
        return json.readTree(mvc.perform(get(path).cookie(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static List<String> ids(JsonNode bets) {
        List<String> ids = new ArrayList<>();
        bets.forEach(bet -> ids.add(bet.path("id").asText()));
        return ids;
    }

    @Test
    void tablePageReadsTheLiveSetWithWhatTheViewerMayDo() throws Exception {
        seed("rm");
        UUID active = bet("ACTIVE", 50, false, false);
        UUID pending = bet("PENDING", 40, false, false);
        UUID awaiting = bet("SETTLED", 30, false, false);
        UUID beforeSettle = bet("SETTLED", 60, false, true);
        bet("SETTLED", 10, true, false);
        bet("WASHED", 5, false, false);
        Cookie hostSession = loginAs("rmh");
        Cookie aliceSession = loginAs("rma");

        JsonNode live = read("/tables/" + table + "/bets", hostSession);
        assertThat(ids(live)).as("open, plus resolved bets since the table was last settled, oldest first")
                .containsExactly(active.toString(), pending.toString(), awaiting.toString());
        assertThat(live.get(2).path("resultFinal").asBoolean()).as("not in a standing yet").isFalse();
        assertThat(read("/bets/" + beforeSettle, hostSession).path("resultFinal").asBoolean())
                .as("its players have standings recorded since it closed").isTrue();
        var betSchema = OpenApiSchemas.load("Bet");
        live.forEach(bet -> assertThat(betSchema.validate(bet)).isEmpty());
        assertThat(live.get(1).path("viewerCanCall").asBoolean()).as("a host calls a hosts-settled U2Pick").isTrue();
        assertThat(live.get(0).path("viewerCanCall").asBoolean()).as("not while Active").isFalse();
        assertThat(live.get(1).path("viewerCanOverride").asBoolean()).as("U2Pick has no override").isFalse();
        assertThat(read("/tables/" + table + "/bets", aliceSession).get(1).path("viewerCanCall").asBoolean())
                .as("a member can't call a hosts-settled bet").isFalse();

        jdbc.update("UPDATE bets SET settler_rule = 'non_participants' WHERE id = ?", pending);
        assertThat(read("/bets/" + pending, aliceSession).path("viewerCanCall").asBoolean())
                .as("Alice picked, so she can't call a non-participants bet").isFalse();
        assertThat(read("/bets/" + pending, hostSession).path("viewerCanCall").asBoolean()).isTrue();
    }

    @Test
    void aLockedBetSaysWhatTheViewersSideWinningWouldDo() throws Exception {
        seed("iw");
        UUID pending = bet("PENDING", 30, false, false);
        UUID active = bet("ACTIVE", 20, false, false);
        Cookie aliceSession = loginAs("iwa");

        JsonNode mine = read("/bets/" + pending, aliceSession);
        assertThat(OpenApiSchemas.load("Bet").validate(mine)).isEmpty();
        assertThat(mine.path("viewerIfWin").path("upCents").asLong()).as("Bob's 1.00 if Yes wins").isEqualTo(100);
        assertThat(read("/bets/" + pending, loginAs("iwh")).has("viewerIfWin")).as("the host didn't pick").isFalse();
        assertThat(read("/bets/" + active, aliceSession).has("viewerIfWin")).as("not before lock").isFalse();

        jdbc.update("UPDATE picks SET choice = 'Yes' WHERE bet_id = ? AND user_id = ?", pending, bob);
        assertThat(read("/bets/" + pending, aliceSession).path("viewerIfWin").path("washes").asBoolean())
                .as("everyone on one side washes").isTrue();
    }

    @Test
    void membersBetsArePagedNewestFirstAndActivePicksStayPrivate() throws Exception {
        seed("mb");
        UUID active = bet("ACTIVE", 40, false, false);
        UUID pending = bet("PENDING", 30, false, false);
        UUID settled = bet("SETTLED", 20, false, false);
        UUID washed = bet("WASHED", 10, false, false);
        Cookie hostSession = loginAs("mbh");
        Cookie aliceSession = loginAs("mba");
        String path = "/tables/" + table + "/members/" + alice + "/bets";

        JsonNode first = read(path + "?limit=2", hostSession);
        assertThat(OpenApiSchemas.load("BetPage").validate(first)).isEmpty();
        assertThat(ids(first.path("items"))).containsExactly(washed.toString(), settled.toString());
        JsonNode second = read(path + "?limit=2&cursor=" + first.path("nextCursor").asText(), hostSession);
        assertThat(ids(second.path("items"))).as("Alice's Active pick is private from the host")
                .containsExactly(pending.toString());
        assertThat(second.path("nextCursor").isNull()).isTrue();
        assertThat(ids(read(path, aliceSession).path("items"))).as("but she sees her own")
                .contains(active.toString());
        mvc.perform(get(path).cookie(loginAs("mbb")).param("limit", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/tables/" + UUID.randomUUID() + "/members/" + alice + "/bets").cookie(hostSession))
                .andExpect(status().isNotFound());
    }

    @Test
    void recordsCountResolvedNon4funBetsWithAPick() throws Exception {
        seed("rc");
        UUID won = bet("SETTLED", 40, false, false);
        appendDelta(won, table, alice, bob, 100);
        UUID lost = bet("SETTLED", 30, false, false);
        appendDelta(lost, table, alice, bob, -50);
        bet("SETTLED", 20, true, false);
        bet("WASHED", 10, false, false);
        bet("PENDING", 5, false, false);
        JsonNode record = read("/tables/" + table + "/members/" + alice + "/record", loginAs("rcb"));
        assertThat(OpenApiSchemas.load("MemberRecord").validate(record)).isEmpty();
        assertThat(record.toString()).isEqualTo("{\"played\":2,\"won\":1,\"lost\":1,\"netCents\":50}");
        mvc.perform(get("/tables/" + table + "/members/" + alice + "/record")).andExpect(status().isUnauthorized());
    }

    @Test
    void modesSayWhichCanBeProposed() throws Exception {
        seed("md");
        Cookie session = loginAs("mdh");
        JsonNode options = read("/modes", session);
        assertThat(OpenApiSchemas.load("ProposalOptions").validate(options)).isEmpty();
        assertThat(options.path("wagerCents").toString()).isEqualTo("{\"min\":10,\"max\":1000,\"start\":100}");
        // Every mode's join or pick window starts at a minute (owner decision, 2026-12-14).
        assertThat(options.path("pickWindowSec").path("start").asInt()).isEqualTo(60);
        JsonNode modes = options.path("modes");
        List<String> available = new ArrayList<>();
        modes.forEach(mode -> {
            if (mode.path("available").asBoolean()) available.add(mode.path("id").asText());
        });
        assertThat(modes.size()).isEqualTo(9);
        // Every mode carries its level pill (owner decisions, 2026-12-22).
        Map<String, String> levels = new java.util.LinkedHashMap<>();
        modes.forEach(mode -> levels.put(mode.path("id").asText(), mode.path("level").asText()));
        assertThat(levels).containsExactly(Map.entry("u2pick", "beginner"), Map.entry("spreads", "medium"),
                Map.entry("totals", "beginner"), Map.entry("player_props", "medium"),
                Map.entry("king_of_the_hill", "advanced"), Map.entry("next_score", "beginner"),
                Map.entry("predict_drive", "medium"), Map.entry("jackblack", "medium"),
                Map.entry("holdem", "advanced"));
        assertThat(available).containsExactly("u2pick", "spreads", "totals", "player_props",
                "king_of_the_hill", "next_score", "predict_drive", "jackblack", "holdem");
        JsonNode holdem = modes.get(8).path("settings");
        assertThat(holdem.path("players").toString()).isEqualTo("{\"min\":2,\"max\":9}");
        assertThat(holdem.path("stackBigBlinds").asInt()).isEqualTo(10);
        assertThat(modes.get(0).has("settings")).isFalse();
        // Every mode says its leagues: U2Pick is Custom and can be about either league's games; the card games are
        // Card games; Predict Drive is NFL only.
        assertThat(modes.get(0).path("leagues").toString()).isEqualTo("[\"NBA\",\"NFL\",\"CUSTOM\"]");
        assertThat(modes.get(1).path("leagues").toString()).isEqualTo("[\"NBA\",\"NFL\"]");
        assertThat(modes.get(6).path("leagues").toString()).isEqualTo("[\"NFL\"]");
        assertThat(modes.get(7).path("leagues").toString()).isEqualTo("[\"CARD_GAMES\"]");
        assertThat(modes.get(8).path("leagues").toString()).isEqualTo("[\"CARD_GAMES\"]");
    }

    @Test
    void cardGameQuotesTheWorstCaseTheServerHolds() throws Exception {
        seed("mq");
        Cookie session = loginAs("mqh");
        // Doubling and splitting on: 4.00 a seat plus 4.00 dealing, against each other player. Off, a seat risks
        // the ante and dealing risks paying a natural (1.50).
        assertThat(read("/modes/jackblack/quote?wagerCents=100", session).toString())
                .isEqualTo("{\"fewestCents\":800,\"mostCents\":4800}");
        assertThat(read("/modes/jackblack/quote?wagerCents=100&doubling=false&splitting=false&maxPlayers=3",
                session).toString()).isEqualTo("{\"fewestCents\":250,\"mostCents\":500}");
        assertThat(read("/modes/holdem/quote?wagerCents=100&players=4", session).toString())
                .isEqualTo("{\"fewestCents\":4000,\"mostCents\":4000}");
        JsonNode refused = json.readTree(mvc.perform(get("/modes/holdem/quote?wagerCents=100&decisionSec=5")
                        .cookie(session))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        assertThat(refused.path("message").asText()).isEqualTo("The decision timer is 10 to 60 seconds.");
    }
}
