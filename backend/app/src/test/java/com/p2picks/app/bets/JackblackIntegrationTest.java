package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** A Jackblack game end to end: propose, join, deal, lockstep steps, the dealer, timeouts and the ledger. */
class JackblackIntegrationTest extends IntegrationTestSupport {
    private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    @Autowired
    private JackblackService jackblack;

    private record Player(UUID id, Cookie session) {}

    private Player player(String prefix) throws Exception {
        String username = prefix + Long.toString(ThreadLocalRandom.current().nextLong(1L << 30), 36);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, ?, 3, 'PLAYER', 'ACTIVE')
                """, id, username);
        return new Player(id, loginAs(username));
    }

    private UUID table(Player host, Player... members) {
        UUID table = UUID.randomUUID();
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            code.append(CODE_ALPHABET.charAt(ThreadLocalRandom.current().nextInt(CODE_ALPHABET.length())));
        }
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Casino', '🃏', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, host.id());
        for (Player member : members) {
            jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')", table,
                    member.id());
        }
        return table;
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, Player who, Object body)
            throws Exception {
        Csrf csrf = csrf();
        request.cookie(who.session(), csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token()).header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse propose(Player proposer, UUID table, Map<String, Object> rules) throws Exception {
        return send(post("/tables/{id}/bets", table), proposer, Map.of("modeId", "jackblack", "wagerCents", 100,
                "durationSec", 30, "rules", rules));
    }

    private UUID proposed(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
    }

    private int join(Player who, UUID bet) throws Exception {
        return send(put("/bets/{id}/game/seat", bet), who, null).getStatus();
    }

    private JsonNode game(Player who, UUID bet) throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/bets/{id}/game", bet).cookie(who.session()))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode game = json.readTree(response.getContentAsString());
        assertThat(OpenApiSchemas.load("JackblackGame").validate(game)).isEmpty();
        return game;
    }

    private MockHttpServletResponse act(Player who, UUID bet, String action) throws Exception {
        return send(post("/bets/{id}/game/actions", bet), who, Map.of("action", action));
    }

    /** Hands out the given shoes in order (top card first), then shuffled ones. */
    private static JackblackGame.Shoes stacked(String... shoes) {
        Deque<List<String>> queue = new ArrayDeque<>();
        for (String shoe : shoes) queue.add(List.of(shoe.split(" ")));
        Random random = new Random(1);
        return secret -> queue.isEmpty() ? CardShuffle.cards(secret, 0) : queue.poll();
    }

    /** Ends the pause after a round now instead of in a few seconds, so the next round deals. */
    private void skipPause(UUID bet) throws Exception {
        String state = jdbc.queryForObject("SELECT state::text FROM card_games WHERE bet_id = ?", String.class,
                bet);
        JackblackGame game = json.readValue(state, JackblackGame.class);
        assertThat(game.phase).isEqualTo(JackblackGame.RESULTS);
        game.deadline = 1;
        jdbc.update("UPDATE card_games SET state = ?::jsonb WHERE bet_id = ?", json.writeValueAsString(game),
                bet);
        assertThat(jackblack.expire(bet)).isTrue();
    }

    /** Closes the join window and deals; this game's rounds come from {@code shoes}. */
    private void deal(UUID bet, JackblackGame.Shoes shoes) {
        jackblack.dealFrom(shoes);
        jdbc.update("UPDATE bets SET locks_at = clock_timestamp() - interval '1 second' WHERE id = ?", bet);
        assertThat(jackblack.deal(bet)).isTrue();
    }

    @AfterEach
    void shuffleAgain() {
        jackblack.dealFrom(null);
    }

    private Map<UUID, Long> ledger(UUID bet) {
        Map<UUID, Long> totals = new HashMap<>();
        jdbc.query("SELECT user_id, sum(delta_cents) AS total FROM ledger_entries WHERE bet_id = ? GROUP BY user_id",
                rs -> {
                    totals.put(rs.getObject("user_id", UUID.class), rs.getLong("total"));
                }, bet);
        return totals;
    }

    private static Player who(JsonNode id, Player... players) {
        for (Player player : players) if (player.id().toString().equals(id.asText())) return player;
        throw new AssertionError("Nobody is " + id);
    }

    @Test
    void aGameFromProposalToPayout() throws Exception {
        Player pat = player("pat");
        Player ann = player("ann");
        UUID table = table(pat, ann);
        // The deck count isn't the proposer's: it's drawn, hidden, for every round.
        assertThat(propose(pat, table, Map.of("decks", 2)).getStatus()).isEqualTo(400);
        UUID bet = proposed(propose(pat, table, Map.of()));
        JsonNode proposedBet = json.readTree(mvc.perform(get("/bets/{id}", bet).cookie(ann.session()))
                .andReturn().getResponse().getContentAsString());
        assertThat(proposedBet.path("modeId").asText()).isEqualTo("jackblack");
        assertThat(proposedBet.path("config").has("decks")).isFalse();

        // The proposer is in already but may leave like anyone; leaving takes them out completely (it's not one of
        // their bets any more), and everyone can see who's in. Ann joins (twice is fine); it's played, not picked.
        assertThat(proposedBet.path("participantIds")).extracting(JsonNode::asText).containsExactly(pat.id().toString());
        assertThat(send(delete("/bets/{id}/game/seat", bet), pat, null).getStatus()).isEqualTo(204);
        JsonNode left = json.readTree(mvc.perform(get("/bets/{id}", bet).cookie(pat.session()))
                .andReturn().getResponse().getContentAsString());
        assertThat(left.path("myParticipation").asText()).isEqualTo("not_joined");
        assertThat(left.path("participantIds")).isEmpty();
        assertThat(join(pat, bet)).isEqualTo(204);
        assertThat(join(ann, bet)).isEqualTo(204);
        assertThat(join(ann, bet)).isEqualTo(204);
        assertThat(send(put("/bets/{id}/pick", bet), ann, Map.of("choice", "Up")).getStatus()).isEqualTo(400);
        JsonNode waiting = game(pat, bet);
        assertThat(waiting.path("phase").asText()).isEqualTo("waiting");
        assertThat(waiting.path("players")).extracting(JsonNode::asText)
                .containsExactly(pat.id().toString(), ann.id().toString());
        // Two players, ante 1.00, doubling and one split: (4.00 + 4.00) × 1 other player.
        assertThat(jdbc.queryForList("SELECT risk_cents FROM card_players WHERE bet_id = ?", Long.class, bet))
                .containsOnly(800L);

        // Round 1: the seat's 19 against the dealer's 17. Round 2: 20 against 20.
        deal(bet, stacked("TS 7H 9D TC", "TH QS KD JC"));
        JsonNode first = game(ann, bet);
        assertThat(first.path("phase").asText()).isEqualTo("play");
        assertThat(first.path("dealer")).extracting(JsonNode::asText).containsExactly("7H", "??");
        Player dealer = who(first.path("dealerId"), pat, ann);
        Player seat = dealer == pat ? ann : pat;
        assertThat(act(dealer, bet, "stand").getStatus()).isEqualTo(409);
        assertThat(act(seat, bet, "stand").getStatus()).isEqualTo(204);

        JsonNode dealerTurn = game(seat, bet);
        assertThat(dealerTurn.path("phase").asText()).isEqualTo("dealer");
        assertThat(dealerTurn.has("moves")).as("the seat has nothing left to do").isFalse();
        assertThat(game(dealer, bet).path("moves").path("options").get(0).path("as").asText()).isEqualTo("flip");
        assertThat(act(seat, bet, "deal").getStatus()).isEqualTo(409);
        assertThat(act(dealer, bet, "deal").getStatus()).isEqualTo(204);
        assertThat(game(dealer, bet).path("moves").path("options").get(0).path("as").asText()).isEqualTo("stand");
        assertThat(act(dealer, bet, "deal").getStatus()).isEqualTo(204);

        // A short pause shows how round 1 went: the round's number, no seats, nobody can move.
        JsonNode pause = game(seat, bet);
        assertThat(pause.path("phase").asText()).isEqualTo("results");
        assertThat(pause.path("round").asInt()).isEqualTo(1);
        assertThat(pause.has("seats")).isFalse();
        assertThat(pause.path("history")).hasSize(1);
        assertThat(act(seat, bet, "stand").getStatus()).isEqualTo(409);
        skipPause(bet);

        // Round 2: the other player deals.
        JsonNode second = game(seat, bet);
        assertThat(second.path("round").asInt()).isEqualTo(2);
        assertThat(second.path("dealerId").asText()).isEqualTo(seat.id().toString());
        assertThat(second.path("history")).hasSize(1);
        assertThat(act(dealer, bet, "stand").getStatus()).isEqualTo(204);
        assertThat(act(seat, bet, "deal").getStatus()).isEqualTo(204);
        assertThat(act(seat, bet, "deal").getStatus()).isEqualTo(204);
        // The last round's results stay up before the final standings, and nothing is paid until then.
        JsonNode last = game(ann, bet);
        assertThat(last.path("phase").asText()).isEqualTo("results");
        assertThat(last.path("history")).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet)).isNotEqualTo("SETTLED");
        skipPause(bet);

        JsonNode done = game(ann, bet);
        assertThat(done.path("phase").asText()).isEqualTo("done");
        assertThat(done.path("history")).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet)).isEqualTo("SETTLED");
        assertThat(ledger(bet)).isEqualTo(Map.of(seat.id(), 100L, dealer.id(), -100L));
    }

    @Test
    void playersTakeTurnsAndEveryoneSeesWhoseTurnItIs() throws Exception {
        Player pat = player("pat");
        Player ann = player("ann");
        Player bob = player("bob");
        UUID table = table(pat, ann, bob);
        UUID bet = proposed(propose(pat, table, Map.of()));
        join(ann, bet);
        join(bob, bet);
        // Seats get 10+2 and 10+3; the dealer shows 9.
        deal(bet, stacked("TS TH 9D 2C 3C 8S 5D 6H"));
        JsonNode dealt = game(pat, bet);
        Player one = who(dealt.path("seats").get(0).path("userId"), pat, ann, bob);
        Player two = who(dealt.path("seats").get(1).path("userId"), pat, ann, bob);
        Player dealer = who(dealt.path("dealerId"), pat, ann, bob);
        assertThat(dealt.path("turnId").asText()).isEqualTo(one.id().toString());

        // The second seat waits its turn, its buttons there but not allowed; the acting player's hit is.
        assertThat(act(two, bet, "hit").getStatus()).isEqualTo(409);
        JsonNode first = game(one, bet).path("moves");
        assertThat(first.path("yourMove").asBoolean()).isTrue();
        assertThat(first.path("options").get(0).path("enabled").asBoolean()).isTrue();
        JsonNode second = game(two, bet).path("moves");
        assertThat(second.path("yourMove").asBoolean()).isFalse();
        assertThat(second.path("options")).extracting(o -> o.path("action").asText())
                .containsExactly("hit", "stand", "double", "split");
        assertThat(second.path("options")).allMatch(o -> !o.path("enabled").asBoolean());
        assertThat(game(dealer, bet).has("moves")).isFalse();

        // A hit is dealt at once and everyone sees it, the current hand marked.
        assertThat(act(one, bet, "hit").getStatus()).isEqualTo(204);
        JsonNode seenByTwo = game(two, bet);
        assertThat(seenByTwo.path("turnId").asText()).isEqualTo(one.id().toString());
        JsonNode oneHand = seenByTwo.path("seats").get(0).path("hands").get(0);
        assertThat(oneHand.path("cards")).extracting(JsonNode::asText).containsExactly("TS", "2C", "5D");
        assertThat(oneHand.path("current").asBoolean()).isTrue();
        assertThat(seenByTwo.path("seats").get(1).path("hands").get(0).path("current").asBoolean()).isFalse();

        assertThat(act(one, bet, "stand").getStatus()).isEqualTo(204);
        assertThat(game(dealer, bet).path("turnId").asText()).isEqualTo(two.id().toString());
        assertThat(act(two, bet, "hit").getStatus()).isEqualTo(204);
        assertThat(game(dealer, bet).path("seats").get(1).path("hands").get(0).path("cards"))
                .extracting(JsonNode::asText).containsExactly("TH", "3C", "6H");
    }

    @Test
    void aLapsedTimerStandsTheActingHand() throws Exception {
        Player pat = player("pat");
        Player ann = player("ann");
        UUID table = table(pat, ann);
        UUID bet = proposed(propose(pat, table, Map.of("decisionSec", 10)));
        join(ann, bet);
        deal(bet, stacked("TS 7H 9D TC"));
        assertThat(jackblack.expire(bet)).isFalse();
        String state = jdbc.queryForObject("SELECT state::text FROM card_games WHERE bet_id = ?", String.class,
                bet);
        JackblackGame game = json.readValue(state, JackblackGame.class);
        game.deadline = 1;
        jdbc.update("UPDATE card_games SET state = ?::jsonb WHERE bet_id = ?", json.writeValueAsString(game),
                bet);
        assertThat(jackblack.expire(bet)).isTrue();
        JsonNode after = game(pat, bet);
        assertThat(after.path("phase").asText()).isEqualTo("dealer");
        assertThat(after.path("seats").get(0).path("hands").get(0).path("done").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT next_deadline IS NOT NULL FROM card_games WHERE bet_id = ?",
                Boolean.class, bet)).isTrue();
    }

    @Test
    void aGameNobodyJoinedWashes() throws Exception {
        Player pat = player("pat");
        UUID table = table(pat, player("ann"));
        UUID bet = proposed(propose(pat, table, Map.of()));
        deal(bet, stacked());
        assertThat(jdbc.queryForMap("SELECT status, wash_reason FROM bets WHERE id = ?", bet))
                .containsEntry("status", "WASHED").containsEntry("wash_reason", CardGames.NOT_ENOUGH);
    }

    @Test
    void aFinishedGameRunsBackOnceAndLaterTapsJoinIt() throws Exception {
        Player pat = player("pat"), ann = player("ann");
        UUID table = table(pat, ann);
        UUID bet = proposed(propose(pat, table, Map.of()));
        // Not over yet: nothing to run back.
        assertThat(send(post("/bets/{id}/rematch", bet), ann, null).getStatus()).isEqualTo(409);
        deal(bet, stacked());
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet)).isEqualTo("WASHED");

        // Ann runs it back: the same game, a 30-second window, Ann in it.
        MockHttpServletResponse first = send(post("/bets/{id}/rematch", bet), ann, null);
        assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(201);
        JsonNode rematch = json.readTree(first.getContentAsString());
        assertThat(rematch.path("proposerId").asText()).isEqualTo(ann.id().toString());
        assertThat(rematch.path("participantIds")).extracting(JsonNode::asText).containsExactly(ann.id().toString());
        assertThat(jdbc.queryForObject("""
                SELECT extract(epoch FROM locks_at - created_at)::int FROM bets WHERE id = ?
                """, Integer.class, UUID.fromString(rematch.path("id").asText()))).as("the default join window").isEqualTo(60);
        // Pat's tap joins that one rather than starting another; tapping again changes nothing.
        MockHttpServletResponse second = send(post("/bets/{id}/rematch", bet), pat, null);
        assertThat(second.getStatus()).isEqualTo(200);
        assertThat(json.readTree(second.getContentAsString()).path("id")).isEqualTo(rematch.path("id"));
        assertThat(send(post("/bets/{id}/rematch", bet), pat, null).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bets WHERE rematch_of = ?", Integer.class, bet))
                .isEqualTo(1);
        // The finished game points at it, and says you're in.
        JsonNode finished = json.readTree(mvc.perform(get("/bets/{id}", bet).cookie(pat.session()))
                .andReturn().getResponse().getContentAsString());
        assertThat(finished.path("rematch").path("id")).isEqualTo(rematch.path("id"));
        assertThat(finished.path("rematch").path("joined").asBoolean()).isTrue();
    }

    @Test
    void someoneNotAtTheTableLearnsNothingFromARematch() throws Exception {
        Player pat = player("pat"), ann = player("ann"), outsider = player("out");
        UUID table = table(pat, ann);
        table(outsider, player("own"));
        UUID bet = proposed(propose(pat, table, Map.of()));
        // Running, finished, then already run back: always the 404 an unknown bet gets.
        assertThat(send(post("/bets/{id}/rematch", bet), outsider, null).getStatus()).isEqualTo(404);
        deal(bet, stacked());
        assertThat(send(post("/bets/{id}/rematch", bet), outsider, null).getStatus()).isEqualTo(404);
        assertThat(send(post("/bets/{id}/rematch", bet), ann, null).getStatus()).isEqualTo(201);
        assertThat(send(post("/bets/{id}/rematch", bet), outsider, null).getStatus()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bets WHERE rematch_of = ?", Integer.class, bet))
                .isEqualTo(1);
    }

    @Test
    void onlyTheTableLearnsAGameExistsFromAMove() throws Exception {
        Player pat = player("pat"), watcher = player("wat"), outsider = player("out");
        UUID table = table(pat, watcher);
        table(outsider);
        UUID bet = proposed(propose(pat, table, Map.of()));
        // Watching at the table isn't playing; to anyone else the game is the 404 an unknown bet gets.
        assertThat(act(watcher, bet, "stand").getStatus()).isEqualTo(403);
        assertThat(act(outsider, bet, "stand").getStatus()).isEqualTo(404);
        assertThat(act(outsider, UUID.randomUUID(), "stand").getStatus()).isEqualTo(404);
        // Even a move no game knows: the outsider can't tell a card game from a missing bet by its 400.
        assertThat(act(outsider, bet, "raise").getStatus()).isEqualTo(404);
        assertThat(act(watcher, bet, "raise").getStatus()).isEqualTo(400);
    }

    @Test
    void theProposersPlayerRangeCapsJoinsAndWashesAShortGame() throws Exception {
        Player pat = player("pat"), ann = player("ann"), bob = player("bob");
        UUID table = table(pat, ann, bob);
        assertThat(propose(pat, table, Map.of("minPlayers", 3, "maxPlayers", 2)).getStatus()).isEqualTo(400);
        assertThat(propose(pat, table, Map.of("minPlayers", 1)).getStatus()).isEqualTo(400);
        // Two at most: the proposer and one more.
        UUID capped = proposed(propose(pat, table, Map.of("maxPlayers", 2)));
        assertThat(join(ann, capped)).isEqualTo(204);
        assertThat(join(bob, capped)).isEqualTo(409);
        // Three at least: two at the deal washes.
        UUID needsThree = proposed(propose(pat, table, Map.of("minPlayers", 3)));
        assertThat(join(ann, needsThree)).isEqualTo(204);
        deal(needsThree, stacked());
        assertThat(jdbc.queryForMap("SELECT status, wash_reason FROM bets WHERE id = ?", needsThree))
                .containsEntry("status", "WASHED").containsEntry("wash_reason", CardGames.NOT_ENOUGH);
    }

    @Test
    void everyonesWorstCaseMustFitTheirFreePointsFirstComeFirstServed() throws Exception {
        Player pat = player("pat");
        Player ann = player("ann");
        Player bob = player("bob");
        Player cat = player("cat");
        Player dan = player("dan");
        UUID table = table(pat, ann, bob, cat, dan);
        // Everyone starts at 10 points; Pat and Bob are up 10 each (from Dan), so they have 20.
        jdbc.update("UPDATE tables SET starting_points_cents = 1000 WHERE id = ?", table);
        UUID earlier = insertBet(table, pat.id(), dan.id(), "SETTLED", false, true, 1000, 1000);
        appendDelta(earlier, table, bob.id(), dan.id(), 1000);
        UUID bet = proposed(propose(pat, table, Map.of("splitting", true)));
        // Two players: 8.00 each; three: 16.00; four: 24.00.
        assertThat(join(ann, bet)).isEqualTo(204);
        assertThat(join(bob, bet)).isEqualTo(204);
        MockHttpServletResponse refused = send(put("/bets/{id}/game/seat", bet), cat, null);
        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(refused.getContentAsString()).contains("not_enough_points")
                .contains("You have 10 points free here; this game's worst case needs 24 points.");
        assertThat(jdbc.queryForList("SELECT risk_cents FROM card_players WHERE bet_id = ?", Long.class, bet))
                .containsOnly(1600L);

        // At the deal, first come, first served: Ann joined before Bob, and three players would leave her short,
        // so Bob is the one left out and Pat and Ann play two-handed.
        deal(bet, stacked());
        assertThat(jdbc.queryForList("SELECT user_id FROM card_players WHERE bet_id = ?", UUID.class, bet))
                .containsExactlyInAnyOrder(pat.id(), ann.id());
        assertThat(jdbc.queryForList("SELECT risk_cents FROM card_players WHERE bet_id = ?", Long.class, bet))
                .containsOnly(800L);
        assertThat(game(pat, bet).path("order")).hasSize(2);
    }

    @Test
    void offStopsMembersButHostsCanAlwaysPropose() throws Exception {
        Player host = player("hst");
        Player ann = player("ann");
        UUID table = table(host, ann);
        assertThat(send(patch("/tables/{id}/settings", table), host, Map.of("jackblackEnabled", false))
                .getStatus()).isEqualTo(200);
        assertThat(propose(ann, table, Map.of()).getStatus()).isEqualTo(403);
        proposed(propose(host, table, Map.of()));
        assertThat(send(patch("/tables/{id}/settings", table), host, Map.of("jackblackEnabled", "nobody"))
                .getStatus()).isEqualTo(400);
        assertThat(send(patch("/tables/{id}/settings", table), ann, Map.of("jackblackEnabled", true))
                .getStatus()).isEqualTo(403);
        // Rotations aren't a rule any more (one each; "Run it back" plays another).
        assertThat(propose(host, table, Map.of("rotations", 2)).getStatus()).isEqualTo(400);
    }

    @Test
    void theProposersWorstCaseMustFitTheirFreePoints() throws Exception {
        Player pat = player("pat");
        UUID table = table(pat, player("ann"));
        jdbc.update("UPDATE tables SET starting_points_cents = 500 WHERE id = ?", table);
        MockHttpServletResponse full = propose(pat, table, Map.of());
        assertThat(full.getStatus()).isEqualTo(409);
        assertThat(full.getContentAsString()).contains("not_enough_points");
        // No doubling or splits: (1.00 + 1.50 for a natural) = 2.50 fits 5.00.
        proposed(propose(pat, table, Map.of("doubling", false, "splitting", false)));
    }

    @Test
    void aFourFunGameHasNoAnteAndPlaysForZero() throws Exception {
        Player pat = player("pat");
        Player bob = player("bob");
        UUID table = table(pat, bob);
        // The slider's 0 is 4fun; an ante under the 0.10 minimum is refused, and a stale forFun field is unreadable.
        assertThat(send(post("/tables/{id}/bets", table), pat, Map.of("modeId", "jackblack", "wagerCents", 5,
                "durationSec", 30, "rules", Map.of())).getStatus()).isEqualTo(400);
        assertThat(send(post("/tables/{id}/bets", table), pat, Map.of("modeId", "jackblack", "wagerCents", 0,
                "durationSec", 30, "forFun", true, "rules", Map.of())).getStatus()).isEqualTo(400);
        UUID bet = proposed(send(post("/tables/{id}/bets", table), pat, Map.of("modeId", "jackblack",
                "wagerCents", 0, "durationSec", 30, "rules", Map.of())));
        assertThat(join(bob, bet)).isEqualTo(204);
        assertThat(jdbc.queryForList("SELECT risk_cents FROM card_players WHERE bet_id = ?", Long.class, bet))
                .containsOnly(0L);
        // Round 1: the seat's 19 against the dealer's 17. Round 2: 20 against 20.
        deal(bet, stacked("TS 7H 9D TC", "TH QS KD JC"));
        JsonNode dealt = game(pat, bet);
        assertThat(dealt.path("phase").asText()).isNotEqualTo("waiting");
        dealt.path("totals").forEach(total -> assertThat(total.asLong()).isZero());
    }

    @Test
    void everySeatIsPublicAndTheShoeIsRevealedForAuditOnlyAtTheEnd() throws Exception {
        Player pat = player("pat");
        Player ann = player("ann");
        Player bob = player("bob");
        Player cat = player("cat");
        UUID table = table(pat, ann, bob, cat);
        UUID bet = proposed(propose(pat, table, Map.of()));
        assertThat(join(ann, bet)).isEqualTo(204);
        assertThat(join(bob, bet)).isEqualTo(204);
        deal(bet, null);
        Map<UUID, Player> byId = Map.of(pat.id(), pat, ann.id(), ann, bob.id(), bob);

        JsonNode asCat = game(cat, bet);
        if (asCat.path("phase").asText().equals("play")) {
            // Everyone, a member who isn't playing included, sees every seat's cards (never the hole card).
            assertThat(asCat.path("dealer").get(1).asText()).isEqualTo("??");
            asCat.path("seats").forEach(s -> assertThat(s.has("hands")).isTrue());
            for (Player player : List.of(pat, ann, bob)) {
                game(player, bet).path("seats").forEach(s -> assertThat(s.has("hands")).isTrue());
            }
        }
        // Each round's commitment is shown from the deal; its deck count and seed are not.
        assertThat(asCat.path("shuffles")).hasSize(3);
        asCat.path("shuffles").forEach(s -> {
            assertThat(s.path("commitment").asText()).hasSize(64);
            assertThat(s.has("seed")).isFalse();
            assertThat(s.has("decks")).isFalse();
        });

        // Everyone stands and every dealer plays out, round after round.
        for (int step = 0; step < 100; step++) {
            JsonNode now = game(cat, bet);
            if (now.path("phase").asText().equals("done")) break;
            if (now.path("phase").asText().equals("results")) {
                skipPause(bet);
                continue;
            }
            for (Player player : List.of(pat, ann, bob)) {
                act(player, bet, "stand");
                act(player, bet, "deal");
            }
        }
        JsonNode done = game(cat, bet);
        assertThat(done.path("phase").asText()).isEqualTo("done");
        for (JsonNode shuffle : done.path("shuffles")) {
            CardShuffle.Secret secret = new CardShuffle.Secret(shuffle.path("round").asInt(),
                    shuffle.path("decks").asInt(), shuffle.path("seed").asText());
            assertThat(secret.decks).isBetween(1, 8);
            // The revealed secret matches what was committed, and the round's cards are the top of its shoe.
            assertThat(secret.commitment()).isEqualTo(shuffle.path("commitment").asText());
            JsonNode round = done.path("history").get(secret.round - 1);
            List<String> dealt = new java.util.ArrayList<>();
            round.path("dealer").forEach(c -> dealt.add(c.asText()));
            round.path("seats").forEach(s -> s.path("hands").forEach(h -> h.path("cards")
                    .forEach(c -> dealt.add(c.asText()))));
            List<String> top = new java.util.ArrayList<>(CardShuffle.cards(secret, 0).subList(0, dealt.size()));
            java.util.Collections.sort(dealt);
            java.util.Collections.sort(top);
            assertThat(dealt).isEqualTo(top);
        }
    }

    @Test
    void theShuffleIsFixedBySeedAndSpreadsEveryCard() {
        CardShuffle.Secret secret = new CardShuffle.Secret(1, 2, "00".repeat(32));
        List<String> shoe = CardShuffle.cards(secret, 0);
        assertThat(shoe).hasSize(104).isEqualTo(CardShuffle.cards(secret, 0));
        assertThat(new java.util.HashSet<>(shoe)).hasSize(52);
        assertThat(shoe).isNotEqualTo(CardShuffle.cards(secret, 1));
        // Pinned so the client's audit, which replays this shuffle, can check it gets the same cards.
        assertThat(shoe.subList(0, 6)).isEqualTo(List.of("5D", "8D", "QS", "7H", "KH", "AH"));
        assertThat(secret.commitment()).isEqualTo("791e338ebc7be61ca9e96400bb0e3a463e937598712287692cf8cfa5434f7728");
    }
}
