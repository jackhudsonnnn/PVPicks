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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class MyBetsAndBalancesIntegrationTest extends IntegrationTestSupport {
    /** Every table here starts everyone at this many points (in cents). */
    private static final long START = 1_000_000;

    private final UUID host = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID outsider = UUID.randomUUID();
    private final UUID admin = UUID.randomUUID();
    private final UUID tableA = UUID.randomUUID();
    private final UUID tableB = UUID.randomUUID();
    private final UUID foreign = UUID.randomUUID();
    private final UUID archived = UUID.randomUUID();

    private void seed(String prefix) {
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE'),
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'ADMIN', 'ACTIVE')
                """, host, prefix + "host", member, prefix + "member",
                outsider, prefix + "out", admin, prefix + "admin");
        jdbc.update("""
                INSERT INTO tables (id, name, emoji, archived_at, starting_points_cents) VALUES
                (?, 'A', 'T', NULL, 1000000), (?, 'B', 'T', NULL, 1000000), (?, 'F', 'T', NULL, 1000000), (?, 'X', 'T', now(), 1000000)
                """, tableA, tableB, foreign, archived);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES
                (?, ?, 'HOST'), (?, ?, 'MEMBER'), (?, ?, 'HOST'), (?, ?, 'HOST'), (?, ?, 'HOST')
                """, tableA, host, tableA, member, tableB, member, foreign, outsider, archived, member);
    }


    private UUID bet(UUID table, String question, String status, int minutesAgo, boolean forFun) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents,
                                  locks_at, created_at)
                VALUES (?, ?, (SELECT user_id FROM table_members WHERE table_id = ? LIMIT 1), 'u2pick', '{}'::jsonb,
                        ?, '["Yes","No"]'::jsonb, ?, now() + interval '1 hour', now() - make_interval(mins => ?))
                """, id, table, table, question, forFun ? 0 : 100, minutesAgo);
        if (!status.equals("ACTIVE")) {
            jdbc.update("""
                    UPDATE bets SET status = ?, locked_at = now(),
                                    closed_at = CASE WHEN ? IN ('SETTLED', 'WASHED') THEN now() END
                    WHERE id = ?
                    """, status, status, id);
        }
        return id;
    }

    private JsonNode read(String path, Cookie session) throws Exception {
        return json.readTree(mvc.perform(get(path).cookie(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void myBetsListsCurrentTablesNewestFirstWithPagingCountsAndPrivacy() throws Exception {
        seed("mybets");
        UUID oldA = bet(tableA, "Old A?", "SETTLED", 30, false);
        UUID activeA = bet(tableA, "Active A?", "ACTIVE", 20, false);
        UUID pendingB = bet(tableB, "Pending B?", "PENDING", 10, false);
        bet(foreign, "Foreign?", "ACTIVE", 5, false);
        bet(archived, "Archived?", "ACTIVE", 1, false);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?)",
                activeA, host, activeA, member);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes'), (?, ?, 'No')",
                activeA, host, activeA, member);
        Cookie memberSession = loginAs("mybetsmember");

        mvc.perform(get("/me/bets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/me/bets").cookie(loginAs("mybetsadmin"))).andExpect(status().isForbidden());
        mvc.perform(get("/me/bets?status=OPEN").cookie(memberSession)).andExpect(status().isBadRequest());
        mvc.perform(get("/me/bets?limit=0").cookie(memberSession)).andExpect(status().isBadRequest());
        mvc.perform(get("/me/bets?limit=101").cookie(memberSession)).andExpect(status().isBadRequest());
        mvc.perform(get("/me/bets?cursor=not-a-cursor").cookie(memberSession)).andExpect(status().isBadRequest());
        mvc.perform(get("/me/bets?tableId=" + foreign).cookie(memberSession)).andExpect(status().isNotFound());

        JsonNode all = read("/me/bets", memberSession);
        assertThat(OpenApiSchemas.load("BetPage").validate(all)).isEmpty();
        List<String> ids = new ArrayList<>();
        all.path("items").forEach(bet -> ids.add(bet.path("id").asText()));
        assertThat(ids).containsExactly(pendingB.toString(), activeA.toString(), oldA.toString());
        assertThat(all.path("nextCursor").isNull()).isTrue();
        assertThat(all.has("counts")).isFalse();
        JsonNode active = all.path("items").get(1);
        assertThat(active.path("myPick").asText()).isEqualTo("No");
        assertThat(active.has("picks")).isFalse();

        JsonNode first = read("/me/bets?limit=2", memberSession);
        assertThat(first.path("items").size()).isEqualTo(2);
        String cursor = first.path("nextCursor").asText();
        assertThat(cursor).isNotBlank();
        JsonNode second = read("/me/bets?limit=2&cursor=" + cursor, memberSession);
        assertThat(second.path("items").size()).isEqualTo(1);
        assertThat(second.path("items").get(0).path("id").asText()).isEqualTo(oldA.toString());
        assertThat(second.path("nextCursor").isNull()).isTrue();

        JsonNode pending = read("/me/bets?status=PENDING", memberSession);
        assertThat(pending.path("items").size()).isEqualTo(1);
        assertThat(pending.path("items").get(0).path("id").asText()).isEqualTo(pendingB.toString());

        JsonNode onlyA = read("/me/bets?tableId=" + tableA, memberSession);
        assertThat(onlyA.path("items").size()).isEqualTo(2);
    }

    @Test
    void pointsAddTopUpsAndResultsSinceTheLastStandingAndSubtractLockedWagers() throws Exception {
        seed("balance");
        UUID resolved = bet(tableA, "Resolved?", "SETTLED", 40, false);
        UUID alreadySettled = bet(tableA, "Settled?", "SETTLED", 30, false);
        UUID locked = bet(tableA, "Locked?", "PENDING", 20, false);
        UUID lockedForFun = bet(tableA, "Fun?", "PENDING", 15, true);
        UUID active = bet(tableA, "Active?", "ACTIVE", 10, false);
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
            jdbc.update("""
                    INSERT INTO ledger_entries (id, table_id, bet_id, user_id, delta_cents) VALUES
                    (?, ?, ?, ?, 150), (?, ?, ?, ?, -150), (?, ?, ?, ?, 900), (?, ?, ?, ?, -900)
                    """, UUID.randomUUID(), tableA, resolved, host, UUID.randomUUID(), tableA, resolved, member,
                    UUID.randomUUID(), tableA, alreadySettled, host, UUID.randomUUID(), tableA, alreadySettled, member);
        });
        // The host settled the table after that one: it's in the standings, so it no longer counts. Then the member
        // was topped up.
        UUID session = UUID.randomUUID();
        jdbc.update("INSERT INTO table_sessions (id, table_id, host_id) VALUES (?, ?, ?)", session, tableA, host);
        jdbc.update("""
                INSERT INTO standings (id, table_id, user_id, host_id, session_id, reason, net_cents, top_ups_cents)
                VALUES (?, ?, ?, ?, ?, 'settle', 900, 0), (?, ?, ?, ?, ?, 'settle', -900, 0)
                """, UUID.randomUUID(), tableA, host, host, session, UUID.randomUUID(), tableA, member, host, session);
        jdbc.update("INSERT INTO top_ups (id, table_id, user_id, host_id, amount_cents) VALUES (?, ?, ?, ?, 300)",
                UUID.randomUUID(), tableA, member, host);
        jdbc.update("""
                INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?), (?, ?)
                """, locked, member, lockedForFun, member, active, host);
        jdbc.update("""
                INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes'), (?, ?, 'Yes'), (?, ?, 'Yes')
                """, locked, member, lockedForFun, member, active, host);
        Cookie hostSession = loginAs("balancehost");

        mvc.perform(get("/tables/" + tableA + "/balances")).andExpect(status().isUnauthorized());
        mvc.perform(get("/tables/" + tableA + "/balances").cookie(loginAs("balanceout")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/tables/" + tableA + "/balances").cookie(loginAs("balanceadmin")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/tables/" + archived + "/balances").cookie(loginAs("balancemember")))
                .andExpect(status().isNotFound());

        JsonNode balances = read("/tables/" + tableA + "/balances", hostSession);
        assertThat(balances.size()).isEqualTo(2);
        for (JsonNode balance : balances) {
            assertThat(OpenApiSchemas.load("TableBalance").validate(balance)).isEmpty();
            if (balance.path("userId").asText().equals(host.toString())) {
                // The Active pick is never counted.
                assertThat(balance.path("resultsCents").asLong()).isEqualTo(150);
                assertThat(balance.path("topUpsCents").asLong()).isZero();
                assertThat(balance.path("pointsCents").asLong()).isEqualTo(START + 150);
            } else {
                // Only the non-4fun locked wager comes off.
                assertThat(balance.path("resultsCents").asLong()).isEqualTo(-150);
                assertThat(balance.path("topUpsCents").asLong()).isEqualTo(300);
                assertThat(balance.path("pointsCents").asLong()).isEqualTo(START + 300 - 150 - 100);
            }
        }
    }

    /** A resolved bet (member +150), a locked pot (member Yes, host No) and a Jackblack game the member plays. */
    private UUID[] whatIfBets() {
        UUID resolved = bet(tableA, "Resolved?", "SETTLED", 40, false);
        UUID pot = bet(tableA, "Pot?", "PENDING", 30, false);
        UUID game = bet(tableA, "Jackblack", "PENDING", 20, false);
        jdbc.update("UPDATE bets SET mode = 'jackblack', locked_at = now() + interval '1 minute' WHERE id = ?", game);
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> jdbc.update("""
                INSERT INTO ledger_entries (id, table_id, bet_id, user_id, delta_cents) VALUES
                (?, ?, ?, ?, 150), (?, ?, ?, ?, -150)
                """, UUID.randomUUID(), tableA, resolved, member, UUID.randomUUID(), tableA, resolved, host));
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?), (?, ?)",
                pot, member, pot, host, game, member);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes'), (?, ?, 'No')",
                pot, member, pot, host);
        jdbc.update("INSERT INTO card_players (bet_id, user_id, risk_cents) VALUES (?, ?, 800)", game, member);
        return new UUID[] {pot, game};
    }

    @Test
    void memberBalanceListsEachTicketInPlayWithItsWinAndLoss() throws Exception {
        seed("whatif");
        UUID[] bets = whatIfBets();
        Cookie hostSession = loginAs("whatifhost");
        String path = "/tables/" + tableA + "/members/" + member + "/balance";

        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).cookie(loginAs("whatifout"))).andExpect(status().isNotFound());
        mvc.perform(get("/tables/" + tableA + "/members/" + outsider + "/balance").cookie(hostSession))
                .andExpect(status().isNotFound());

        JsonNode balance = read(path, hostSession);
        assertThat(OpenApiSchemas.load("MemberBalance").validate(balance)).isEmpty();
        assertThat(balance.path("resultsCents").asLong()).isEqualTo(150);
        // The start and results plus every ticket lost: the same number the table's points show.
        assertThat(balance.path("pointsCents").asLong()).isEqualTo(START + 150 - 100 - 800);
        JsonNode tickets = balance.path("tickets");
        assertThat(tickets).hasSize(2);
        assertThat(tickets.get(0).path("betId").asText()).isEqualTo(bets[0].toString());
        assertThat(tickets.get(0).path("choice").asText()).isEqualTo("Yes");
        assertThat(tickets.get(0).path("loseCents").asLong()).isEqualTo(-100);
        // The host's 100 on No, if Yes wins.
        assertThat(tickets.get(0).path("winCents").asLong()).isEqualTo(100);
        assertThat(tickets.get(1).path("betId").asText()).isEqualTo(bets[1].toString());
        assertThat(tickets.get(1).path("mode").asText()).isEqualTo("jackblack");
        assertThat(tickets.get(1).has("choice")).isFalse();
        assertThat(tickets.get(1).path("loseCents").asLong()).isEqualTo(-800);
        assertThat(tickets.get(1).path("winCents").asLong()).isEqualTo(800);

        JsonNode listed = read("/tables/" + tableA + "/balances", hostSession);
        for (JsonNode row : listed) {
            if (row.path("userId").asText().equals(member.toString())) {
                assertThat(row.path("pointsCents").asLong()).isEqualTo(balance.path("pointsCents").asLong());
            }
        }
    }

    @Test
    void theLiveListCarriesTheNewestResultsSinceTheLastSettle() throws Exception {
        seed("lvcap");
        Cookie session = loginAs("lvcaphost");
        int waiting = BetReadController.LIVE_RESOLVED + 5;
        java.util.List<String> newestFirst = new java.util.ArrayList<>();
        for (int i = 0; i < waiting; i++) {
            UUID id = bet(tableA, "Done " + i, "SETTLED", 100 + i, false);
            jdbc.update("UPDATE bets SET closed_at = now() - make_interval(mins => ?) WHERE id = ?", i, id);
            newestFirst.add(id.toString());
        }
        bet(tableA, "Settled for fun", "SETTLED", 1, true);
        bet(tableA, "Washed: moves no points", "WASHED", 1, false);
        // Resolved before the host last settled the table: in the standings, so off the live list.
        UUID beforeSettle = bet(tableA, "Before the settle", "SETTLED", 1, false);
        jdbc.update("UPDATE bets SET closed_at = now() - interval '2 days' WHERE id = ?", beforeSettle);
        jdbc.update("INSERT INTO table_sessions (id, table_id, host_id, created_at) VALUES (?, ?, ?, now() - interval '1 day')",
                UUID.randomUUID(), tableA, host);
        java.util.Set<String> open = java.util.Set.of(bet(tableA, "Open", "ACTIVE", 5, false).toString(),
                bet(tableA, "Waiting on a call", "PENDING", 6, false).toString());

        java.util.Set<String> live = new java.util.HashSet<>();
        read("/tables/" + tableA + "/bets", session).forEach(bet -> live.add(bet.path("id").asText()));
        java.util.Set<String> expected = new java.util.HashSet<>(open);
        expected.addAll(newestFirst.subList(0, BetReadController.LIVE_RESOLVED));
        assertThat(live).isEqualTo(expected);
    }

    @Test
    void myBetsSearchesQuestionsAndPlayersAPageAtATime() throws Exception {
        seed("mysearch");
        UUID lebron = bet(tableA, "Will LeBron score 30?", "SETTLED", 30, false);
        UUID rain = bet(tableB, "Rain at kickoff?", "SETTLED", 20, false);
        UUID literal = bet(tableA, "100% sure_thing?", "SETTLED", 10, false);
        UUID lebronToo = bet(tableB, "lebron or bust?", "SETTLED", 5, false);
        bet(foreign, "LeBron at someone else's table?", "SETTLED", 1, false);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", rain, host);
        Cookie session = loginAs("mysearchmember");

        // A question, ignoring case, newest first and a page at a time; never another player's table.
        JsonNode first = search(session, "LEBRON", "limit", "1");
        assertThat(ids(first)).containsExactly(lebronToo.toString());
        JsonNode next = search(session, "LEBRON", "limit", "1", "cursor", first.path("nextCursor").asText());
        assertThat(ids(next)).containsExactly(lebron.toString());
        assertThat(next.path("nextCursor").isNull()).isTrue();
        // Who's in, by username; % and _ are matched as themselves, not as wildcards.
        assertThat(ids(search(session, "mysearchhost"))).containsExactly(rain.toString());
        assertThat(ids(search(session, "0% sure_"))).containsExactly(literal.toString());
        assertThat(ids(search(session, "%"))).containsExactly(literal.toString());
        // Blank is no search; too long is refused.
        assertThat(ids(search(session, "  "))).hasSize(4);
        mvc.perform(get("/me/bets").param("q", "x".repeat(101)).cookie(session))
                .andExpect(status().isBadRequest());
    }

    /** Settled bets matching {@code q}, with any further query parameters as name, value pairs. */
    private JsonNode search(Cookie session, String q, String... more) throws Exception {
        var request = get("/me/bets").param("status", "SETTLED").param("q", q).cookie(session);
        for (int i = 0; i < more.length; i += 2) request.param(more[i], more[i + 1]);
        return json.readTree(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static List<String> ids(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("id").asText()));
        return ids;
    }
}
