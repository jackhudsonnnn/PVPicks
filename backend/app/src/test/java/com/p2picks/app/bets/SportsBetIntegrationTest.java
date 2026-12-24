package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class SportsBetIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private BetLockService locks;

    @Autowired
    private SportsResolutionService resolutions;

    @Autowired
    private SportsResolutionWorker resolutionWorker;

    @Autowired
    private LiveBetWindow liveWindow;

    private final UUID host = UUID.randomUUID();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID table = UUID.randomUUID();
    private final String providerId = Long.toString(ThreadLocalRandom.current().nextLong(1L << 40));
    private final String gameId = "NBA-" + providerId;

    private void seed(String prefix, Instant startsAt) {
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, host, prefix + "h", alice, prefix + "a", bob, prefix + "b");
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Sports', 'T', 1000000)", table);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER'), (?, ?, 'MEMBER')
                """, table, host, table, alice, table, bob);
        jdbc.update("""
                INSERT INTO games (id, league, provider_id, status, starts_at, home_abbreviation, home_name, home_city,
                                   away_abbreviation, away_name, away_city, observed_at)
                VALUES (?, 'NBA', ?, 'SCHEDULED', ?, 'BOS', 'Celtics', 'Boston', 'NYK', 'Knicks', 'New York', now())
                """, gameId, providerId, java.sql.Timestamp.from(startsAt));
    }

    private MockHttpServletRequestBuilder send(MockHttpServletRequestBuilder request, Cookie session, Csrf csrf,
            String body) {
        return request.cookie(session, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token()).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String proposal(String mode, String line) {
        return """
                {"modeId":"%s","gameId":"%s","config":{"line":%s},"includesOvertime":true,
                 "wagerCents":100,"durationSec":600}""".formatted(mode, gameId, line);
    }

    private void finishGame(int home, int away, Instant finalAt) {
        jdbc.update("""
                UPDATE games SET status = 'FINAL', provider_state = 'final', home_score = ?, away_score = ?,
                                 final_at = ? WHERE id = ?
                """, home, away, java.sql.Timestamp.from(finalAt), gameId);
        fetched(finalAt);
    }

    /** A feed fetch at {@code at} that saw the game as stored now: the scoreboard and its player stats. */
    private void fetched(Instant at) {
        jdbc.update("""
                INSERT INTO game_observations (game_id, kind, observed_at, status)
                SELECT id, 'game', ?, status FROM games WHERE id = ? ON CONFLICT DO NOTHING
                """, java.sql.Timestamp.from(at), gameId);
        jdbc.update("""
                INSERT INTO game_observations (game_id, kind, observed_at) VALUES (?, 'stats', ?) ON CONFLICT DO NOTHING
                """, gameId, java.sql.Timestamp.from(at));
    }

    private long delta(UUID bet, UUID user) {
        Long total = jdbc.queryForObject("SELECT COALESCE(sum(delta_cents), 0) FROM ledger_entries WHERE bet_id = ? "
                + "AND user_id = ?", Long.class, bet, user);
        return total == null ? 0 : total;
    }

    @Test
    void scoreBetsLockAtTheStartSettleFromTheFeedAndHostsCanOverride() throws Exception {
        Instant start = Instant.now().plusSeconds(120);
        seed("sp", start);
        Cookie hostSession = loginAs("sph");
        Cookie aliceSession = loginAs("spa");
        Cookie bobSession = loginAs("spb");
        Csrf csrf = csrf();

        mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf, proposal("totals", "224.25")))
                .andExpect(status().isConflict());
        JsonNode bet = json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf,
                proposal("totals", "224.5"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString());
        assertThat(OpenApiSchemas.load("Bet").validate(bet)).isEmpty();
        assertThat(bet.path("question").asText()).isEqualTo("NYK + BOS combined: over or under 224.5?");
        assertThat(bet.path("choices").toString()).isEqualTo("[\"Over\",\"Under\"]");
        assertThat(bet.path("gameId").asText()).isEqualTo(gameId);
        // Picks close the exit window before the start, so the bet locks by the start, before the window ends.
        assertThat(Instant.parse(bet.path("locksAt").asText())).as("closes the exit window before the start")
                .isCloseTo(start.minusSeconds(BetLockService.EXIT_SECONDS),
                        org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MILLIS));
        assertThat(Instant.parse(bet.path("leaveUntil").asText())).as("locks at the start")
                .isBeforeOrEqualTo(start.plusMillis(1));
        UUID betId = UUID.fromString(bet.path("id").asText());
        assertThat(json.readTree(mvc.perform(get("/bets/" + betId).cookie(hostSession)).andReturn().getResponse()
                .getContentAsString()).path("viewerCanOverride").asBoolean()).as("hosts may override").isTrue();
        assertThat(json.readTree(mvc.perform(get("/bets/" + betId).cookie(aliceSession)).andReturn().getResponse()
                .getContentAsString()).path("viewerCanOverride").asBoolean()).as("members may not").isFalse();

        mvc.perform(send(put("/bets/" + betId + "/pick"), aliceSession, csrf, "{\"choice\":\"Over\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(send(put("/bets/" + betId + "/pick"), bobSession, csrf, "{\"choice\":\"Under\"}"))
                .andExpect(status().isNoContent());
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", betId);
        assertThat(locks.lock(betId)).isEqualTo(BetLockService.Outcome.LOCKED);

        // Live, then Final but within the grace period: nothing happens. The feed's times count from the lock, which
        // the database's clock stamped: from the JVM's clock, a database a few ms ahead put the live fetch before the
        // window, so the Final fetch came first and the bet washed as "game ended around lock" (flaky in the suite).
        Instant live = lockedAt(betId).plus(liveWindow.delay(com.p2picks.app.sports.League.NBA)).plusSeconds(1);
        jdbc.update("UPDATE games SET status = 'LIVE', home_score = 60, away_score = 58 WHERE id = ?", gameId);
        fetched(live);
        assertThat(resolutions.resolve(betId, live)).isEqualTo(SportsResolutionService.Outcome.WAITING);
        Instant finalAt = live.plusSeconds(1);
        finishGame(120, 110, finalAt);
        assertThat(resolutions.resolve(betId, finalAt)).isEqualTo(SportsResolutionService.Outcome.WAITING);
        assertThat(resolutions.resolve(betId, finalAt.plus(SportsOutcome.GRACE).plusSeconds(1)))
                .isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(jdbc.queryForObject("SELECT status || ':' || winning_choice FROM bets WHERE id = ?", String.class,
                betId)).isEqualTo("SETTLED:Over");
        assertThat(delta(betId, alice)).isEqualTo(100);
        assertThat(delta(betId, bob)).isEqualTo(-100);

        // A member can't override; a host can, and the correction nets the ledger to the new result.
        mvc.perform(send(post("/bets/" + betId + "/override"), aliceSession, csrf, "{\"winningChoice\":null}"))
                .andExpect(status().isForbidden());
        mvc.perform(send(post("/bets/" + betId + "/override"), hostSession, csrf, "{\"winningChoice\":\"Nope\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(send(post("/bets/" + betId + "/override"), hostSession, csrf,
                "{\"winningChoice\":\"Under\"}")).andExpect(status().isNoContent());
        assertThat(delta(betId, alice)).isEqualTo(-100);
        assertThat(delta(betId, bob)).isEqualTo(100);
        JsonNode overridden = json.readTree(mvc.perform(get("/bets/" + betId).cookie(bobSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("Bet").validate(overridden)).isEmpty();
        assertThat(overridden.path("overriddenBy").asText()).isEqualTo(host.toString());
        assertThat(overridden.path("winningChoice").asText()).isEqualTo("Under");
        assertThat(jdbc.queryForObject("""
                SELECT text FROM chat_messages WHERE table_id = ? AND system_event = 'bet_override'
                """, String.class, table)).isEqualTo("A host set “NYK + BOS combined: over or under 224.5?” to Under");
        JsonNode window = chatWindow(table, bobSession, null, null);
        assertThat(window.toString()).contains("sph set “NYK + BOS combined");

        mvc.perform(send(post("/bets/" + betId + "/override"), hostSession, csrf, "{\"winningChoice\":null}"))
                .andExpect(status().isNoContent());
        assertThat(delta(betId, alice)).isZero();
        assertThat(jdbc.queryForObject("SELECT status || ':' || wash_reason FROM bets WHERE id = ?", String.class,
                betId)).isEqualTo("WASHED:Washed by the host");

        // A washed bet leaves nothing to settle; back to Under, the host settles the table, and the result is in the
        // standings, so it's final.
        mvc.perform(send(post("/tables/" + table + "/settle-points"), hostSession, csrf, "{}"))
                .andExpect(status().isConflict());
        mvc.perform(send(post("/bets/" + betId + "/override"), hostSession, csrf, "{\"winningChoice\":\"Under\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(send(post("/tables/" + table + "/settle-points"), hostSession, csrf, "{}"))
                .andExpect(status().isCreated());
        org.springframework.test.web.servlet.MvcResult finalResult = mvc.perform(send(post("/bets/" + betId + "/override"),
                hostSession, csrf, "{\"winningChoice\":\"Over\"}")).andExpect(status().isConflict()).andReturn();
        assertThat(finalResult.getResponse().getContentAsString()).contains("result_final");

        // The game is over: no new bets on it.
        mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf, proposal("spreads", "-3.5")))
                .andExpect(status().isConflict());
    }

    @Test
    void aResultThatCantMovePointsIsNotTheHostsToChange() throws Exception {
        Instant start = Instant.now().plusSeconds(120);
        seed("so", start);
        Cookie hostSession = loginAs("soh");
        Cookie aliceSession = loginAs("soa");
        Cookie bobSession = loginAs("sob");
        Csrf csrf = csrf();
        UUID betId = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession,
                csrf, proposal("totals", "224.5"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).path("id").asText());
        // Everyone on one side: it washes at lock, and no result could move points (owner decision, 2026-12-22).
        mvc.perform(send(put("/bets/" + betId + "/pick"), aliceSession, csrf, "{\"choice\":\"Over\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(send(put("/bets/" + betId + "/pick"), bobSession, csrf, "{\"choice\":\"Over\"}"))
                .andExpect(status().isNoContent());
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", betId);
        locks.lock(betId);
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, betId))
                .isEqualTo("WASHED");
        JsonNode read = json.readTree(mvc.perform(get("/bets/" + betId).cookie(hostSession)).andReturn()
                .getResponse().getContentAsString());
        assertThat(read.path("viewerCanOverride").asBoolean()).isFalse();
        String refused = mvc.perform(send(post("/bets/" + betId + "/override"), hostSession, csrf,
                "{\"winningChoice\":\"Over\"}")).andExpect(status().isConflict()).andReturn().getResponse()
                .getContentAsString();
        assertThat(refused).contains("result_cannot_change_points");
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, betId))
                .isEqualTo("WASHED");

        // While a bet takes picks they're hidden, so a host's result can't be refused on how the table picked: that
        // would leak the split. The early lock stands and washes it, as its own lock would.
        UUID open = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession,
                csrf, proposal("totals", "230.5"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).path("id").asText());
        mvc.perform(send(put("/bets/" + open + "/pick"), aliceSession, csrf, "{\"choice\":\"Under\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(send(put("/bets/" + open + "/pick"), bobSession, csrf, "{\"choice\":\"Under\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(send(post("/bets/" + open + "/override"), hostSession, csrf, "{\"winningChoice\":\"Over\"}"))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, open))
                .isEqualTo("WASHED");
    }

    @Test
    void spreadsStepByAHalfAndWashOnCancellationAndHostsCanOverrideBeforeLock() throws Exception {
        seed("sq", Instant.now().plusSeconds(3600));
        Cookie hostSession = loginAs("sqh");
        Cookie aliceSession = loginAs("sqa");
        Csrf csrf = csrf();
        // Lines go in steps of 0.5 (a whole number can push, which washes): anything between is refused with the
        // draft's reason.
        for (String between : List.of("-3.25", "4.1", "-3.75")) {
            JsonNode refused = json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf,
                    proposal("spreads", between))).andExpect(status().isConflict()).andReturn().getResponse()
                    .getContentAsString());
            assertThat(refused.path("code").asText()).isEqualTo("invalid_terms");
            assertThat(refused.path("message").asText()).isEqualTo("Pick a line that ends in .0 or .5.");
        }
        JsonNode bet = json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf,
                proposal("spreads", "-3.5"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString());
        assertThat(bet.path("choices").toString()).isEqualTo("[\"NYK\",\"BOS\"]");
        UUID spread = UUID.fromString(bet.path("id").asText());

        // A host can wash a bet still taking picks: it locks, then washes.
        mvc.perform(send(post("/bets/" + spread + "/override"), hostSession, csrf, "{\"winningChoice\":null}"))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, spread))
                .isEqualTo("WASHED");

        UUID canceled = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"),
                aliceSession, csrf, proposal("totals", "200.5"))).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString()).path("id").asText());
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?)", canceled, alice, canceled, bob);
        jdbc.update("""
                INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Over'), (?, ?, 'Under')
                """, canceled, alice, canceled, bob);
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", canceled);
        locks.lock(canceled);
        jdbc.update("UPDATE games SET status = 'POSTPONED', provider_state = 'canceled' WHERE id = ?", gameId);
        // The game's change resolves its Pending bets (what the change event runs), not other games' bets.
        resolutionWorker.resolveGame("NBA-" + providerId + "-elsewhere");
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, canceled))
                .isEqualTo("PENDING");
        resolutionWorker.resolveGame(gameId);
        assertThat(jdbc.queryForObject("SELECT status || ':' || wash_reason FROM bets WHERE id = ?", String.class,
                canceled)).isEqualTo("WASHED:Game canceled or postponed");
    }

    private JsonNode draft(Cookie session, String mode, String query) throws Exception {
        JsonNode draft = json.readTree(mvc.perform(get("/modes/" + mode + "/draft?" + query).cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(com.p2picks.app.OpenApiSchemas.load("SportsDraft").validate(draft)).isEmpty();
        return draft;
    }

    @Test
    void theDraftWordsTheTermsFindsProblemsAndSuggestsLines() throws Exception {
        seed("dr", Instant.now().minusSeconds(1800));
        jdbc.update("UPDATE games SET status = 'LIVE', home_score = 60, away_score = 58 WHERE id = ?", gameId);
        // Made-up teams: rosters list the players table by team, which other tests share; stats put them in the game.
        player("NBA-dr1", "Ann", "Archer", "ZDA");
        player("NBA-dr2", "Ben", "Baker", "ZDB");
        points("NBA-dr1", 20, Instant.now().minusSeconds(600));
        points("NBA-dr2", 10, Instant.now().minusSeconds(600));
        jdbc.update("""
                INSERT INTO player_season_averages (player_id, season, games, averages, refreshed_at)
                VALUES ('NBA-dr1', 2026, 12, '{"points": 26.4}'::jsonb, now())
                """);
        Cookie session = loginAs("dra");

        // No game yet: that's the only problem.
        JsonNode empty = draft(session, "totals", "");
        assertThat(empty.path("problems").get(0).path("field").asText()).isEqualTo("game");
        assertThat(empty.path("question").isNull()).isTrue();

        // A live total starts above the combined score (118). Without sportsbook lines there's no suggestion: the
        // proposer sets the line, and the slider waits at the league's typical total.
        JsonNode unset = draft(session, "totals", "gameId=" + gameId);
        assertThat(unset.path("line").path("min").decimalValue()).isEqualByComparingTo("118.5");
        assertThat(unset.at("/line/suggested").isNull()).isTrue();
        assertThat(unset.at("/line/start").decimalValue()).isEqualByComparingTo("224.5");
        assertThat(unset.at("/line/source").isNull()).isTrue();
        assertThat(unset.at("/problems/0/message").asText()).isEqualTo("Set a line.");
        assertThat(unset.path("question").isNull()).isTrue();
        JsonNode totals = draft(session, "totals", "gameId=" + gameId + "&line=224.5");
        assertThat(totals.path("question").asText()).isEqualTo("NYK + BOS combined: over or under 224.5?");
        assertThat(totals.path("problems").size()).isZero();
        assertThat(totals.at("/liveStats/rows/0/current").asInt()).isEqualTo(118);
        // A line whose newest source is over 2 minutes old in a live game is no line.
        gameLine("total", "230.25", Instant.now().minusSeconds(300));
        assertThat(draft(session, "totals", "gameId=" + gameId).at("/line/suggested").isNull()).isTrue();
        // A fresh one is the suggestion, on the 0.5 grid (halfway goes to the .5), and the preview's Suggested line.
        gameLine("total", "230.25", Instant.now().minusSeconds(30));
        JsonNode suggested = draft(session, "totals", "gameId=" + gameId);
        assertThat(suggested.at("/line/suggested").decimalValue()).isEqualByComparingTo("230.5");
        assertThat(suggested.at("/line/source").asText()).isEqualTo("lines");
        assertThat(suggested.at("/liveStats/suggestedLine/label").asText()).isEqualTo("Suggested line");
        assertThat(suggested.at("/liveStats/suggestedLine/proposed").decimalValue()).isEqualByComparingTo("230.5");
        assertThat(suggested.at("/liveStats/suggestedLine/current").decimalValue()).isEqualByComparingTo("230.5");
        assertThat(suggested.path("question").asText()).isEqualTo("NYK + BOS combined: over or under 230.5?");
        gameLine("spread", "-3", Instant.now().minusSeconds(30));
        assertThat(draft(session, "spreads", "gameId=" + gameId).at("/line/suggested").decimalValue())
                .isEqualByComparingTo("-3");
        // The bet records the Suggested line as proposed, whatever line it was proposed at.
        UUID total = propose(session, csrf(), "totals", "{\"line\":231}", 201);
        JsonNode stored = json.readTree(jdbc.queryForObject("SELECT config::text FROM bets WHERE id = ?", String.class,
                total));
        assertThat(stored.path("line").decimalValue()).isEqualByComparingTo("231");
        assertThat(stored.has("projectedLine")).isFalse();
        JsonNode baseline = json.readTree(jdbc.queryForObject("SELECT baseline::text FROM bets WHERE id = ?",
                String.class, total));
        assertThat(baseline.at("/proposed/suggestedLine").decimalValue()).isEqualByComparingTo("230.5");
        JsonNode passed = draft(session, "totals", "gameId=" + gameId + "&line=117.5");
        assertThat(passed.at("/problems/0/message").asText())
                .isEqualTo("The line must be above the current combined score.");
        assertThat(draft(session, "spreads", "gameId=" + gameId + "&line=-3").path("problems").size()).isZero();
        assertThat(draft(session, "spreads", "gameId=" + gameId + "&line=0").path("question").asText())
                .isEqualTo("Who wins, NYK or BOS?");
        assertThat(draft(session, "spreads", "gameId=" + gameId + "&line=-3.25").at("/problems/0/field").asText())
                .isEqualTo("line");
        assertThat(draft(session, "totals", "gameId=" + gameId).at("/line/step").decimalValue())
                .isEqualByComparingTo("0.5");
        // A whole line just above the combined score is fine; at it, Under could no longer win.
        assertThat(draft(session, "totals", "gameId=" + gameId + "&line=119").path("problems").size()).isZero();
        assertThat(draft(session, "totals", "gameId=" + gameId + "&line=118").at("/problems/0/message").asText())
                .isEqualTo("The line must be above the current combined score.");

        // Player Props: pick a player first; then the line starts above their number. Without a prop line there's no
        // suggestion (never the season average): the proposer sets it, and the note says so.
        JsonNode noPlayer = draft(session, "player_props", "gameId=" + gameId + "&stat=points");
        assertThat(noPlayer.at("/problems/0/message").asText()).isEqualTo("Pick a player.");
        assertThat(noPlayer.path("playerCount").asInt()).isEqualTo(1);
        assertThat(noPlayer.path("notes").size()).isZero();
        JsonNode prop = draft(session, "player_props", "gameId=" + gameId + "&stat=points&players=NBA-dr1");
        assertThat(OpenApiSchemas.load("SportsDraft").validate(prop)).isEmpty();
        assertThat(prop.at("/line/min").decimalValue()).isEqualByComparingTo("20.5");
        assertThat(prop.at("/line/suggested").isNull()).isTrue();
        assertThat(prop.at("/line/start").decimalValue()).isEqualByComparingTo("20.5");
        assertThat(prop.at("/line/source").isNull()).isTrue();
        assertThat(prop.at("/problems/0/message").asText()).isEqualTo("Set a line.");
        assertThat(prop.path("notes")).extracting(JsonNode::asText)
                .containsExactly("No line for Ann Archer right now. Set the line yourself.");
        JsonNode own = draft(session, "player_props", "gameId=" + gameId + "&stat=points&players=NBA-dr1&line=26.5");
        assertThat(own.path("question").asText()).isEqualTo("Ann Archer points scored: over or under 26.5?");
        assertThat(own.at("/liveStats/suggestedLine").isNull()).isTrue();
        // A fresh prop line is the suggestion; without one, the proposer sets it.
        jdbc.update("""
                INSERT INTO player_prop_lines (game_id, player_id, stat, line, sources, newest_source_at, observed_at)
                VALUES (?, 'NBA-dr1', 'points', 24.5, 3, now(), now())
                """, gameId);
        JsonNode market = draft(session, "player_props", "gameId=" + gameId + "&stat=points&players=NBA-dr1");
        assertThat(market.at("/line/suggested").decimalValue()).isEqualByComparingTo("24.5");
        assertThat(market.at("/line/source").asText()).isEqualTo("lines");
        assertThat(market.path("notes").size()).isZero();
        assertThat(market.at("/liveStats/suggestedLine/current").decimalValue()).isEqualByComparingTo("24.5");
        JsonNode none = draft(session, "player_props", "gameId=" + gameId + "&stat=points&players=NBA-dr2");
        assertThat(none.at("/line/suggested").isNull()).isTrue();
        assertThat(none.at("/line/start").decimalValue()).isEqualByComparingTo("10.5");
        assertThat(none.at("/problems/0/message").asText()).isEqualTo("Set a line.");
        assertThat(draft(session, "player_props", "gameId=" + gameId + "&stat=points&players=NBA-dr1&line=19.5")
                .at("/problems/0/message").asText()).isEqualTo("The line must be above the player's current number.");
        assertThat(draft(session, "player_props", "gameId=" + gameId + "&stat=nope&players=NBA-dr1")
                .at("/problems/0/field").asText()).isEqualTo("stat");

        // King Of The Hill: one stat for both shares one target. Ben has no line, so it's the floor (above Ann's 20),
        // with no source and a note; never the season average.
        JsonNode king = draft(session, "king_of_the_hill",
                "gameId=" + gameId + "&stats=points&players=NBA-dr1&players=NBA-dr2");
        assertThat(king.path("targets").size()).isEqualTo(2);
        assertThat(king.at("/targets/0/min").asInt()).isEqualTo(21);
        assertThat(king.at("/targets/1/min").asInt()).isEqualTo(11);
        assertThat(king.at("/targets/0/suggested").asInt()).isEqualTo(21);
        assertThat(king.at("/targets/1/suggested").asInt()).isEqualTo(21);
        assertThat(king.at("/targets/0/source").isNull()).isTrue();
        assertThat(king.path("notes")).extracting(JsonNode::asText)
                .containsExactly("No line for Ben Baker right now. Set their target yourself.");
        assertThat(king.path("question").asText()).isEqualTo("First to 21 points scored: Ann Archer or Ben Baker?");
        // With both lines: the next whole number above each, shared as the higher (Ann's 24.5 → 25 over Ben's 13).
        jdbc.update("""
                INSERT INTO player_prop_lines (game_id, player_id, stat, line, sources, newest_source_at, observed_at)
                VALUES (?, 'NBA-dr2', 'points', 12.5, 3, now(), now())
                """, gameId);
        JsonNode lined = draft(session, "king_of_the_hill",
                "gameId=" + gameId + "&stats=points&players=NBA-dr1&players=NBA-dr2");
        assertThat(lined.at("/targets/0/suggested").asInt()).isEqualTo(25);
        assertThat(lined.at("/targets/1/suggested").asInt()).isEqualTo(25);
        assertThat(lined.at("/targets/1/source").asText()).isEqualTo("lines");
        assertThat(lined.path("notes").size()).isZero();
        // Different stats: each player's own (Ben's rebounds have no line: their floor, 5, above his current number).
        JsonNode mixedStats = draft(session, "king_of_the_hill",
                "gameId=" + gameId + "&stats=points&stats=rebounds&players=NBA-dr1&players=NBA-dr2");
        assertThat(mixedStats.at("/targets/0/suggested").asInt()).isEqualTo(25);
        assertThat(mixedStats.at("/targets/0/source").asText()).isEqualTo("lines");
        assertThat(mixedStats.at("/targets/1/source").isNull()).isTrue();
        assertThat(mixedStats.path("notes")).extracting(JsonNode::asText)
                .containsExactly("No line for Ben Baker right now. Set their target yourself.");
        assertThat(draft(session, "king_of_the_hill",
                "gameId=" + gameId + "&stats=points&players=NBA-dr1&players=NBA-dr2&targets=20&targets=30")
                .at("/problems/0/message").asText()).isEqualTo("Each target must be above that player's current number.");

        // Next Score needs nothing more; a non-sports mode has no draft, and junk is a 400.
        assertThat(draft(session, "next_score", "gameId=" + gameId).path("choices").size()).isEqualTo(5);
        mvc.perform(get("/modes/u2pick/draft").cookie(session)).andExpect(status().isNotFound());
        mvc.perform(get("/modes/totals/draft?gameId=x&line=1e9").cookie(session)).andExpect(status().isBadRequest());
    }

    /** A median sportsbook line for the game, its newest source at {@code newest}. */
    private void gameLine(String market, String line, Instant newest) {
        jdbc.update("""
                INSERT INTO game_lines (game_id, market, line, sources, newest_source_at, observed_at)
                VALUES (?, ?, ?::numeric, 4, ?, now())
                """, gameId, market, line, java.sql.Timestamp.from(newest));
    }

    private void player(String id, String first, String last, String team) {
        jdbc.update("""
                INSERT INTO players (id, league, provider_id, first_name, last_name, position, team_abbreviation,
                                     active, updated_at)
                VALUES (?, 'NBA', ?, ?, ?, 'G', ?, true, now())
                """, id, id.substring(4), first, last, team);
    }

    /** A stat update as a stats fetch would store it: the current line, a history snapshot and the fetch. */
    private void points(String playerId, int points, Instant at) {
        String stats = "{\"points\": " + points + "}";
        jdbc.update("""
                INSERT INTO player_game_stats (game_id, player_id, team_abbreviation, played, stats, observed_at)
                VALUES (?, ?, NULL, true, ?::jsonb, ?)
                ON CONFLICT (game_id, player_id) DO UPDATE SET stats = EXCLUDED.stats, observed_at = EXCLUDED.observed_at
                """, gameId, playerId, stats, java.sql.Timestamp.from(at));
        jdbc.update("""
                INSERT INTO player_stat_snapshots (game_id, player_id, observed_at, played, stats)
                VALUES (?, ?, ?, true, ?::jsonb)
                """, gameId, playerId, java.sql.Timestamp.from(at), stats);
        jdbc.update("""
                INSERT INTO game_observations (game_id, kind, observed_at) VALUES (?, 'stats', ?) ON CONFLICT DO NOTHING
                """, gameId, java.sql.Timestamp.from(at));
    }

    private UUID propose(Cookie session, Csrf csrf, String mode, String config, int expectedStatus) throws Exception {
        String body = """
                {"modeId":"%s","gameId":"%s","config":%s,"includesOvertime":true,
                 "wagerCents":100,"durationSec":600}""".formatted(mode, gameId, config);
        String response = mvc.perform(send(post("/tables/" + table + "/bets"), session, csrf, body))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return expectedStatus == 201 ? UUID.fromString(json.readTree(response).path("id").asText()) : null;
    }

    private void picks(UUID bet, String aliceChoice, String bobChoice) {
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?)", bet, alice, bet, bob);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, ?), (?, ?, ?)",
                bet, alice, aliceChoice, bet, bob, bobChoice);
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", bet);
    }

    private String state(UUID bet) {
        return jdbc.queryForObject("SELECT status || ':' || coalesce(winning_choice, wash_reason, '') FROM bets WHERE id = ?",
                String.class, bet);
    }

    @Autowired
    private SportsBetLoader betLoader;

    @Autowired
    private com.p2picks.app.sports.SportsPlans sportsPlans;

    @Autowired
    private com.p2picks.app.sports.GameLookup gameLookup;

    @Autowired
    private BetResolutionWriter resolutionWriter;

    @Autowired
    private com.p2picks.app.sports.GameTimelines timelines;

    private java.time.Instant lockedAt(UUID bet) {
        return jdbc.queryForObject("SELECT locked_at FROM bets WHERE id = ?", java.sql.Timestamp.class, bet).toInstant();
    }

    @Test
    void aLineFirstSeenJustAfterLockWashesAndOneCrossedLaterCounts() throws Exception {
        seed("lw", Instant.now().minusSeconds(1800));
        jdbc.update("UPDATE games SET status = 'LIVE' WHERE id = ?", gameId);
        // On a team no test game plays, so other tests' rosters don't pick them up; their stats tie them to this game.
        player("NBA-lw1", "Cal", "Cole", "LAL");
        points("NBA-lw1", 20, Instant.now().minusSeconds(1200));
        Cookie aliceSession = loginAs("lwa");
        Csrf csrf = csrf();
        // The All-Star plan: scores every 15 s, stats every 3 s, multiplier 1, so bets count from 15 s after lock.
        SportsResolutionService service = new SportsResolutionService(jdbc, betLoader, gameLookup, resolutionWriter,
                timelines, new LiveBetWindow(Duration.ofSeconds(15), 1), sportsPlans);
        var inTransaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        java.util.function.BiFunction<UUID, Instant, SportsResolutionService.Outcome> windowed =
                (bet, now) -> inTransaction.execute(status -> service.resolve(bet, now));

        UUID early = propose(aliceSession, csrf, "player_props",
                "{\"line\":24.5,\"stat\":\"points\",\"players\":[\"NBA-lw1\"]}", 201);
        picks(early, "Over", "Under");
        locks.lock(early);
        assertThat(state(early)).isEqualTo("PENDING:");
        // A basket made a moment before lock, first seen by the feed 5 s after it.
        points("NBA-lw1", 25, lockedAt(early).plusSeconds(5));
        assertThat(windowed.apply(early, lockedAt(early).plusSeconds(10)))
                .as("nothing is decided inside the window").isEqualTo(SportsResolutionService.Outcome.WAITING);
        assertThat(windowed.apply(early, lockedAt(early).plusSeconds(16)))
                .as("no fetch has seen the game since the window ended").isEqualTo(
                        SportsResolutionService.Outcome.WAITING);
        fetched(lockedAt(early).plusSeconds(16));
        assertThat(windowed.apply(early, lockedAt(early).plusSeconds(17)))
                .isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(early)).isEqualTo("WASHED:" + LiveBetWindow.LINE_AROUND_LOCK);

        UUID later = propose(aliceSession, csrf, "player_props",
                "{\"line\":29.5,\"stat\":\"points\",\"players\":[\"NBA-lw1\"]}", 201);
        picks(later, "Over", "Under");
        locks.lock(later);
        fetched(lockedAt(later).plusSeconds(16));
        points("NBA-lw1", 30, lockedAt(later).plusSeconds(20));
        assertThat(windowed.apply(later, lockedAt(later).plusSeconds(25)))
                .as("crossed after the window: no wash; Player Props waits for the final").isEqualTo(
                        SportsResolutionService.Outcome.WAITING);
        // The game ends well after the window, so it settles rather than washing as "Game ended around lock".
        Instant finalAt = lockedAt(later).plusSeconds(60);
        finishGame(100, 90, finalAt);
        assertThat(windowed.apply(later, finalAt.plus(SportsOutcome.GRACE).plusSeconds(1)))
                .isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(later)).as("a normal win").isEqualTo("SETTLED:Over");
    }

    @Test
    void aFeedThatStallsAcrossLockCountsFromItsFirstFetchAfterTheWindow() throws Exception {
        seed("st", Instant.now().minusSeconds(1800));
        jdbc.update("UPDATE games SET status = 'LIVE' WHERE id = ?", gameId);
        player("NBA-st1", "Dee", "Dunn", "LAL");
        points("NBA-st1", 20, Instant.now().minusSeconds(1200));
        Cookie aliceSession = loginAs("sta");
        SportsResolutionService service = new SportsResolutionService(jdbc, betLoader, gameLookup, resolutionWriter,
                timelines, new LiveBetWindow(Duration.ofSeconds(15), 1), sportsPlans);
        var inTransaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        UUID bet = propose(aliceSession, csrf(), "player_props",
                "{\"line\":24.5,\"stat\":\"points\",\"players\":[\"NBA-st1\"]}", 201);
        picks(bet, "Over", "Under");
        locks.lock(bet);
        // The feed stalls (rate limited) from before lock until 40 s after it; its first fetch back shows a basket
        // made before lock. Counting from the window's end alone would call that a crossing after lock.
        fetched(lockedAt(bet).plusSeconds(40));
        points("NBA-st1", 25, lockedAt(bet).plusSeconds(40));
        SportsResolutionService.Outcome outcome =
                inTransaction.execute(status -> service.resolve(bet, lockedAt(bet).plusSeconds(41)));
        assertThat(outcome).isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(bet)).isEqualTo("WASHED:" + LiveBetWindow.LINE_AROUND_LOCK);
    }

    /** The game as a scoreboard fetch at {@code at} would store a change: current row, snapshot and the fetch. */
    private void propLine(String playerId, String line) {
        jdbc.update("""
                INSERT INTO player_prop_lines (game_id, player_id, stat, line, sources, newest_source_at, observed_at)
                VALUES (?, ?, 'points', ?::numeric, 3, now(), now())
                """, gameId, playerId, line);
    }

    private void showLive(int period, String clock, int home, int away, Instant at) {
        jdbc.update("""
                UPDATE games SET status = 'LIVE', period = ?, clock = ?, home_score = ?, away_score = ? WHERE id = ?
                """, period, clock, home, away, gameId);
        jdbc.update("""
                INSERT INTO game_snapshots (game_id, observed_at, status, period, clock, home_score, away_score,
                                            home_periods, away_periods)
                VALUES (?, ?, 'LIVE', ?, ?, ?, ?, '{}', '{}')
                """, gameId, java.sql.Timestamp.from(at), period, clock, home, away);
        fetched(at);
    }

    @Test
    void regulationEndingTiedSettlesBetsWithoutOvertime() throws Exception {
        seed("rt", Instant.now().minusSeconds(9000));
        showLive(4, "Q4 0:24", 98, 98, Instant.now().minusSeconds(60));
        Cookie aliceSession = loginAs("rta");
        Csrf csrf = csrf();
        SportsResolutionService service = new SportsResolutionService(jdbc, betLoader, gameLookup, resolutionWriter,
                timelines, new LiveBetWindow(Duration.ofSeconds(15), 1), sportsPlans);
        var inTransaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        String withoutOvertime = """
                {"modeId":"spreads","gameId":"%s","config":{"line":-3.5},"includesOvertime":false,
                 "wagerCents":100,"durationSec":600}""".formatted(gameId);
        UUID spread = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession,
                csrf, withoutOvertime)).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).path("id").asText());
        JsonNode choices = json.readTree(jdbc.queryForObject("SELECT choices::text FROM bets WHERE id = ?",
                String.class, spread));
        picks(spread, choices.get(0).asText(), choices.get(1).asText());
        locks.lock(spread);
        // Regulation ends tied just before lock and the feed first shows it after: the regulation margin is 0, a
        // sure thing for the side getting points.
        showLive(4, "Q4 0:00", 100, 100, lockedAt(spread).plusSeconds(16));
        SportsResolutionService.Outcome outcome =
                inTransaction.execute(status -> service.resolve(spread, lockedAt(spread).plusSeconds(17)));
        assertThat(outcome).isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(spread)).isEqualTo("WASHED:" + LiveBetWindow.GAME_ENDED_AROUND_LOCK);

        // In the break before overtime: no new bets without overtime; with it, overtime decides, so it's open.
        showLive(4, "Q4 0:00", 100, 100, Instant.now());
        mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf, withoutOvertime))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "Regulation is over in that game, so turn on Overtime counts to bet on it."));
        mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf,
                withoutOvertime.replace("\"includesOvertime\":false", "\"includesOvertime\":true")))
                .andExpect(status().isCreated());
        // Overtime ends with one side ahead: decided before Final, closed to every bet.
        showLive(5, "OT 0:00", 108, 104, Instant.now());
        mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf,
                withoutOvertime.replace("\"includesOvertime\":false", "\"includesOvertime\":true")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("That game's result is already decided, so it can't take new bets."));
    }

    /** A stats fetch at {@code at} crediting {@code playerId} (on {@code team}) with {@code twos} two-pointers. */
    private void twos(String playerId, String team, int twos, Instant at) {
        String stats = "{\"twos\": " + twos + ", \"points\": " + 2 * twos + "}";
        jdbc.update("""
                INSERT INTO player_game_stats (game_id, player_id, team_abbreviation, played, stats, observed_at)
                VALUES (?, ?, ?, true, ?::jsonb, ?)
                ON CONFLICT (game_id, player_id) DO UPDATE SET stats = EXCLUDED.stats, observed_at = EXCLUDED.observed_at
                """, gameId, playerId, team, stats, java.sql.Timestamp.from(at));
        jdbc.update("""
                INSERT INTO player_stat_snapshots (game_id, player_id, observed_at, played, stats)
                VALUES (?, ?, ?, true, ?::jsonb)
                """, gameId, playerId, java.sql.Timestamp.from(at), stats);
        fetched(at);
    }

    @Test
    void aBoxScoreBehindTheScoreboardIsNotWhereABetStartsCounting() throws Exception {
        seed("bx", Instant.now().minusSeconds(1800));
        player("NBA-bx1", "Eli", "Eaton", "LAL");
        showLive(2, "Q2 5:00", 8, 0, Instant.now().minusSeconds(600));
        twos("NBA-bx1", "BOS", 4, Instant.now().minusSeconds(600));
        Cookie aliceSession = loginAs("bxa");
        SportsResolutionService service = new SportsResolutionService(jdbc, betLoader, gameLookup, resolutionWriter,
                timelines, new LiveBetWindow(Duration.ofSeconds(15), 1), sportsPlans);
        var inTransaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        java.util.function.BiFunction<UUID, Instant, SportsResolutionService.Outcome> resolve =
                (bet, now) -> inTransaction.execute(status -> service.resolve(bet, now));
        UUID lagging = propose(aliceSession, csrf(), "player_props",
                "{\"line\":9.5,\"stat\":\"points\",\"players\":[\"NBA-bx1\"]}", 201);
        picks(lagging, "Over", "Under");
        locks.lock(lagging);
        // Eli scores just before lock. The first fetches after the window show it on the scoreboard (10-0) but not
        // yet in the box score (still 8): that box score can't be the picture at lock.
        showLive(2, "Q2 4:40", 10, 0, lockedAt(lagging).plusSeconds(16));
        assertThat(resolve.apply(lagging, lockedAt(lagging).plusSeconds(17)))
                .isEqualTo(SportsResolutionService.Outcome.WAITING);
        // The next stats fetch credits the basket and adds up to the score: it's the starting point, and the line
        // was already passed there.
        twos("NBA-bx1", "BOS", 5, lockedAt(lagging).plusSeconds(21));
        assertThat(resolve.apply(lagging, lockedAt(lagging).plusSeconds(22)))
                .isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(lagging)).isEqualTo("WASHED:" + LiveBetWindow.LINE_AROUND_LOCK);

        // Stats that never add up to the score within two minutes of the start wash: the picture at lock is unknown.
        UUID unmatched = propose(aliceSession, csrf(), "player_props",
                "{\"line\":14.5,\"stat\":\"points\",\"players\":[\"NBA-bx1\"]}", 201);
        picks(unmatched, "Over", "Under");
        locks.lock(unmatched);
        showLive(2, "Q2 3:10", 13, 0, lockedAt(unmatched).plusSeconds(16));
        fetched(lockedAt(unmatched).plusSeconds(30));
        assertThat(resolve.apply(unmatched, lockedAt(unmatched).plusSeconds(31)))
                .isEqualTo(SportsResolutionService.Outcome.WAITING);
        fetched(lockedAt(unmatched).plusSeconds(15 + 121));
        assertThat(resolve.apply(unmatched, lockedAt(unmatched).plusSeconds(15 + 122)))
                .isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(unmatched)).isEqualTo("WASHED:" + SportsResolutionService.STATS_OFF_AROUND_LOCK);
    }

    @Test
    void aGameTheFeedShowsOverByTheStartWashesWhateverTheSide() throws Exception {
        seed("ge", Instant.now().minusSeconds(1800));
        jdbc.update("UPDATE games SET status = 'LIVE', home_score = 98, away_score = 90 WHERE id = ?", gameId);
        Cookie aliceSession = loginAs("gea");
        Csrf csrf = csrf();
        SportsResolutionService service = new SportsResolutionService(jdbc, betLoader, gameLookup, resolutionWriter,
                timelines, new LiveBetWindow(Duration.ofSeconds(15), 1), sportsPlans);
        var inTransaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        UUID spread = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession,
                csrf, proposal("spreads", "-4.5"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).path("id").asText());
        JsonNode choices = json.readTree(jdbc.queryForObject("SELECT choices::text FROM bets WHERE id = ?",
                String.class, spread));
        picks(spread, choices.get(0).asText(), choices.get(1).asText());
        locks.lock(spread);
        // The buzzer went a moment before lock; the feed shows Final 5 s after it. Someone who saw it knows the margin.
        finishGame(100, 90, lockedAt(spread).plusSeconds(5));
        fetched(lockedAt(spread).plusSeconds(16));
        SportsResolutionService.Outcome outcome =
                inTransaction.execute(status -> service.resolve(spread, lockedAt(spread).plusSeconds(16)));
        assertThat(outcome).isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(spread)).isEqualTo("WASHED:" + LiveBetWindow.GAME_ENDED_AROUND_LOCK);
    }

    @Test
    void playerModesProposeFromTheGamesPlayersWashAtLockAndResolveFromStoredStats() throws Exception {
        seed("pm", Instant.now().minusSeconds(1800));
        jdbc.update("UPDATE games SET status = 'LIVE' WHERE id = ?", gameId);
        player("NBA-pm1", "Ann", "Archer", "BOS");
        player("NBA-pm2", "Ben", "Baker", "NYK");
        Instant start = Instant.now().minusSeconds(1200);
        points("NBA-pm1", 20, start);
        points("NBA-pm2", 10, start);
        Cookie aliceSession = loginAs("pma");
        Csrf csrf = csrf();

        // A season average (stored by the stats poller) comes back with the player, for the picker's ranking.
        jdbc.update("""
                INSERT INTO player_season_averages (player_id, season, games, averages, refreshed_at)
                VALUES ('NBA-pm1', 2026, 12, '{"points": 22.5}'::jsonb, now())
                """);
        // So does an injury report, to tag them; a player without one has none.
        jdbc.update("""
                INSERT INTO player_injuries (player_id, status, note, updated_at)
                VALUES ('NBA-pm2', 'QUESTIONABLE', 'Ankle', now())
                """);
        JsonNode roster = json.readTree(mvc.perform(get("/games/" + gameId + "/players").cookie(aliceSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(roster.path("players").size()).isEqualTo(2);
        JsonNode ann = roster.path("players").get(0).path("id").asText().equals("NBA-pm1")
                ? roster.path("players").get(0) : roster.path("players").get(1);
        assertThat(ann.path("averages").path("points").asDouble()).isEqualTo(22.5);
        assertThat(ann.has("injury")).isFalse();
        JsonNode ben = roster.path("players").get(0) == ann ? roster.path("players").get(1)
                : roster.path("players").get(0);
        assertThat(ben.path("injury").asText()).isEqualTo("questionable");
        assertThat(roster.path("stats").get(0).path("key").asText()).isEqualTo("points");

        // A host can turn a sports mode or a league off at the table (Bet types): proposals there are refused.
        String propConfig = "{\"line\":24.5,\"stat\":\"points\",\"players\":[\"NBA-pm1\"]}";
        jdbc.update("UPDATE tables SET sports_modes_off = '{player_props}' WHERE id = ?", table);
        propose(aliceSession, csrf, "player_props", propConfig, 403);
        jdbc.update("UPDATE tables SET sports_modes_off = '{}', leagues_off = '{NBA}' WHERE id = ?", table);
        propose(aliceSession, csrf, "player_props", propConfig, 403);
        jdbc.update("UPDATE tables SET leagues_off = '{NFL}' WHERE id = ?", table);
        // Player Props: the line must start above the player's number; crossing it before lock washes.
        propose(aliceSession, csrf, "player_props", "{\"line\":15.5,\"stat\":\"points\",\"players\":[\"NBA-pm1\"]}", 409);
        propLine("NBA-pm1", "23.5");
        UUID prop = propose(aliceSession, csrf, "player_props",
                "{\"line\":24.5,\"stat\":\"points\",\"players\":[\"NBA-pm1\"]}", 201);
        assertThat(jdbc.queryForObject("SELECT question FROM bets WHERE id = ?", String.class, prop))
                .isEqualTo("Ann Archer points scored: over or under 24.5?");
        picks(prop, "Over", "Under");
        points("NBA-pm1", 25, Instant.now().minusSeconds(60));
        propLine("NBA-pm1", "26.25");
        locks.lock(prop);
        assertThat(state(prop)).isEqualTo("WASHED:" + PlayerLockRules.LINE_REACHED);
        // Resending it on the same terms is a new proposal, checked the same way: he's past 24.5 now.
        propose(aliceSession, csrf, "player_props", "{\"line\":24.5,\"stat\":\"points\",\"players\":[\"NBA-pm1\"]}",
                409);
        // Live stats in ticket Details: the player's number when proposed, at lock and now, against the line.
        JsonNode live = json.readTree(mvc.perform(get("/bets/" + prop + "/live").cookie(aliceSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(com.p2picks.app.OpenApiSchemas.load("BetLiveStats").validate(live)).isEmpty();
        JsonNode row = live.path("rows").get(0);
        assertThat(row.path("label").asText()).isEqualTo("Ann Archer points scored");
        assertThat(row.path("detail").asText()).isEqualTo("BOS G");
        assertThat(row.path("proposed").asInt()).isEqualTo(20);
        assertThat(row.path("locked").asInt()).isEqualTo(25);
        assertThat(row.path("current").asInt()).isEqualTo(25);
        assertThat(row.path("target").decimalValue()).isEqualByComparingTo("24.5");
        assertThat(row.path("targetLabel").asText()).isEqualTo("Line");
        assertThat(live.path("home").path("abbreviation").asText()).isNotBlank();
        // Last, the Suggested line at the same points: the fresh median on the 0.5 grid when proposed and at lock;
        // the bet is called (washed), so its Result is the last line recorded then, and a later line doesn't move it.
        JsonNode line = live.path("suggestedLine");
        assertThat(line.path("label").asText()).isEqualTo("Suggested line");
        assertThat(line.path("signed").asBoolean()).isFalse();
        assertThat(line.path("proposed").decimalValue()).isEqualByComparingTo("23.5");
        assertThat(line.path("locked").decimalValue()).isEqualByComparingTo("26.5");
        assertThat(line.path("current").decimalValue()).isEqualByComparingTo("26.5");
        propLine("NBA-pm1", "28.5");
        JsonNode later = json.readTree(mvc.perform(get("/bets/" + prop + "/live").cookie(aliceSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(later.at("/suggestedLine/current").decimalValue()).isEqualByComparingTo("26.5");
        mvc.perform(get("/bets/" + prop + "/live")).andExpect(status().isUnauthorized());

        // King Of The Hill: each player has their own stat and target, above their number now; a line or one shared
        // stat instead is refused.
        String hillPlayers = ",\"stats\":[\"points\",\"points\"],\"players\":[\"NBA-pm1\",\"NBA-pm2\"]}";
        propose(aliceSession, csrf, "king_of_the_hill", "{\"line\":30" + hillPlayers, 400);
        propose(aliceSession, csrf, "king_of_the_hill",
                "{\"targets\":[35,30],\"stat\":\"points\",\"players\":[\"NBA-pm1\",\"NBA-pm2\"]}", 400);
        propose(aliceSession, csrf, "king_of_the_hill",
                "{\"targets\":[35,30],\"stats\":[\"points\",\"goals\"],\"players\":[\"NBA-pm1\",\"NBA-pm2\"]}", 409);
        UUID mixed = propose(aliceSession, csrf, "king_of_the_hill",
                "{\"targets\":[35,5],\"stats\":[\"points\",\"rebounds\"],\"players\":[\"NBA-pm1\",\"NBA-pm2\"]}", 201);
        assertThat(jdbc.queryForObject("SELECT choices::text FROM bets WHERE id = ?", String.class, mixed))
                .isEqualTo("[\"Ann Archer\", \"Ben Baker\", \"Neither\"]");
        assertThat(jdbc.queryForObject("SELECT config->>'stats' FROM bets WHERE id = ?", String.class, mixed))
                .isEqualTo("[\"points\", \"rebounds\"]");
        propose(aliceSession, csrf, "king_of_the_hill", "{\"targets\":[25,30]" + hillPlayers, 409);
        propose(aliceSession, csrf, "king_of_the_hill", "{\"targets\":[30]" + hillPlayers, 400);
        // It settles the moment someone reaches their target, mid-game.
        UUID hill = propose(aliceSession, csrf, "king_of_the_hill", "{\"targets\":[35,30]" + hillPlayers, 201);
        assertThat(jdbc.queryForObject("SELECT choices::text FROM bets WHERE id = ?", String.class, hill))
                .isEqualTo("[\"Ann Archer\", \"Ben Baker\", \"Neither\"]");
        assertThat(jdbc.queryForObject("SELECT config->>'targets' FROM bets WHERE id = ?", String.class, hill))
                .isEqualTo("[35, 30]");
        picks(hill, "Ann Archer", "Ben Baker");
        locks.lock(hill);
        assertThat(state(hill)).isEqualTo("PENDING:");
        assertThat(resolutions.resolve(hill, Instant.now())).isEqualTo(SportsResolutionService.Outcome.WAITING);
        fetched(lockedAt(hill));
        points("NBA-pm2", 31, Instant.now());
        assertThat(resolutions.resolve(hill, Instant.now())).isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(hill)).isEqualTo("SETTLED:Ben Baker");
        // Once it's called, its numbers stop: Details shows them as they were then, marked closed.
        JsonNode hillAtResult = json.readTree(mvc.perform(get("/bets/" + hill + "/live").cookie(aliceSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hillAtResult.path("closed").asBoolean()).isTrue();
        assertThat(hillAtResult.path("rows").get(1).path("current").asInt()).isEqualTo(31);
        assertThat(hillAtResult.path("rows").get(0).path("target").asInt()).as("Ann's own target").isEqualTo(35);
        assertThat(hillAtResult.path("rows").get(1).path("target").asInt()).isEqualTo(30);

        // Later: Ann reaches 40 and the game ends.
        points("NBA-pm1", 40, Instant.now());
        finishGame(110, 100, Instant.now().minus(SportsOutcome.GRACE).minusSeconds(1));
        // Ann's 40 and the final score came after King of the Hill was called: its numbers didn't move.
        JsonNode hillLater = json.readTree(mvc.perform(get("/bets/" + hill + "/live").cookie(aliceSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hillLater).isEqualTo(hillAtResult);
        assertThat(hillLater.path("rows").get(0).path("current").asInt()).isNotEqualTo(40);
    }

    @Test
    void nbaNextScoreBetsOnWhichTeamScoresTheNextBasketAndHow() throws Exception {
        seed("sc", Instant.now().plusSeconds(3600));
        Cookie aliceSession = loginAs("sca");
        UUID bet = propose(aliceSession, csrf(), "next_score", "{}", 201);
        assertThat(jdbc.queryForObject("SELECT question FROM bets WHERE id = ?", String.class, bet))
                .isEqualTo("NYK @ BOS: next basket?");
        assertThat(json.readTree(jdbc.queryForObject("SELECT choices::text FROM bets WHERE id = ?", String.class,
                bet))).extracting(JsonNode::asText)
                .containsExactly("NYK 3", "NYK 2", "BOS 3", "BOS 2", "No more scores");
    }

    /** A scoreboard fetch of the NFL game {@code game} at {@code at} that stored a change. */
    private void nflBoard(String game, int home, int away, Instant at) {
        jdbc.update("""
                INSERT INTO game_snapshots (game_id, observed_at, status, period, clock, home_score, away_score,
                                            home_periods, away_periods)
                VALUES (?, ?, 'LIVE', 1, 'Q1 10:00', ?, ?, '{}', '{}')
                """, game, java.sql.Timestamp.from(at), home, away);
        jdbc.update("""
                INSERT INTO game_observations (game_id, kind, observed_at, status) VALUES (?, 'game', ?, 'LIVE')
                ON CONFLICT DO NOTHING
                """, game, java.sql.Timestamp.from(at));
    }

    /** A plays fetch at {@code at} that saw these plays for the first time: order, type, team, home, away. */
    private void nflPlays(String game, Instant at, Object[]... plays) {
        for (Object[] play : plays) {
            jdbc.update("""
                    INSERT INTO plays (game_id, play_order, provider_id, period, type, scoring, home_score, away_score,
                                       team_abbreviation, first_seen_at, last_seen_at)
                    VALUES (?, ?, ?, 1, ?, false, ?, ?, ?, ?, ?)
                    """, game, play[0], "p" + play[0], play[1], play[3], play[4], play[2],
                    java.sql.Timestamp.from(at), java.sql.Timestamp.from(at));
        }
        jdbc.update("INSERT INTO game_observations (game_id, kind, observed_at) VALUES (?, 'plays', ?)",
                game, java.sql.Timestamp.from(at));
    }

    @Test
    void predictDriveCountsFromPlaysThatCaughtUpWithTheScoreAndCoversTheNextDrive() throws Exception {
        seed("pd", Instant.now().minusSeconds(1800));
        String nfl = "NFL-" + providerId;
        jdbc.update("""
                INSERT INTO games (id, league, provider_id, status, starts_at, home_abbreviation, home_name, home_city,
                                   away_abbreviation, away_name, away_city, observed_at)
                VALUES (?, 'NFL', ?, 'LIVE', ?, 'DET', 'Lions', 'Detroit', 'GB', 'Packers', 'Green Bay', now())
                """, nfl, providerId, java.sql.Timestamp.from(Instant.now().minusSeconds(1800)));
        Cookie aliceSession = loginAs("pda");
        Csrf csrf = csrf();
        String body = """
                {"modeId":"predict_drive","gameId":"%s","config":{},"includesOvertime":false,
                 "wagerCents":100,"durationSec":600}""".formatted(nfl);
        UUID bet = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession,
                csrf, body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .path("id").asText());
        assertThat(jdbc.queryForObject("SELECT question FROM bets WHERE id = ?", String.class, bet))
                .isEqualTo("GB @ DET: how does the next drive end?");
        // Predict Drive is NFL only.
        propose(aliceSession, csrf, "predict_drive", "{}", 409);
        java.util.function.Supplier<String> driveLine = () -> {
            try {
                JsonNode live = json.readTree(mvc.perform(get("/bets/" + bet + "/live").cookie(aliceSession))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
                assertThat(com.p2picks.app.OpenApiSchemas.load("BetLiveStats").validate(live)).isEmpty();
                assertThat(live.path("state").path("label").asText()).isEqualTo("Drive");
                return live.path("state").path("text").asText();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        };
        assertThat(driveLine.get()).as("before lock, nobody has the ball yet")
                .isEqualTo("Covers the first drive to start after picks lock.");
        picks(bet, "Punt", "Touchdown");
        locks.lock(bet);
        // The app's own window, so Live stats count from where this service does.
        Instant start = lockedAt(bet).plus(liveWindow.delay(com.p2picks.app.sports.League.NFL));
        SportsResolutionService service = new SportsResolutionService(jdbc, betLoader, gameLookup, resolutionWriter,
                timelines, liveWindow, sportsPlans);
        var inTransaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        java.util.function.Function<Instant, SportsResolutionService.Outcome> resolve =
                now -> inTransaction.execute(status -> service.resolve(bet, now));

        nflBoard(nfl, 0, 0, start.minusSeconds(600));
        nflPlays(nfl, start.minusSeconds(300), new Object[] {1, "Kickoff", "GB", 0, 0},
                new Object[] {2, "Rush", "GB", 0, 0});
        // GB scores just before the start: the scoreboard shows it, the first plays fetch after the start doesn't.
        nflBoard(nfl, 0, 7, start.plusSeconds(1));
        nflPlays(nfl, start.plusSeconds(1));
        assertThat(resolve.apply(start.plusSeconds(2))).isEqualTo(SportsResolutionService.Outcome.WAITING);
        // The next fetch has the touchdown, the try and the kickoff to DET: plays caught up, so the bet starts here,
        // and DET's drive, already seen, isn't the one it covers.
        nflPlays(nfl, start.plusSeconds(5), new Object[] {3, "Passing Touchdown", "GB", 0, 6},
                new Object[] {4, "Extra Point Good", "GB", 0, 7}, new Object[] {5, "Kickoff", "DET", 0, 7});
        assertThat(driveLine.get()).isEqualTo("Next drive after lock (DET has the ball)");
        nflPlays(nfl, start.plusSeconds(60), new Object[] {6, "Rush", "DET", 0, 7},
                new Object[] {7, "Passing Touchdown", "DET", 6, 7});
        assertThat(resolve.apply(start.plusSeconds(61))).isEqualTo(SportsResolutionService.Outcome.WAITING);
        assertThat(driveLine.get()).as("a kickoff comes next").isEqualTo("Next drive after lock");
        // GB's next drive is the covered one: it ends in a punt.
        nflBoard(nfl, 7, 7, start.plusSeconds(70));
        nflPlays(nfl, start.plusSeconds(70), new Object[] {8, "Extra Point Good", "DET", 7, 7},
                new Object[] {9, "Kickoff", "GB", 7, 7});
        assertThat(driveLine.get()).as("the drive the bet covers").isEqualTo("GB's drive, Q1, kickoff");
        nflPlays(nfl, start.plusSeconds(120), new Object[] {10, "Sack", "GB", 7, 7},
                new Object[] {11, "Punt", "DET", 7, 7});
        assertThat(resolve.apply(start.plusSeconds(121))).isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(state(bet)).isEqualTo("SETTLED:Punt");
        // Frozen with the result, whatever the plays do after.
        nflPlays(nfl, start.plusSeconds(180), new Object[] {12, "Rush", "DET", 7, 7});
        assertThat(driveLine.get()).isEqualTo("Ended: Punt");
        assertThat(delta(bet, alice)).isPositive();
    }

    @Test
    void liveTotalsMustStartAboveTheCombinedScoreAndWashIfPassedBeforeLock() throws Exception {
        seed("tl", Instant.now().minusSeconds(1800));
        jdbc.update("UPDATE games SET status = 'LIVE', home_score = 60, away_score = 58 WHERE id = ?", gameId);
        Cookie aliceSession = loginAs("tla");
        Cookie bobSession = loginAs("tlb");
        Csrf csrf = csrf();

        JsonNode rejected = json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession, csrf,
                proposal("totals", "117.5"))).andExpect(status().isConflict()).andReturn().getResponse()
                .getContentAsString());
        assertThat(rejected.path("code").asText()).isEqualTo("invalid_terms");
        UUID betId = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession,
                csrf, proposal("totals", "130.5"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).path("id").asText());
        mvc.perform(send(put("/bets/" + betId + "/pick"), aliceSession, csrf, "{\"choice\":\"Over\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(send(put("/bets/" + betId + "/pick"), bobSession, csrf, "{\"choice\":\"Under\"}"))
                .andExpect(status().isNoContent());

        // The score passes the line while picks are still open.
        jdbc.update("UPDATE games SET home_score = 70, away_score = 62 WHERE id = ?", gameId);
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", betId);
        assertThat(locks.lock(betId)).isEqualTo(BetLockService.Outcome.LOCKED);
        assertThat(jdbc.queryForObject("SELECT status || ':' || wash_reason FROM bets WHERE id = ?", String.class,
                betId)).isEqualTo("WASHED:Line reached before picks locked");
    }

    @Test
    void aBetWithNoFeedResultWashesFortyEightHoursAfterTheScheduledStart() throws Exception {
        // In microseconds, as PostgreSQL stores it: a rounded-up start would make "48 hours later" a moment early.
        Instant start = Instant.now().plusSeconds(120).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        seed("nr", start);
        Cookie aliceSession = loginAs("nra");
        Cookie bobSession = loginAs("nrb");
        Csrf csrf = csrf();
        UUID betId = UUID.fromString(json.readTree(mvc.perform(send(post("/tables/" + table + "/bets"), aliceSession,
                csrf, proposal("totals", "224.5"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString()).path("id").asText());
        mvc.perform(send(put("/bets/" + betId + "/pick"), aliceSession, csrf, "{\"choice\":\"Over\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(send(put("/bets/" + betId + "/pick"), bobSession, csrf, "{\"choice\":\"Under\"}"))
                .andExpect(status().isNoContent());
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", betId);
        assertThat(locks.lock(betId)).isEqualTo(BetLockService.Outcome.LOCKED);

        // The game goes live and the feed never reports anything again.
        jdbc.update("UPDATE games SET status = 'LIVE', home_score = 60, away_score = 58 WHERE id = ?", gameId);
        assertThat(resolutions.resolve(betId, start.plus(java.time.Duration.ofHours(47))))
                .isEqualTo(SportsResolutionService.Outcome.WAITING);
        assertThat(resolutions.resolve(betId, start.plus(java.time.Duration.ofHours(48))))
                .isEqualTo(SportsResolutionService.Outcome.RESOLVED);
        assertThat(jdbc.queryForObject("SELECT status || ':' || wash_reason FROM bets WHERE id = ?", String.class,
                betId)).isEqualTo("WASHED:No result from the feed");
        assertThat(delta(betId, alice)).isZero();
    }
}
