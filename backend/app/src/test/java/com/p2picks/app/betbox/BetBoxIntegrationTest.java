package com.p2picks.app.betbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import com.p2picks.app.bets.ProposalDrafts;
import com.p2picks.app.common.RateLimiter;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.sports.SportsSlate;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The bet box against the real database, slate, proposal rules and rate limiter, with Jev scripted (the shared
 * context has no model key, so the served endpoints answer that typing isn't available).
 */
class BetBoxIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private Nicknames nicknames;

    @Autowired
    private Phrases phrases;

    @Autowired
    private HeadlineStats headlines;

    @Autowired
    private ProposalDrafts drafts;

    @Autowired
    private SportsSlate slate;

    @Autowired
    private RateLimiter limiter;

    private final UUID host = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID outsider = UUID.randomUUID();
    private final UUID table = UUID.randomUUID();
    private final String gameId = "NBA-" + ThreadLocalRandom.current().nextLong(1L << 40);
    private String prefix;

    /** Jev scripted by question id; every request it was asked is kept. */
    private static final class Scripted implements BetBoxModels {
        final List<Map<String, Question>> asked = new ArrayList<>();
        final BiFunction<String, Question, Answer> answers;
        boolean configured = true;

        Scripted(BiFunction<String, Question, Answer> answers) {
            this.answers = answers;
        }

        @Override
        public boolean configured() {
            return configured;
        }

        @Override
        public Map<String, Answer> decide(String state, Map<String, Question> questions) {
            asked.add(questions);
            Map<String, Answer> out = new LinkedHashMap<>();
            questions.forEach((id, question) -> out.put(id, answers.apply(id, question)));
            return out;
        }

        @Override
        public Optional<Wording> word(String message) {
            return Optional.empty();
        }
    }

    private static BetBoxModels.Answer choice(String key, double p) {
        return new BetBoxModels.Answer(key, Map.of(key, p), p, 0, false);
    }

    /** A number candidate by its value in the message. */
    private static String number(BetBoxModels.Question question, String raw) {
        return question.criteria().entrySet().stream().filter(e -> e.getValue().startsWith(raw + " "))
                .map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    /** "Celtics -3.5, 2 points" on the seeded game. */
    private BetBoxModels.Answer spread(String id, BetBoxModels.Question question) {
        return switch (id) {
            case "intent" -> choice("bet_request", 0.97);
            case "mode" -> choice("spreads", 0.9);
            case "game" -> choice(gameId, 0.95);
            case "team" -> choice("BOS", 0.9);
            case "spread" -> choice(number(question, "-3.5"), 0.9);
            case "wager" -> choice(number(question, "2"), 0.9);
            default -> new BetBoxModels.Answer(null, Map.of(), 0, 0.05, false);
        };
    }

    private void seed(String prefix) {
        this.prefix = prefix;
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE'), (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, host, prefix + "h", member, prefix + "m", outsider, prefix + "o");
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Box', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, member);
        // Starts in a minute, so it's on today's slate.
        jdbc.update("""
                INSERT INTO games (id, league, provider_id, status, starts_at, home_abbreviation, home_name, home_city,
                                   away_abbreviation, away_name, away_city, observed_at)
                VALUES (?, 'NBA', ?, 'SCHEDULED', ?, 'BOS', 'Celtics', 'Boston', 'NYK', 'Knicks', 'New York', now())
                """, gameId, gameId.substring(4), java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
    }

    private BetBoxService service(BetBoxModels models) {
        return new BetBoxService(models, nicknames, phrases, headlines, drafts, slate, limiter, jdbc, json);
    }

    private static Jwt jwt(UUID user) {
        return Jwt.withTokenValue("test").header("alg", "none").subject(user.toString()).build();
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request, Cookie session, Csrf csrf,
            String body) {
        return request.cookie(session, csrf.cookie()).header("Origin", "http://127.0.0.1:8080")
                .header("X-CSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void aTypedSpreadIsCheckedByTheRealRulesLoggedAndNeverABet() throws Exception {
        seed("bbs");
        Scripted jev = new Scripted(this::spread);
        BetBoxService box = service(jev);

        BetBoxService.Reading reading = box.read(jwt(member), table, "Celtics -3.5, 2 points",
                BetBoxPipeline.Hints.NONE);
        JsonNode body = json.valueToTree(reading);
        assertThat(OpenApiSchemas.load("BetBoxReading").validate(body)).isEmpty();
        assertThat(reading.landing()).isEqualTo("preview");
        BetBoxPipeline.Seed seed = reading.fill().seed();
        assertThat(seed.modeId()).isEqualTo("spreads");
        assertThat(seed.gameId()).isEqualTo(gameId);
        assertThat(seed.config()).containsEntry("line", new BigDecimal("-3.5"));
        assertThat(seed.wagerCents()).isEqualTo(200L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bets WHERE table_id = ?", Integer.class, table))
                .as("never creates a bet").isZero();

        Map<String, Object> logged = jdbc.queryForMap("SELECT user_id, table_id, message, landing, mode, next_step "
                + "FROM bet_box_entries WHERE id = ?", reading.entryId());
        assertThat(logged).containsEntry("user_id", member).containsEntry("table_id", table)
                .containsEntry("message", "Celtics -3.5, 2 points").containsEntry("landing", "preview")
                .containsEntry("mode", "spreads");
        assertThat(logged.get("next_step")).isNull();

        // A line the real rules refuse opens the setup with their message, not the Preview.
        Scripted between = new Scripted((id, q) -> id.equals("spread") ? choice(number(q, "-3.25"), 0.9)
                : spread(id, q));
        BetBoxService.Reading refused = service(between).read(jwt(member), table, "Celtics -3.25, 2 points",
                BetBoxPipeline.Hints.NONE);
        assertThat(refused.landing()).isEqualTo("setup");
        assertThat(refused.fill().needs()).contains("line");
        assertThat(refused.fill().notes()).contains("Pick a line that ends in .0 or .5.");

        // The next step: the first report stands, and only the one who typed it can report.
        box.nextStep(jwt(member), table, reading.entryId(), "sent");
        box.nextStep(jwt(member), table, reading.entryId(), "backed_out");
        assertThat(jdbc.queryForObject("SELECT next_step FROM bet_box_entries WHERE id = ?", String.class,
                reading.entryId())).isEqualTo("sent");
        assertThatThrownBy(() -> box.nextStep(jwt(host), table, reading.entryId(), "edited"))
                .isInstanceOfSatisfying(Refusal.class, refusal -> assertThat(refusal.status()).isEqualTo(404));
        assertThatThrownBy(() -> box.nextStep(jwt(member), table, reading.entryId(), "maybe"))
                .isInstanceOfSatisfying(Refusal.class, refusal -> assertThat(refusal.status()).isEqualTo(400));
    }

    @Test
    void modesAndLeaguesTheHostsTurnedOffAreNeverRoutedTo() throws Exception {
        seed("bbo");
        jdbc.update("UPDATE tables SET sports_modes_off = ARRAY['spreads'], jackblack_enabled = false WHERE id = ?",
                table);
        Scripted jev = new Scripted(this::spread);
        service(jev).read(jwt(member), table, "Celtics -3.5, 2 points", BetBoxPipeline.Hints.NONE);
        Map<String, String> routed = jev.asked.getFirst().get("mode").criteria();
        assertThat(routed).doesNotContainKeys("spreads", "jackblack").containsKey("totals");

        // A dropdown naming a mode that's off is ignored rather than trusted.
        Scripted hinted = new Scripted(this::spread);
        BetBoxService.Reading reading = service(hinted).read(jwt(member), table, "Celtics -3.5, 2 points",
                new BetBoxPipeline.Hints(null, "spreads", null));
        assertThat(reading.fill() == null ? null : reading.fill().mode()).isNotEqualTo("spreads");
        assertThat(jdbc.queryForObject("SELECT hints::text FROM bet_box_entries WHERE id = ?", String.class,
                reading.entryId())).isEqualTo("{}");

        // With NBA off, the NBA game isn't on the slate the models see.
        jdbc.update("UPDATE tables SET sports_modes_off = '{}', leagues_off = ARRAY['NBA'] WHERE id = ?", table);
        Scripted noNba = new Scripted(this::spread);
        service(noNba).read(jwt(member), table, "Celtics -3.5, 2 points", BetBoxPipeline.Hints.NONE);
        BetBoxModels.Question game = noNba.asked.getFirst().get("game");
        assertThat(game == null ? Map.of() : game.criteria()).doesNotContainKey(gameId);
    }

    @Test
    void aLeagueLeavesOnlyItsModes() throws Exception {
        seed("bbl");
        // Custom: only U2Pick, with every game still listed (a custom question can be about one).
        Scripted custom = new Scripted(this::spread);
        service(custom).read(jwt(member), table, "Will Tatum score 30? 2 points",
                new BetBoxPipeline.Hints("CUSTOM", null, null));
        assertThat(custom.asked.getFirst().get("mode").criteria()).containsOnlyKeys("u2pick");

        // Card games: only Jackblack and Hold'em.
        Scripted cards = new Scripted(this::spread);
        service(cards).read(jwt(member), table, "Jackblack, 2 points",
                new BetBoxPipeline.Hints("CARD_GAMES", null, null));
        assertThat(cards.asked.getFirst().get("mode").criteria()).containsOnlyKeys("jackblack", "holdem");

        // NBA: its sports modes and U2Pick, no card games and no NFL-only mode.
        Scripted nba = new Scripted(this::spread);
        service(nba).read(jwt(member), table, "Celtics -3.5, 2 points", new BetBoxPipeline.Hints("NBA", null, null));
        assertThat(nba.asked.getFirst().get("mode").criteria()).containsKeys("u2pick", "spreads")
                .doesNotContainKeys("jackblack", "holdem", "predict_drive");

        // A mode outside the league wins over it, and an unknown league is "any".
        BetBoxService.Reading outside = service(new Scripted(this::spread)).read(jwt(member), table,
                "Celtics -3.5, 2 points", new BetBoxPipeline.Hints("CARD_GAMES", "spreads", null));
        assertThat(jdbc.queryForObject("SELECT hints::text FROM bet_box_entries WHERE id = ?", String.class,
                outside.entryId())).isEqualTo("{\"mode\": \"spreads\"}");
        Scripted unknown = new Scripted(this::spread);
        service(unknown).read(jwt(member), table, "Celtics -3.5, 2 points",
                new BetBoxPipeline.Hints("MLB", null, null));
        assertThat(unknown.asked.getFirst().get("mode").criteria()).containsKeys("u2pick", "spreads", "jackblack");
    }

    @Test
    void aGameSetsItsLeagueAndIsntAskedAbout() throws Exception {
        seed("bbg");
        // A game sets its league and isn't asked about; Card games, a non-sports mode or an unknown game drop it.
        Scripted picked = new Scripted(this::spread);
        BetBoxService.Reading onGame = service(picked).read(jwt(member), table, "Celtics -3.5, 2 points",
                new BetBoxPipeline.Hints(null, null, gameId));
        assertThat(picked.asked.getFirst()).doesNotContainKey("game");
        assertThat(picked.asked.getFirst().get("mode").criteria()).doesNotContainKeys("jackblack", "predict_drive");
        assertThat(jdbc.queryForObject("SELECT hints::text FROM bet_box_entries WHERE id = ?", String.class,
                onGame.entryId())).isEqualTo("{\"game\": \"" + gameId + "\", \"league\": \"NBA\"}");
        for (BetBoxPipeline.Hints dropped : List.of(new BetBoxPipeline.Hints("CARD_GAMES", null, gameId),
                new BetBoxPipeline.Hints(null, "u2pick", gameId), new BetBoxPipeline.Hints(null, null, "NBA-0"))) {
            BetBoxService.Reading reading = service(new Scripted(this::spread)).read(jwt(member), table,
                    "Celtics -3.5, 2 points", dropped);
            assertThat(jdbc.queryForObject("SELECT hints::text FROM bet_box_entries WHERE id = ?", String.class,
                    reading.entryId())).doesNotContain("game");
        }
    }

    @Test
    void outsidersNoKeyAndTheLimitsAreRefusedBeforeAnyModelCall() throws Exception {
        seed("bbr");
        Scripted jev = new Scripted(this::spread);
        BetBoxService box = service(jev);
        assertThatThrownBy(() -> box.read(jwt(outsider), table, "Celtics -3.5", BetBoxPipeline.Hints.NONE))
                .isInstanceOfSatisfying(Refusal.class, refusal -> assertThat(refusal.status()).isEqualTo(404));

        Scripted off = new Scripted(this::spread);
        off.configured = false;
        assertThatThrownBy(() -> service(off).read(jwt(member), table, "Celtics -3.5", BetBoxPipeline.Hints.NONE))
                .isInstanceOfSatisfying(Refusal.class, refusal -> {
                    assertThat(refusal.status()).isEqualTo(503);
                    assertThat(refusal.code()).isEqualTo("bet_box_unavailable");
                });

        // Hosts-only betting: a member who can't propose can't type a bet either.
        jdbc.update("UPDATE tables SET hosts_only_bets = true WHERE id = ?", table);
        assertThatThrownBy(() -> box.read(jwt(member), table, "Celtics -3.5", BetBoxPipeline.Hints.NONE))
                .isInstanceOfSatisfying(Refusal.class, refusal -> assertThat(refusal.status()).isEqualTo(403));
        jdbc.update("UPDATE tables SET hosts_only_bets = false WHERE id = ?", table);
        assertThat(jev.asked).isEmpty();

        for (int i = 0; i < BetBoxService.PER_MINUTE; i++) {
            box.read(jwt(member), table, "Celtics -3.5, 2 points", BetBoxPipeline.Hints.NONE);
        }
        int asked = jev.asked.size();
        assertThatThrownBy(() -> box.read(jwt(member), table, "Celtics -3.5, 2 points", BetBoxPipeline.Hints.NONE))
                .isInstanceOfSatisfying(Refusal.class, refusal -> {
                    assertThat(refusal.status()).isEqualTo(429);
                    assertThat(refusal.retryAfterSeconds()).isBetween(1L, 60L);
                    assertThat(refusal.getMessage()).contains("Pick a mode below").contains("Try again in");
                });
        assertThat(jev.asked).hasSize(asked);
    }

    @Test
    void theServedEndpointsSayTypingIsOffWithoutAKeyAndAdminsReadMarkAndExportTheLog() throws Exception {
        seed("bbe");
        Cookie session = loginAs(prefix + "m");
        Csrf csrf = csrf();
        JsonNode info = json.readTree(mvc.perform(get("/bet-box").cookie(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(info.path("available").asBoolean()).isFalse();
        assertThat(info.path("maxChars").asInt()).isEqualTo(BetBoxPipeline.MAX_CHARS);
        assertThat(info.path("tips")).hasSize(5);
        assertThat(info.path("tips").get(1).asText()).contains("(1 point the first time)");

        JsonNode off = json.readTree(mvc.perform(write(post("/tables/" + table + "/bet-box"), session, csrf,
                "{\"message\":\"Celtics -3.5\"}")).andExpect(status().isServiceUnavailable()).andReturn()
                .getResponse().getContentAsString());
        assertThat(off.path("code").asText()).isEqualTo("bet_box_unavailable");
        mvc.perform(write(post("/tables/" + table + "/bet-box"), session, csrf, "{\"message\":3}"))
                .andExpect(status().isBadRequest());

        // A logged reading, through the admin log: listed (with no names), marked, exported, every read audited.
        BetBoxService.Reading reading = service(new Scripted(this::spread)).read(jwt(member), table,
                "Celtics -3.5, 2 points, mail me at someone@example.com", BetBoxPipeline.Hints.NONE);
        mvc.perform(write(post("/tables/" + table + "/bet-box/" + reading.entryId() + "/next-step"), session, csrf,
                "{\"step\":\"edited\"}")).andExpect(status().isNoContent());

        UUID admin = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'ADMIN', 'ACTIVE')", admin,
                prefix + "admin");
        Cookie adminSession = loginAs(prefix + "admin");
        mvc.perform(get("/admin/bet-box").cookie(session)).andExpect(status().isForbidden());
        JsonNode page = json.readTree(mvc.perform(get("/admin/bet-box").cookie(adminSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode entry = null;
        for (JsonNode item : page.path("items")) {
            if (item.path("id").asText().equals(reading.entryId().toString())) entry = item;
        }
        assertThat(entry).as("the newest entries come first").isNotNull();
        assertThat(OpenApiSchemas.load("BetBoxEntry").validate(entry)).isEmpty();
        assertThat(entry.path("message").asText()).doesNotContain("someone@example.com");
        assertThat(entry.path("nextStep").asText()).isEqualTo("edited");
        assertThat(entry.toString()).doesNotContain(member.toString()).doesNotContain(prefix + "m");

        Csrf adminCsrf = csrf();
        mvc.perform(write(put("/admin/bet-box/" + reading.entryId() + "/verdict"), adminSession, adminCsrf,
                "{\"verdict\":\"wrong\"}")).andExpect(status().isNoContent());
        mvc.perform(write(put("/admin/bet-box/" + reading.entryId() + "/verdict"), adminSession, adminCsrf,
                "{\"verdict\":\"meh\"}")).andExpect(status().isBadRequest());
        mvc.perform(write(put("/admin/bet-box/" + UUID.randomUUID() + "/verdict"), adminSession, adminCsrf,
                "{\"verdict\":\"good\"}")).andExpect(status().isNotFound());
        JsonNode wrong = json.readTree(mvc.perform(get("/admin/bet-box").param("verdict", "wrong")
                .cookie(adminSession)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(wrong.path("items").findValuesAsText("verdict")).containsOnly("wrong");

        JsonNode exported = json.readTree(mvc.perform(get("/admin/bet-box/export").cookie(adminSession))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode row = null;
        for (JsonNode item : exported) {
            if (item.path("id").asText().equals("log-" + reading.entryId().toString().substring(0, 8))) row = item;
        }
        assertThat(row).isNotNull();
        assertThat(row.path("expect").size()).as("a wrong row leaves the expectation to fill in").isZero();
        assertThat(row.path("got").path("landing").asText()).isEqualTo("preview");
        assertThat(row.path("got").path("proposal").path("modeId").asText()).isEqualTo("spreads");

        assertThat(jdbc.queryForList("SELECT action FROM admin_audit_log WHERE admin_id = ? ORDER BY created_at",
                String.class, admin)).containsExactly("view_bet_box", "view_bet_box", "export_bet_box");
    }
}
