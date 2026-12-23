package com.p2picks.app.bets;

import com.p2picks.app.common.WriteOutcome;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import com.p2picks.app.points.PointsHostService;
import com.p2picks.app.bets.U2PickSettler;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

class BetLifecycleIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private BetLockService betLocks;

    @Autowired
    private BetPickService betPicks;

    @Autowired
    private PointsHostService pointsHost;

    @Autowired
    private U2PickProposalService u2PickProposals;

    @Autowired
    private U2PickResolutionService u2PickResolution;

    @Test
    void betReadsProtectActivePicksAndRevealLockedBetsForBothModeFamilies() throws Exception {
        UUID host = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID watcher = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID admin = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID emptyTable = UUID.randomUUID();
        UUID customBet = UUID.randomUUID();
        UUID sportsBet = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'betreadhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'betreadmember', 1, 'PLAYER', 'ACTIVE'),
                (?, 'betreadwatcher', 1, 'PLAYER', 'ACTIVE'),
                (?, 'betreadoutside', 1, 'PLAYER', 'ACTIVE'),
                (?, 'betreadadmin', 1, 'ADMIN', 'ACTIVE')
                """, host, member, watcher, outsider, admin);
        jdbc.update("""
                INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES
                (?, 'Bet reads', 'T', 1000000), (?, 'Empty bets', 'T', 1000000)
                """, table, emptyTable);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES
                (?, ?, 'HOST'), (?, ?, 'MEMBER'), (?, ?, 'MEMBER'), (?, ?, 'HOST')
                """, table, host, table, member, table, watcher, emptyTable, host);
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, game_id, config, question, choices,
                                  wager_cents, locks_at, winning_choice, called_by)
                VALUES (?, ?, ?, 'u2pick', NULL, '{}'::jsonb, 'Custom?', '["Yes","No"]'::jsonb,
                        100, now() + interval '1 minute', 'Yes', ?),
                       (?, ?, ?, 'totals', 'game-1', '{}'::jsonb, 'Sports?', '["Pass","Run"]'::jsonb,
                        100, now() + interval '1 minute', NULL, NULL)
                """, customBet, table, host, host, sportsBet, table, host);
        jdbc.update("""
                INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?), (?, ?), (?, ?)
                """, customBet, host, customBet, member, customBet, watcher, sportsBet, member);
        jdbc.update("""
                INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes'), (?, ?, 'No'), (?, ?, 'Pass')
                """, customBet, member, customBet, watcher, sportsBet, member);
        Cookie hostSession = loginAs("betreadhost");
        Cookie memberSession = loginAs("betreadmember");
        Cookie outsideSession = loginAs("betreadoutside");
        Cookie adminSession = loginAs("betreadadmin");

        mvc.perform(get("/tables/" + table + "/bets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/tables/" + table + "/bets").cookie(outsideSession)).andExpect(status().isNotFound());
        mvc.perform(get("/bets/" + customBet).cookie(outsideSession)).andExpect(status().isNotFound());
        mvc.perform(get("/bets/" + customBet).cookie(adminSession)).andExpect(status().isForbidden());
        MvcResult empty = mvc.perform(get("/tables/" + emptyTable + "/bets").cookie(hostSession))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(empty.getResponse().getContentAsString())).isEmpty();
        MvcResult list = mvc.perform(get("/tables/" + table + "/bets").cookie(memberSession))
                .andExpect(status().isOk()).andReturn();
        assertThat(list.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode bets = json.readTree(list.getResponse().getContentAsString());
        assertThat(bets.size()).isEqualTo(2);
        for (JsonNode bet : bets) {
            assertThat(OpenApiSchemas.load("Bet").validate(bet)).isEmpty();
            assertThat(bet.has("picks")).isFalse();
            assertThat(bet.has("calledBy")).isFalse();
            assertThat(bet.has("winningChoice")).isFalse();
            assertThat(bet.path("myParticipation").asText()).isEqualTo("picked");
            assertThat(bet.path("myPick").asText())
                    .isEqualTo(bet.path("id").asText().equals(customBet.toString()) ? "Yes" : "Pass");
        }
        JsonNode hostActive = json.readTree(mvc.perform(get("/bets/" + customBet).cookie(hostSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hostActive.path("myParticipation").asText()).isEqualTo("no_guess");
        assertThat(hostActive.path("myPick").isNull()).isTrue();
        assertThat(hostActive.path("pickCount").asInt()).isEqualTo(2);
        // Everyone sees who's in while it's open, No guess included, but not which side anyone picked.
        assertThat(hostActive.path("participantIds")).extracting(JsonNode::asText).contains(host.toString());
        assertThat(hostActive.path("participantIds").size()).isEqualTo(3);

        jdbc.update("""
                UPDATE bets SET status = 'PENDING', locked_at = now() WHERE id IN (?, ?)
                """, customBet, sportsBet);
        JsonNode locked = json.readTree(mvc.perform(get("/bets/" + customBet).cookie(hostSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Bet").validate(locked)).isEmpty();
        assertThat(locked.path("picks").size()).isEqualTo(2);
        assertThat(locked.has("winningChoice")).isFalse();
        assertThat(locked.has("remainderRule")).isFalse();
        JsonNode lockedSports = json.readTree(mvc.perform(get("/bets/" + sportsBet).cookie(hostSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Bet").validate(lockedSports)).isEmpty();
        assertThat(lockedSports.path("myParticipation").asText()).isEqualTo("not_joined");
        assertThat(lockedSports.has("viewerIfWin")).as("nothing riding, nothing to win").isFalse();
        assertThat(lockedSports.path("picks").get(0).path("choice").asText()).isEqualTo("Pass");

        jdbc.update("UPDATE bets SET status = 'WASHED', closed_at = now(), wash_reason = 'No winner' WHERE id = ?",
                sportsBet);
        JsonNode washed = json.readTree(mvc.perform(get("/bets/" + sportsBet).cookie(hostSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Bet").validate(washed)).isEmpty();
        assertThat(washed.path("washReason").asText()).isEqualTo("No winner");
        assertThat(washed.path("deltasCents").isEmpty()).isTrue();

        new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
            jdbc.update("UPDATE bets SET status = 'SETTLED', closed_at = now() WHERE id = ?", customBet);
            jdbc.update("""
                    INSERT INTO ledger_entries (id, table_id, bet_id, user_id, delta_cents) VALUES
                    (?, ?, ?, ?, 100), (?, ?, ?, ?, -100)
                    """, UUID.randomUUID(), table, customBet, member,
                    UUID.randomUUID(), table, customBet, watcher);
        });
        JsonNode resolved = json.readTree(mvc.perform(get("/bets/" + customBet).cookie(memberSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Bet").validate(resolved)).isEmpty();
        assertThat(resolved.path("winningChoice").asText()).isEqualTo("Yes");
        assertThat(resolved.path("deltasCents").path(member.toString()).asLong()).isEqualTo(100);
        assertThat(resolved.path("deltasCents").path(watcher.toString()).asLong()).isEqualTo(-100);
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, member);
        mvc.perform(get("/bets/" + customBet).cookie(memberSession)).andExpect(status().isNotFound());
        mvc.perform(get("/tables/" + table + "/bets").cookie(memberSession)).andExpect(status().isNotFound());
        jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", table);
        mvc.perform(get("/bets/" + customBet).cookie(hostSession)).andExpect(status().isNotFound());
        mvc.perform(get("/tables/" + table + "/bets").cookie(hostSession)).andExpect(status().isNotFound());
        jdbc.update("UPDATE users SET status = 'FROZEN' WHERE id = ?", host);
        mvc.perform(get("/tables/" + emptyTable + "/bets").cookie(hostSession)).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", host);
        jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE user_id = ?", host);
        mvc.perform(get("/tables/" + emptyTable + "/bets").cookie(hostSession)).andExpect(status().isUnauthorized());
    }

    @Test
    void internalU2PickLifecycleMovesFromProposalToLedger() throws Exception {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'flowhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'flowplayer', 1, 'PLAYER', 'ACTIVE')
                """, host, player);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'U2Pick flow', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        Cookie hostCookie = loginAs("flowhost");
        Cookie playerCookie = loginAs("flowplayer");
        Jwt hostJwt = decoder.decode(hostCookie.getValue());
        Jwt playerJwt = decoder.decode(playerCookie.getValue());
        var proposal = new U2PickProposalService.Proposal(new U2PickDefinition("Who?", List.of("Yes", "No")),
                json.createObjectNode(), 125, 30, U2PickSettler.Rule.HOSTS);
        UUID bet = u2PickProposals.create(hostJwt, table, proposal, "flow-propose").betId();
        assertThat(bet).isNotNull();
        assertThat(betPicks.change(hostJwt, bet, "Yes", "flow-host-pick")).isEqualTo(WriteOutcome.DONE);
        assertThat(betPicks.change(playerJwt, bet, "No", "flow-player-pick")).isEqualTo(WriteOutcome.DONE);
        assertThatThrownBy(() -> u2PickResolution.resolve(hostJwt, bet, "Yes", "flow-too-early"))
                .isInstanceOf(U2PickResolutionService.Closed.class);
        JsonNode active = json.readTree(mvc.perform(get("/bets/" + bet).cookie(hostCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(active.path("myPick").asText()).isEqualTo("Yes");
        assertThat(active.path("pickCount").asInt()).isEqualTo(2);
        assertThat(active.has("picks")).isFalse();
        jdbc.update("UPDATE bets SET locks_at = clock_timestamp() - interval '1 minute' WHERE id = ?", bet);
        assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
        JsonNode pending = json.readTree(mvc.perform(get("/bets/" + bet).cookie(hostCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(pending.path("status").asText()).isEqualTo("PENDING");
        assertThat(pending.path("picks").size()).isEqualTo(2);
        // Each player's share if their pick wins: the same number resolution pays.
        assertThat(pending.path("viewerIfWin").path("upCents").asLong()).isEqualTo(125);
        assertThat(json.readTree(mvc.perform(get("/bets/" + bet).cookie(playerCookie)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("viewerIfWin").path("upCents").asLong())
                .isEqualTo(125);
        assertThat(u2PickResolution.resolve(hostJwt, bet, "Yes", "flow-result"))
                .isEqualTo(WriteOutcome.DONE);
        JsonNode result = json.readTree(mvc.perform(get("/bets/" + bet).cookie(playerCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(result.path("status").asText()).isEqualTo("SETTLED");
        assertThat(result.path("resultFinal").asBoolean()).isFalse();
        assertThat(result.path("deltasCents").path(host.toString()).asLong()).isEqualTo(125);
        assertThat(result.path("deltasCents").path(player.toString()).asLong()).isEqualTo(-125);
        assertThat(result.has("viewerIfWin")).as("only while it's riding").isFalse();
        assertThat(pointsAt(playerCookie, table, player)).isEqualTo(1_000_000 - 125);
        var session = pointsHost.settleTable(hostJwt, table, "flow-points");
        assertThat(session.outcome()).isEqualTo(WriteOutcome.DONE);
        assertThat(jdbc.queryForObject("""
                SELECT net_cents FROM standings WHERE session_id = ? AND user_id = ? AND host_id = ?
                """, Long.class, session.sessionId(), player, host)).isEqualTo(-125);
        JsonNode settled = json.readTree(mvc.perform(get("/bets/" + bet).cookie(playerCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(settled.path("resultFinal").asBoolean()).as("its result is in a standing").isTrue();
        assertThat(pointsAt(playerCookie, table, player)).as("back at the start").isEqualTo(1_000_000);
    }

    @Test
    void betHttpAdaptersValidateAndRunTheU2PickLifecycle() throws Exception {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'betapihost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'betapiplayer', 1, 'PLAYER', 'ACTIVE'),
                (?, 'betapioutside', 1, 'PLAYER', 'ACTIVE')
                """, host, player, outsider);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Bet HTTP', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        Cookie hostCookie = loginAs("betapihost");
        Cookie playerCookie = loginAs("betapiplayer");
        Cookie outsideCookie = loginAs("betapioutside");
        Csrf csrf = csrf();
        String proposal = """
                {"modeId":"u2pick","config":{"question":"outdated","options":["old"],"tag":"kept"},
                 "question":"  Who wins?  ","choices":[" Yes ","No"],"wagerCents":125,
                 "durationSec":30,"settledBy":"hosts"}
                """;
        mvc.perform(post("/tables/" + table + "/bets").cookie(hostCookie)
                        .header("Origin", "http://127.0.0.1:8080").header("Idempotency-Key", "http-no-csrf")
                        .contentType(MediaType.APPLICATION_JSON).content(proposal)).andExpect(status().isForbidden());
        mvc.perform(post("/tables/" + table + "/bets").cookie(csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-anonymous").contentType(MediaType.APPLICATION_JSON).content(proposal))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/tables/" + table + "/bets").cookie(outsideCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-outside").contentType(MediaType.APPLICATION_JSON).content(proposal))
                .andExpect(status().isNotFound());
        for (String invalid : List.of(
                proposal.replace("\"u2pick\"", "\"totals\""),
                proposal.replace("\"durationSec\":30", "\"durationSec\":29"),
                proposal.replace("\"wagerCents\":125", "\"wagerCents\":125.0"),
                proposal.replace("\"choices\":[\" Yes \",\"No\"]", "\"choices\":[\"Yes\",\" yes \"]"),
                proposal.replace("\"tag\":\"kept\"", "\"tag\":true"),
                proposal.replace("\"settledBy\":\"hosts\"", "\"settledBy\":\"hosts\",\"unexpected\":1"))) {
            mvc.perform(post("/tables/" + table + "/bets").cookie(hostCookie, csrf.cookie())
                            .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                            .header("Idempotency-Key", "http-invalid").contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        MvcResult created = mvc.perform(post("/tables/" + table + "/bets").cookie(hostCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-proposal").contentType(MediaType.APPLICATION_JSON).content(proposal))
                .andExpect(status().isCreated()).andReturn();
        assertThat(created.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode betView = json.readTree(created.getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Bet").validate(betView)).isEmpty();
        assertThat(betView.path("question").asText()).isEqualTo("Who wins?");
        assertThat(betView.path("config").path("question").asText()).isEqualTo("Who wins?");
        assertThat(betView.path("config").path("options")).isEqualTo(betView.path("choices"));
        UUID bet = UUID.fromString(betView.path("id").asText());
        mvc.perform(post("/tables/" + table + "/bets").cookie(hostCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-proposal").contentType(MediaType.APPLICATION_JSON).content(proposal))
                .andExpect(status().isCreated())
                .andExpect(result -> assertThat(json.readTree(result.getResponse().getContentAsString()).path("id").asText())
                        .isEqualTo(bet.toString()));
        mvc.perform(post("/tables/" + table + "/bets").cookie(hostCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-proposal").contentType(MediaType.APPLICATION_JSON)
                        .content(proposal.replace("Who wins?", "Who loses?"))).andExpect(status().isConflict());
        mvc.perform(delete("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-clear-before")).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bet_participants WHERE bet_id = ? AND user_id = ?",
                Integer.class, bet, player)).isZero();
        mvc.perform(put("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-invalid-pick").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"Maybe\"}")).andExpect(status().isBadRequest());
        mvc.perform(put("/bets/" + bet + "/pick").cookie(hostCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-host-pick").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"Yes\"}")).andExpect(status().isNoContent());
        mvc.perform(put("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-player-pick").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"No\"}")).andExpect(status().isNoContent());
        mvc.perform(delete("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-clear-after")).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bet_participants WHERE bet_id = ? AND user_id = ?",
                Integer.class, bet, player)).isEqualTo(1);
        mvc.perform(put("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-player-repick").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"No\"}")).andExpect(status().isNoContent());
        JsonNode active = json.readTree(mvc.perform(get("/bets/" + bet).cookie(hostCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(active.has("picks")).isFalse();
        assertThat(active.path("pickCount").asInt()).isEqualTo(2);
        mvc.perform(post("/bets/" + bet + "/settle").cookie(hostCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-early-result").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winningChoice\":\"Yes\"}")).andExpect(status().isConflict());
        jdbc.update("UPDATE bets SET locks_at = clock_timestamp() - interval '1 minute' WHERE id = ?", bet);
        assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
        mvc.perform(put("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-late-pick").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"Yes\"}")).andExpect(status().isConflict());
        mvc.perform(put("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-player-pick").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"No\"}")).andExpect(status().isNoContent());
        mvc.perform(put("/bets/" + bet + "/pick").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-player-pick").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"Yes\"}")).andExpect(status().isConflict());
        mvc.perform(post("/bets/" + bet + "/settle").cookie(playerCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-not-settler").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winningChoice\":\"Yes\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/bets/" + bet + "/settle").cookie(hostCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-result").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winningChoice\":\"Typo\"}")).andExpect(status().isBadRequest());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/bets/" + bet + "/settle").cookie(hostCookie, csrf.cookie())
                            .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                            .header("Idempotency-Key", "http-result").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"winningChoice\":\"Yes\"}")).andExpect(status().isNoContent());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE bet_id = ?", Integer.class, bet)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT sum(delta_cents) FROM ledger_entries WHERE bet_id = ?", Long.class, bet)).isZero();
        MvcResult points = mvc.perform(post("/tables/" + table + "/settle-points").cookie(hostCookie, csrf.cookie())
                        .header("Origin", "http://127.0.0.1:8080").header("X-CSRF-TOKEN", csrf.token())
                        .header("Idempotency-Key", "http-points")).andExpect(status().isCreated()).andReturn();
        JsonNode session = json.readTree(points.getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("PointsSession").validate(session)).isEmpty();
        assertThat(session.path("standings").size()).isEqualTo(2);
        // The standings card is in chat for everyone at the table.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ? AND kind = 'settlement'",
                Integer.class, table)).isEqualTo(1);
        // The host's list of standings still to tick holds the player's; the player sees only their own.
        JsonNode open = json.readTree(mvc.perform(get("/tables/" + table + "/standings?open=true").cookie(hostCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(open.path("items")).hasSize(1);
        String standing = open.path("items").get(0).path("id").asText();
        assertThat(open.path("items").get(0).path("userId").asText()).isEqualTo(player.toString());
        JsonNode own = json.readTree(mvc.perform(get("/tables/" + table + "/standings").cookie(playerCookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(own.path("items")).hasSize(1);
        assertThat(own.path("items").get(0).path("settled").asBoolean()).isFalse();
        // Only the host it was recorded with ticks it.
        mvc.perform(keyedRequest(org.springframework.http.HttpMethod.PUT, "/standings/" + standing + "/settled",
                playerCookie, csrf, "http-tick-player", "{\"settled\":true}")).andExpect(status().isForbidden());
        mvc.perform(keyedRequest(org.springframework.http.HttpMethod.PUT, "/standings/" + standing + "/settled",
                hostCookie, csrf, "http-tick", "{\"settled\":true}")).andExpect(status().isNoContent());
        assertThat(json.readTree(mvc.perform(get("/tables/" + table + "/standings?open=true").cookie(hostCookie))
                .andReturn().getResponse().getContentAsString()).path("items")).isEmpty();
        assertThat(json.readTree(mvc.perform(get("/tables/" + table + "/standings").cookie(playerCookie))
                .andReturn().getResponse().getContentAsString()).path("items").get(0).path("settled").asBoolean())
                .isTrue();
    }

    /** A member's points at the table, as the balance read gives them. */
    private long pointsAt(Cookie viewer, UUID table, UUID member) throws Exception {
        return json.readTree(mvc.perform(get("/tables/" + table + "/members/" + member + "/balance").cookie(viewer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("pointsCents").asLong();
    }
}
