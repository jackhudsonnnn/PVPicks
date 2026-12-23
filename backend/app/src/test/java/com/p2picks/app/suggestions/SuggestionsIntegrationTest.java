package com.p2picks.app.suggestions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Suggested bets against the real database, slate, sports drafts and proposal writer: every served ticket proposes as
 * served, the table's settings and open bets shape the feed, sessions and filters page it, and a suggestion can be
 * sent once, by its viewer, at its table.
 */
class SuggestionsIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private SuggestionRetention retention;

    private final UUID host = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID outsider = UUID.randomUUID();
    private final UUID table = UUID.randomUUID();
    private final String gameId = "NBA-" + ThreadLocalRandom.current().nextLong(1L << 40);
    private String prefix;
    @Autowired
    private com.p2picks.app.bets.BetLockService locks;
    private Cookie hostSession;
    private Cookie memberSession;
    private Csrf csrf;

    @BeforeEach
    void seed() throws Exception {
        prefix = "sg" + Long.toString(ThreadLocalRandom.current().nextLong(1L << 30), 36);
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, host, prefix + "h", member, prefix + "m", outsider, prefix + "o");
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Feed', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, member);
        // Starts within ten minutes but before midnight in New York, so it's on today's slate whenever this runs.
        Instant midnight = java.time.LocalDate.now(java.time.ZoneId.of("America/New_York")).plusDays(1)
                .atStartOfDay(java.time.ZoneId.of("America/New_York")).toInstant();
        Instant start = Instant.now().plusSeconds(600).isBefore(midnight.minusSeconds(60))
                ? Instant.now().plusSeconds(600) : midnight.minusSeconds(60);
        jdbc.update("""
                INSERT INTO games (id, league, provider_id, status, starts_at, home_abbreviation, home_name, home_city,
                                   away_abbreviation, away_name, away_city, observed_at)
                VALUES (?, 'NBA', ?, 'SCHEDULED', ?, 'BOS', 'Celtics', 'Boston', 'NYK', 'Knicks', 'New York', now())
                """, gameId, gameId.substring(4), Timestamp.from(start));
        gameLine("spread", "-3.5");
        gameLine("total", "220.5");
        hostSession = loginAs(prefix + "h");
        memberSession = loginAs(prefix + "m");
        csrf = csrf();
    }

    private void gameLine(String market, String line) {
        jdbc.update("""
                INSERT INTO game_lines (game_id, market, line, sources, newest_source_at, observed_at)
                VALUES (?, ?, ?::numeric, 4, ?, now())
                """, gameId, market, line, Timestamp.from(Instant.now().minusSeconds(30)));
    }

    private JsonNode page(Cookie session, UUID feed, String filters) throws Exception {
        MvcResult result = mvc.perform(keyedRequest(HttpMethod.POST, "/tables/" + table + "/suggestions", session,
                csrf, UUID.randomUUID().toString(), "{\"session\":\"" + feed + "\"" + filters + "}"))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    /** The tickets of this game (other tests' games share today's slate) and the card games. */
    private List<JsonNode> mine(JsonNode page) {
        List<JsonNode> out = new ArrayList<>();
        page.path("items").forEach(item -> {
            if (item.path("gameId").isNull() || gameId.equals(item.path("gameId").asText())) out.add(item);
        });
        return out;
    }

    /** This game's and the card games' tickets in a whole new feed session, read page by page. */
    private List<JsonNode> mine(Cookie session) throws Exception {
        UUID feed = UUID.randomUUID();
        List<JsonNode> out = new ArrayList<>();
        for (int pages = 0; pages < 50; pages++) {
            JsonNode page = page(session, feed, "");
            out.addAll(mine(page));
            if (!page.path("more").asBoolean()) return out;
        }
        throw new AssertionError("The feed never ran out");
    }

    private JsonNode item(List<JsonNode> items, String mode) {
        return items.stream().filter(item -> mode.equals(item.path("modeId").asText())).findFirst().orElseThrow();
    }

    /** A proposal of the ticket as served, with its suggestion id. */
    private String proposal(JsonNode item) {
        ObjectNode body = json.createObjectNode();
        body.put("modeId", item.path("modeId").asText());
        boolean card = item.path("gameId").isNull();
        if (card) {
            body.set("rules", item.path("rules"));
        } else {
            body.put("gameId", item.path("gameId").asText());
            body.set("config", item.path("config"));
            body.put("includesOvertime", item.path("includesOvertime").asBoolean(true));
        }
        body.put("wagerCents", item.path("wagerCents").asLong());
        body.put("durationSec", item.path("windowSec").asInt());
        body.put("suggestionId", item.path("suggestionId").asText());
        return body.toString();
    }

    private MvcResult send(Cookie session, String body) throws Exception {
        return mvc.perform(keyedRequest(HttpMethod.POST, "/tables/" + table + "/bets", session, csrf,
                UUID.randomUUID().toString(), body)).andReturn();
    }

    @Test
    void servesCheckedTicketsThatProposeAsServedOnce() throws Exception {
        JsonNode page = page(memberSession, UUID.randomUUID(), "");
        assertThat(page.path("canSend").asBoolean()).isTrue();
        List<JsonNode> items = mine(memberSession);
        assertThat(items).extracting(item -> item.path("modeId").asText())
                .contains("spreads", "totals", "next_score", "jackblack", "holdem");
        JsonNode spread = item(items, "spreads");
        assertThat(spread.path("config").path("line").decimalValue()).isEqualByComparingTo("-3.5");
        assertThat(item(items, "totals").path("config").path("line").decimalValue()).isEqualByComparingTo("220.5");
        assertThat(spread.path("question").asText()).isNotBlank();
        // A table with no bets yet starts at the default wager and window.
        assertThat(spread.path("wagerCents").asLong()).isEqualTo(100);
        assertThat(spread.path("windowSec").asInt()).isEqualTo(60);
        // The feed opens on one ticket; positions run on through the session.
        assertThat(page.path("items").get(0).path("position").asInt()).isEqualTo(1);

        for (String mode : List.of("spreads", "totals", "next_score", "jackblack", "holdem")) {
            JsonNode ticket = item(items, mode);
            MvcResult sent = send(memberSession, proposal(ticket));
            assertThat(sent.getResponse().getStatus()).as(mode + ": " + sent.getResponse().getContentAsString())
                    .isEqualTo(201);
            UUID bet = UUID.fromString(json.readTree(sent.getResponse().getContentAsString()).path("id").asText());
            assertThat(jdbc.queryForObject("SELECT suggestion_id FROM bets WHERE id = ?", UUID.class, bet))
                    .isEqualTo(UUID.fromString(ticket.path("suggestionId").asText()));
        }
        // Sent once: a second send of the same suggestion is refused, even with new terms around it.
        MvcResult again = send(memberSession, proposal(spread));
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        assertThat(json.readTree(again.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("suggestion_sent");
        // The kinds now open aren't suggested again in a new session.
        List<JsonNode> fresh = mine(memberSession);
        assertThat(fresh).extracting(item -> item.path("modeId").asText())
                .doesNotContain("spreads", "totals", "next_score", "jackblack", "holdem");
        // Nor offered as a filter choice: with both card games open, there's no Card games to pick.
        assertThat(page(memberSession, UUID.randomUUID(), "").path("filters").path("leagues"))
                .extracting(choice -> choice.path("id").asText()).doesNotContain("CARD_GAMES");
    }

    @Test
    void aSuggestionIsOnlyItsViewersAtItsTableForItsMode() throws Exception {
        List<JsonNode> items = mine(memberSession);
        JsonNode spread = item(items, "spreads");
        // Someone else's suggestion: not there for them.
        MvcResult other = send(hostSession, proposal(spread));
        assertThat(other.getResponse().getStatus()).isEqualTo(404);
        // Another mode's bet under this suggestion's id.
        ObjectNode totals = (ObjectNode) json.readTree(proposal(item(items, "totals")));
        totals.put("suggestionId", spread.path("suggestionId").asText());
        MvcResult mismatch = send(memberSession, totals.toString());
        assertThat(mismatch.getResponse().getStatus()).isEqualTo(409);
        assertThat(json.readTree(mismatch.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("suggestion_mismatch");
        // Not an id, or on a U2Pick.
        ObjectNode bad = (ObjectNode) json.readTree(proposal(spread));
        bad.put("suggestionId", "nope");
        assertThat(send(memberSession, bad.toString()).getResponse().getStatus()).isEqualTo(400);
        String u2pick = "{\"modeId\":\"u2pick\",\"config\":{},\"question\":\"Who wins?\",\"choices\":[\"A\",\"B\"],"
                + "\"wagerCents\":100,\"durationSec\":60,\"suggestionId\":\"" + spread.path("suggestionId").asText()
                + "\"}";
        assertThat(send(memberSession, u2pick).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void anEditedSendStaysLinkedAndIsMarkedEdited() throws Exception {
        List<JsonNode> items = mine(memberSession);
        // Its own mode and game with another line (the Edit button's setup): sent, linked, marked edited.
        JsonNode spread = item(items, "spreads");
        ObjectNode moved = (ObjectNode) json.readTree(proposal(spread));
        ((ObjectNode) moved.path("config")).put("line", -1.5);
        assertThat(send(memberSession, moved.toString()).getResponse().getStatus()).isEqualTo(201);
        assertThat(linkedAndEdited(spread)).isTrue();
        // Other card rules too.
        JsonNode jackblack = item(items, "jackblack");
        ObjectNode rules = (ObjectNode) json.readTree(proposal(jackblack));
        ((ObjectNode) rules.path("rules")).put("doubling", !rules.path("rules").path("doubling").asBoolean());
        assertThat(send(memberSession, rules.toString()).getResponse().getStatus()).isEqualTo(201);
        assertThat(linkedAndEdited(jackblack)).isTrue();
        // The wager and window are the ticket's chips: not an edit.
        JsonNode totals = item(items, "totals");
        ObjectNode chips = (ObjectNode) json.readTree(proposal(totals));
        chips.put("wagerCents", 0);
        chips.put("durationSec", 300);
        assertThat(send(memberSession, chips.toString()).getResponse().getStatus()).isEqualTo(201);
        assertThat(linkedAndEdited(totals)).isFalse();
        // Still sent once only, edited or not.
        MvcResult again = send(memberSession, moved.toString());
        assertThat(json.readTree(again.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("suggestion_sent");
    }

    /** Whether the suggestion's bet was sent from it (null when none was) and edited first. */
    private Boolean linkedAndEdited(JsonNode item) {
        return jdbc.queryForObject("""
                SELECT s.edited FROM suggestions s JOIN bets b ON b.suggestion_id = s.id WHERE s.id = ?
                """, Boolean.class, UUID.fromString(item.path("suggestionId").asText()));
    }

    @Test
    void aSessionServesEachTicketOnceAndANewSessionStartsOver() throws Exception {
        UUID feed = UUID.randomUUID();
        JsonNode first = page(memberSession, feed, "");
        List<String> ids = new ArrayList<>();
        first.path("items").forEach(item -> ids.add(item.path("suggestionId").asText()));
        JsonNode second = page(memberSession, feed, "");
        List<String> keysAgain = new ArrayList<>();
        second.path("items").forEach(item -> keysAgain.add(item.path("modeId").asText() + item.path("gameId")));
        List<String> firstKeys = new ArrayList<>();
        first.path("items").forEach(item -> firstKeys.add(item.path("modeId").asText() + item.path("gameId")));
        assertThat(keysAgain).doesNotContainAnyElementsOf(firstKeys);
        if (!first.path("more").asBoolean()) {
            assertThat(second.path("items")).isEmpty();
            assertThat(second.path("note").asText()).isEqualTo(SuggestionService.END);
        }
        // A new session serves this game's tickets again.
        assertThat(mine(memberSession)).isNotEmpty();
    }

    @Test
    void filtersNarrowThePageAndListChoicesWithinEachOther() throws Exception {
        JsonNode cards = page(memberSession, UUID.randomUUID(), ",\"league\":\"CARD_GAMES\"");
        assertThat(cards.path("items")).extracting(item -> item.path("modeId").asText())
                .containsExactlyInAnyOrder("jackblack", "holdem");
        assertThat(cards.path("filters").path("leagues")).extracting(choice -> choice.path("id").asText())
                .contains("NBA", "CARD_GAMES");
        assertThat(cards.path("filters").path("games")).isEmpty();
        assertThat(cards.path("filters").path("modes")).extracting(choice -> choice.path("label").asText())
                .containsExactlyInAnyOrder("Jackblack", "Hold'em");

        JsonNode game = page(memberSession, UUID.randomUUID(), ",\"gameId\":\"" + gameId + "\",\"mode\":\"totals\"");
        assertThat(game.path("items")).hasSize(1);
        assertThat(game.path("items").get(0).path("modeId").asText()).isEqualTo("totals");
        assertThat(game.path("filters").path("games")).extracting(choice -> choice.path("label").asText())
                .contains("NYK @ BOS");

        JsonNode none = page(memberSession, UUID.randomUUID(), ",\"gameId\":\"NBA-0\"");
        assertThat(none.path("items")).isEmpty();
        assertThat(none.path("more").asBoolean()).isFalse();
        assertThat(none.path("note").asText()).isEqualTo(SuggestionService.NOTHING_FILTERED);
    }

    @Test
    void theTablesBetTypesShapeEveryonesFeedAndHostsOnlyBetsStopsMembers() throws Exception {
        jdbc.update("UPDATE tables SET sports_modes_off = ARRAY['spreads'], holdem_enabled = false WHERE id = ?",
                table);
        for (Cookie session : List.of(memberSession, hostSession)) {
            assertThat(mine(session)).extracting(item -> item.path("modeId").asText())
                    .contains("totals", "jackblack").doesNotContain("spreads", "holdem");
        }
        jdbc.update("UPDATE tables SET hosts_only_bets = true WHERE id = ?", table);
        JsonNode blocked = page(memberSession, UUID.randomUUID(), "");
        assertThat(blocked.path("canSend").asBoolean()).isFalse();
        assertThat(blocked.path("items")).isEmpty();
        assertThat(blocked.path("note").asText()).isEqualTo("Only the host can start bets at this table.");
        assertThat(page(hostSession, UUID.randomUUID(), "").path("canSend").asBoolean()).isTrue();
        // Not a member: no such table.
        mvc.perform(keyedRequest(HttpMethod.POST, "/tables/" + table + "/suggestions", loginAs(prefix + "o"), csrf,
                UUID.randomUUID().toString(), "{\"session\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void usualWagerAndWindowFollowTheTable() throws Exception {
        for (int i = 0; i < 3; i++) {
            jdbc.update("""
                    INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents, status,
                                      locks_at, created_at, locked_at)
                    VALUES (?, ?, ?, 'u2pick', '{}', 'Q?', '["A","B"]', 250, 'SETTLED', now() - interval '1 hour',
                            now() - interval '1 hour' - interval '120 seconds', now() - interval '1 hour')
                    """, UUID.randomUUID(), table, host);
        }
        JsonNode spread = item(mine(memberSession), "spreads");
        assertThat(spread.path("wagerCents").asLong()).isEqualTo(250);
        assertThat(spread.path("windowSec").asInt()).isEqualTo(120);
        // Card games go by their own games: none yet, so the defaults.
        assertThat(item(mine(memberSession), "jackblack").path("wagerCents").asLong())
                .isEqualTo(100);
    }

    @Test
    void pagesStopAtTheHourlyAndDailyCapsWithARetryTime() throws Exception {
        // A fresh session each call stores a new page of rows, so an hour's and a day's pages are capped per account.
        jdbc.update("""
                INSERT INTO counters (key, count, expires_at) VALUES (?, ?, now() + interval '20 minutes')
                """, "rate:suggestions.hour:user:" + member, SuggestionService.PAGES_PER_HOUR);
        assertRefused(SuggestionService.TOO_MANY_THIS_HOUR);
        // A page refused for the hour doesn't count toward the day.
        assertThat(jdbc.queryForList("SELECT 1 FROM counters WHERE key = ?", "rate:suggestions.day:user:" + member))
                .isEmpty();

        jdbc.update("DELETE FROM counters WHERE key = ?", "rate:suggestions.hour:user:" + member);
        jdbc.update("""
                INSERT INTO counters (key, count, expires_at) VALUES (?, ?, now() + interval '3 hours')
                """, "rate:suggestions.day:user:" + member, SuggestionService.PAGES_PER_DAY);
        assertRefused(SuggestionService.TOO_MANY);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM suggestions WHERE viewer_id = ?", Integer.class, member))
                .isZero();
    }

    private void assertRefused(String message) throws Exception {
        MvcResult refused = mvc.perform(keyedRequest(HttpMethod.POST, "/tables/" + table + "/suggestions",
                memberSession, csrf, UUID.randomUUID().toString(), "{\"session\":\"" + UUID.randomUUID() + "\"}"))
                .andReturn();
        assertThat(refused.getResponse().getStatus()).isEqualTo(429);
        assertThat(refused.getResponse().getHeader("Retry-After")).isNotBlank();
        assertThat(json.readTree(refused.getResponse().getContentAsString()).path("message").asText())
                .startsWith(message).contains("Try again in");
    }

    @Test
    void seenKeepsTheLongestReportForTheViewersOwnTickets() throws Exception {
        JsonNode first = mine(memberSession).getFirst();
        String id = first.path("suggestionId").asText();
        String path = "/tables/" + table + "/suggestions/seen";
        mvc.perform(keyedRequest(HttpMethod.POST, path, memberSession, csrf, UUID.randomUUID().toString(),
                "{\"items\":[{\"suggestionId\":\"" + id + "\",\"seenMs\":2400}]}")).andExpect(status().isNoContent());
        mvc.perform(keyedRequest(HttpMethod.POST, path, memberSession, csrf, UUID.randomUUID().toString(),
                "{\"items\":[{\"suggestionId\":\"" + id + "\",\"seenMs\":900}]}")).andExpect(status().isNoContent());
        // Someone else's report on it changes nothing.
        mvc.perform(keyedRequest(HttpMethod.POST, path, hostSession, csrf, UUID.randomUUID().toString(),
                "{\"items\":[{\"suggestionId\":\"" + id + "\",\"seenMs\":99999}]}")).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT seen_ms FROM suggestions WHERE id = ?::uuid", Integer.class, id))
                .isEqualTo(2400);
        mvc.perform(keyedRequest(HttpMethod.POST, path, memberSession, csrf, UUID.randomUUID().toString(),
                "{\"items\":[{\"suggestionId\":\"" + id + "\",\"seenMs\":-1}]}")).andExpect(status().isBadRequest());
    }

    private int updates() {
        return jdbc.queryForObject("SELECT coalesce(max(updates), 0) FROM suggestion_models WHERE table_id = ?",
                Integer.class, table);
    }

    @Test
    void theTableLearnsFromTicketsSeenSentJoinedAndThumbed() throws Exception {
        List<JsonNode> items = mine(memberSession);
        JsonNode seenOnly = item(items, "totals");
        JsonNode sent = item(items, "spreads");
        String path = "/tables/" + table + "/suggestions/seen";
        // A glance teaches nothing; a second on screen counts the ticket, once.
        mvc.perform(keyedRequest(HttpMethod.POST, path, memberSession, csrf, UUID.randomUUID().toString(),
                "{\"items\":[{\"suggestionId\":\"" + seenOnly.path("suggestionId").asText() + "\",\"seenMs\":400}]}"))
                .andExpect(status().isNoContent());
        assertThat(updates()).isZero();
        for (int ms : List.of(1500, 3000)) {
            mvc.perform(keyedRequest(HttpMethod.POST, path, memberSession, csrf, UUID.randomUUID().toString(),
                    "{\"items\":[{\"suggestionId\":\"" + seenOnly.path("suggestionId").asText() + "\",\"seenMs\":"
                            + ms + "}]}")).andExpect(status().isNoContent());
        }
        assertThat(updates()).isEqualTo(1);

        MvcResult created = send(memberSession, proposal(sent));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        UUID bet = UUID.fromString(json.readTree(created.getResponse().getContentAsString()).path("id").asText());
        assertThat(updates()).as("the send").isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT counted FROM suggestions WHERE id = ?::uuid", Boolean.class,
                sent.path("suggestionId").asText())).isTrue();
        // Learned at the table only, and the first ticket of a new feed is still the best mean score.
        JsonNode next = page(memberSession, UUID.randomUUID(), "");
        assertThat(next.path("items").get(0).path("position").asInt()).isEqualTo(1);

        // Thumbs: the participant can vote, the read shows only their own, and it teaches the table.
        String choice = json.readTree(created.getResponse().getContentAsString()).path("choices").get(0).asText();
        mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/pick", memberSession, csrf,
                UUID.randomUUID().toString(), "{\"choice\":\"" + choice + "\"}")).andExpect(status().isNoContent());
        mvc.perform(get("/bets/" + bet).cookie(hostSession)).andExpect(status().isOk())
                .andExpect(jsonPath("$.viewerCanVote").value(false));
        mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/vote", hostSession, csrf,
                UUID.randomUUID().toString(), "{\"vote\":\"up\"}")).andExpect(status().isForbidden());
        mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/vote", memberSession, csrf,
                UUID.randomUUID().toString(), "{\"vote\":\"sideways\"}")).andExpect(status().isBadRequest());
        for (int i = 0; i < 2; i++) {
            mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/vote", memberSession, csrf,
                    UUID.randomUUID().toString(), "{\"vote\":\"up\"}")).andExpect(status().isNoContent());
        }
        assertThat(updates()).as("a repeat changes nothing").isEqualTo(3);
        JsonNode read = json.readTree(mvc.perform(get("/bets/" + bet).cookie(memberSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(com.p2picks.app.OpenApiSchemas.load("Bet").validate(read)).isEmpty();
        assertThat(read.path("viewerCanVote").asBoolean()).isTrue();
        assertThat(read.path("myVote").asText()).isEqualTo("up");
        mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/vote", memberSession, csrf,
                UUID.randomUUID().toString(), "{\"vote\":null}")).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bet_votes WHERE bet_id = ?", Integer.class, bet))
                .isZero();
        assertThat(updates()).isEqualTo(4);

        // Past the account's daily cap a thumb is kept but teaches nothing, and flipping it can't teach either.
        jdbc.update("UPDATE suggestion_teaching SET taught = ? WHERE table_id = ? AND user_id = ?", Learner.DAILY_CAP,
                table, member);
        for (String vote : List.of("down", "up")) {
            mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/vote", memberSession, csrf,
                    UUID.randomUUID().toString(), "{\"vote\":\"" + vote + "\"}")).andExpect(status().isNoContent());
        }
        assertThat(updates()).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT taught FROM bet_votes WHERE bet_id = ?", Integer.class, bet)).isZero();

        // At lock, how much of the table joined (one of two members) teaches it too.
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", bet);
        locks.lock(bet);
        assertThat(updates()).isEqualTo(5);

        // An outsider gets the same 404 as a missing bet; past seven days after it ends, voting is closed.
        Cookie outsiderSession = loginAs(prefix + "o");
        mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/vote", outsiderSession, csrf,
                UUID.randomUUID().toString(), "{\"vote\":\"up\"}")).andExpect(status().isNotFound());
        jdbc.update("UPDATE bets SET status = 'WASHED', locked_at = now() - interval '8 days', closed_at = now() - interval '8 days' WHERE id = ?", bet);
        mvc.perform(keyedRequest(HttpMethod.PUT, "/bets/" + bet + "/vote", memberSession, csrf,
                UUID.randomUUID().toString(), "{\"vote\":\"down\"}")).andExpect(status().isConflict());
        mvc.perform(get("/bets/" + bet).cookie(memberSession)).andExpect(jsonPath("$.viewerCanVote").value(false));

        // The admin's metrics: this table's sessions, seen tickets and send; players can't read them.
        mvc.perform(get("/admin/suggestions/metrics").cookie(memberSession)).andExpect(status().isForbidden());
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'ADMIN', 'ACTIVE')",
                UUID.randomUUID(), prefix + "a");
        JsonNode metrics = json.readTree(mvc.perform(get("/admin/suggestions/metrics").cookie(loginAs(prefix + "a")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(com.p2picks.app.OpenApiSchemas.load("SuggestionTotals").validate(metrics.path("overall")))
                .isEmpty();
        JsonNode mine = null;
        for (JsonNode row : metrics.path("tables")) if (row.path("tableId").asText().equals(table.toString())) mine = row;
        assertThat(mine).isNotNull();
        assertThat(com.p2picks.app.OpenApiSchemas.load("SuggestionTotals").validate(mine.path("totals"))).isEmpty();
        assertThat(mine.path("totals").path("sends").asLong()).isEqualTo(1);
        assertThat(mine.path("totals").path("seen").asLong()).isEqualTo(1);
        assertThat(mine.path("totals").path("scrollsToSend").asDouble())
                .isEqualTo(sent.path("position").asDouble());
        assertThat(metrics.path("byDay").get(0).path("sendsByMode").path("spreads").asLong()).isPositive();
    }

    @Test
    void retentionKeepsSentSuggestionsAndDropsOldUnsentOnes() throws Exception {
        List<JsonNode> items = mine(memberSession);
        JsonNode spread = item(items, "spreads");
        assertThat(send(memberSession, proposal(spread)).getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE suggestions SET served_at = now() - interval '31 days' WHERE table_id = ?", table);
        retention.deleteOlderThan(Duration.ofDays(30));
        assertThat(jdbc.queryForList("SELECT id::text FROM suggestions WHERE table_id = ?", String.class, table))
                .containsExactly(spread.path("suggestionId").asText());
    }
}
