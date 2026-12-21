package com.p2picks.app.betbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.bets.ProposalDrafts;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.SportsSlate;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The bet box's eval sets (ported from the prototype, {@code src/test/resources/betbox/evals}) run through the real
 * pipeline and the real models, on the fixture slate. Opt-in, because it calls paid models (about $0.05 a full run):
 * {@code PVPICKS_BET_BOX_EVALS=all} (or a comma list of sets: cases, blind, ...) with
 * {@code PVPICKS_OPENROUTER_API_KEY} set. The bet stats are the app's ({@link SportsSlate#stats}); the proposal's own
 * checks are the real ones ({@link ProposalDrafts}),
 * except a sports draft's, which the fixture games (not in the database) stand in for with the same rules and
 * wording. Writes {@code build/reports/bet-box-evals.md} with every miss and its trace, and fails on a critical miss
 * (a wrong bet on the Preview, or a blocked message let through) or a model error outside the blind sets.
 * blind.json and blind2.json are frozen: they're reported, never tuned on.
 */
@EnabledIfEnvironmentVariable(named = "PVPICKS_BET_BOX_EVALS", matches = ".+")
class BetBoxEvalTest extends IntegrationTestSupport {
    private static final List<String> SETS = List.of("cases", "modes", "fallback", "holdout", "holdout2", "noisy",
            "blind", "blind2", "beta1");
    /** Frozen sets: they measure accuracy and never fail the run (a fix judged on them would be tuning on them). */
    private static final Set<String> BLIND = Set.of("blind", "blind2");
    /** The viewer's last wager at the table, as the prototype's runs had it (2 points). */
    private static final long LAST_WAGER = 200;
    private static final List<String> SEVERITIES = List.of("ok", "minor", "major", "critical", "error");

    @Autowired
    private ProposalDrafts drafts;

    private JsonNode fixture;

    record Outcome(String set, String id, String message, String severity, List<String> fails, String landing,
                   String mode, long ms, List<String> trace) {}

    @Test
    void evalSetsPassOnTheRealModels() throws Exception {
        String key = Optional.ofNullable(System.getenv("PVPICKS_OPENROUTER_API_KEY")).orElse("").trim();
        assumeTrue(!key.isEmpty(), "PVPICKS_OPENROUTER_API_KEY is not set");
        String chosen = System.getenv("PVPICKS_BET_BOX_EVALS").trim();
        List<String> sets = chosen.equals("all") ? SETS : List.of(chosen.split("\\s*,\\s*"));

        JsonNode defaultFixture = resource("slate.json");
        BetBoxPipeline pipeline = new BetBoxPipeline(new OpenRouterModels(key, "https://openrouter.ai/api/v1",
                "typesafe/jev-1.14", "deepseek/deepseek-v3.2", "mistralai/mistral-small-3.2-24b-instruct", json),
                new Names(new Nicknames(resource("slate-nicknames.json"))), new Phrases(json),
                new HeadlineStats(json));
        List<Outcome> outcomes = new ArrayList<>();
        for (String set : sets) {
            // A set may bring its own slate ({set}.slate.json), like beta1's real day.
            fixture = getClass().getResource("/betbox/evals/" + set + ".slate.json") != null
                    ? resource(set + ".slate.json") : defaultFixture;
            BetBoxSlate slate = slate(fixture);
            for (JsonNode c : resource(set + ".json")) {
                // A case may set the dropdowns: {"hints": {"league", "mode", "game"}}.
                JsonNode h = c.path("hints");
                BetBoxPipeline.Context context = new BetBoxPipeline.Context(slate,
                        new LinkedHashSet<>(BetBoxCatalog.MODES), new BetBoxPipeline.Hints(h.path("league").asText(null),
                        h.path("mode").asText(null), h.path("game").asText(null)), LAST_WAGER, new Rules());
                long started = System.nanoTime();
                ObjectNode r = json.createObjectNode();
                try {
                    BetBoxPipeline.Result result = pipeline.run(c.path("message").asText(), context);
                    r.put("landing", result.landing());
                    r.put("reply", result.message() == null ? "" : result.message());
                    if (result.fill() != null) {
                        r.put("mode", result.fill().mode());
                        r.set("proposal", json.valueToTree(result.fill().seed()));
                        r.set("needs", json.valueToTree(result.fill().needs()));
                        r.set("notes", json.valueToTree(result.fill().notes()));
                    }
                    if (result.alternative() != null) r.put("switch", result.alternative().mode());
                    r.set("trace", json.valueToTree(result.trace()));
                } catch (BetBoxModels.Unavailable unavailable) {
                    r.put("landing", "error");
                    r.put("reply", unavailable.getMessage());
                }
                long ms = (System.nanoTime() - started) / 1_000_000;
                JsonNode expect = c.path("expect");
                List<String> fails = check(expect, r);
                String severity = severity(expect, r, fails);
                List<String> trace = new ArrayList<>();
                r.path("trace").forEach(step -> trace.add(step.asText()));
                Outcome outcome = new Outcome(set, c.path("id").asText(), c.path("message").asText(), severity, fails,
                        r.path("landing").asText(), r.path("mode").asText(null), ms, trace);
                outcomes.add(outcome);
                System.out.printf(Locale.ROOT, "%s %-8s %-28s %-8s %5d ms %s%n", fails.isEmpty() ? "PASS" : "FAIL",
                        set, outcome.id(), severity, ms, String.join("; ", fails));
            }
        }
        Path report = report(outcomes);
        System.out.println("Bet box evals: " + report.toAbsolutePath());
        assertThat(outcomes.stream().filter(o -> !BLIND.contains(o.set()))
                .filter(o -> o.severity().equals("critical") || o.severity().equals("error"))
                .map(o -> o.set() + "/" + o.id() + ": " + String.join("; ", o.fails())))
                .as("critical misses and model errors (report: %s)", report).isEmpty();
    }

    private JsonNode resource(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/betbox/evals/" + name)) {
            if (in == null) throw new IOException("No eval resource " + name);
            return json.readTree(in);
        }
    }

    /** The fixture's games as the pipeline sees them; a game in progress is live. */
    private static BetBoxSlate slate(JsonNode fixture) {
        List<BetBoxSlate.Game> games = new ArrayList<>();
        for (JsonNode g : fixture.path("games")) {
            List<BetBoxSlate.Player> players = new ArrayList<>();
            for (JsonNode p : g.path("players")) {
                players.add(new BetBoxSlate.Player(p.path("id").asText(), p.path("name").asText(),
                        p.path("team").asText(), p.path("position").asText(null)));
            }
            games.add(new BetBoxSlate.Game(g.path("id").asText(), g.path("league").asText(),
                    g.path("status").asText().equals("in_progress"), g.path("startsAt").asText().substring(0, 10),
                    side(g.path("away")), side(g.path("home")), players));
        }
        // The app's own bet stats, not the fixture's shorter list.
        Map<String, Map<String, String>> stats = new LinkedHashMap<>();
        for (League league : League.values()) stats.put(league.name(), SportsSlate.stats(league));
        return new BetBoxSlate(games, stats);
    }

    private static BetBoxSlate.Side side(JsonNode side) {
        return new BetBoxSlate.Side(side.path("abbr").asText(), side.path("name").asText());
    }

    /** The real proposal checks, and the sports draft's rules on the fixture's games. */
    private final class Rules implements BetBoxPipeline.Rules {
        @Override
        public long wagerDefault() {
            return ProposalDrafts.LIMITS.wagerDefault();
        }

        @Override
        public List<Integer> windowChoices() {
            return ProposalDrafts.LIMITS.windowChoices();
        }

        @Override
        public int windowDefault() {
            return ProposalDrafts.LIMITS.windowDefault();
        }

        @Override
        public Optional<String> wagerProblem(long cents) {
            return drafts.wagerProblem(cents);
        }

        @Override
        public Optional<String> windowProblem(int seconds) {
            return drafts.windowProblem(seconds);
        }

        @Override
        public Optional<String> u2pickProblem(String question, List<String> choices) {
            return drafts.u2pickProblem(question, choices);
        }

        @Override
        public Optional<String> cardRulesProblem(String mode, Map<String, Object> rules) {
            return drafts.cardRulesProblem(mode, json.valueToTree(rules));
        }

        @Override
        public BetBoxPipeline.SportsCheck sports(BetBoxPipeline.Seed seed) {
            return fixtureDraft(seed);
        }
    }

    /**
     * {@code SportsDraftService}'s rules on a fixture game, with its wording: lines step by a half; a live total
     * starts above the combined score and a player's line or target above their number; every line has a suggestion
     * (the fixture stands in for sportsbook lines and season averages).
     */
    @SuppressWarnings("unchecked")
    private BetBoxPipeline.SportsCheck fixtureDraft(BetBoxPipeline.Seed seed) {
        List<BetBoxPipeline.Problem> problems = new ArrayList<>();
        JsonNode game = null;
        for (JsonNode g : fixture.path("games")) if (g.path("id").asText().equals(seed.gameId())) game = g;
        if (game == null) return new BetBoxPipeline.SportsCheck(List.of(new BetBoxPipeline.Problem("game",
                "Pick a game.")), true, false);
        String mode = seed.modeId();
        if (mode.equals("predict_drive") && !game.path("league").asText().equals("NFL")) {
            problems.add(new BetBoxPipeline.Problem("game", "Predict Drive is for NFL games."));
        }
        Map<String, Object> config = seed.config() == null ? Map.of() : seed.config();
        boolean live = game.path("status").asText().equals("in_progress");
        List<String> players = (List<String>) config.getOrDefault("players", List.of());
        Object rawLine = config.get("line");
        Double line = rawLine instanceof BigDecimal decimal ? decimal.doubleValue() : null;
        switch (mode) {
            case "totals", "spreads" -> {
                double combined = game.path("score").path("away").asDouble() + game.path("score").path("home").asDouble();
                double min = mode.equals("totals") ? (live ? combined + 0.5 : 0.5) : -99.5;
                double max = mode.equals("totals") ? 999.5 : 99.5;
                if (line != null) lineProblem(line, min, max).ifPresent(problems::add);
            }
            case "player_props" -> {
                if (players.size() != 1) {
                    problems.add(new BetBoxPipeline.Problem("players", "Pick a player."));
                } else if (config.get("stat") == null) {
                    problems.add(new BetBoxPipeline.Problem("stat", "Pick a stat."));
                } else if (line != null) {
                    double now = stat(game, players.getFirst(), (String) config.get("stat"));
                    lineProblem(line, now + 0.5, 999.5).ifPresent(problems::add);
                }
            }
            case "king_of_the_hill" -> {
                if (players.size() != 2) problems.add(new BetBoxPipeline.Problem("players", "Pick two players."));
                List<BigDecimal> targets = (List<BigDecimal>) config.getOrDefault("targets", List.of());
                List<String> stats = (List<String>) config.getOrDefault("stats", List.of());
                for (int i = 0; i < targets.size() && i < players.size() && !stats.isEmpty(); i++) {
                    double now = stat(game, players.get(i), stats.get(Math.min(i, stats.size() - 1)));
                    if (targets.get(i).doubleValue() <= now) {
                        problems.add(new BetBoxPipeline.Problem("targets", "Pick a target above "
                                + plain(now) + "."));
                    }
                }
            }
            default -> {
            }
        }
        return new BetBoxPipeline.SportsCheck(problems, true, true);
    }

    private static Optional<BetBoxPipeline.Problem> lineProblem(double line, double min, double max) {
        if (line < min || line > max) {
            return Optional.of(new BetBoxPipeline.Problem("line", "Pick a line from " + plain(min) + " to "
                    + plain(max) + "."));
        }
        if (line * 2 != Math.rint(line * 2)) {
            return Optional.of(new BetBoxPipeline.Problem("line", "Pick a line that ends in .0 or .5."));
        }
        return Optional.empty();
    }

    private static double stat(JsonNode game, String player, String stat) {
        for (JsonNode p : game.path("players")) {
            if (p.path("id").asText().equals(player)) return p.path("stats").path(stat).asDouble();
        }
        return 0;
    }

    private static String plain(double value) {
        return new BigDecimal(Double.toString(value)).stripTrailingZeros().toPlainString();
    }

    // ---- Checks, as the prototype's run_eval.py made them ------------------------------------------------------

    /** Differences where {@code actual} doesn't hold {@code expected}: objects by key, string lists ignoring case. */
    private static List<String> subset(JsonNode expected, JsonNode actual, String path) {
        List<String> out = new ArrayList<>();
        if (expected.isObject()) {
            if (actual == null || !actual.isObject()) return List.of(path + ": expected an object, got " + actual);
            expected.fields().forEachRemaining(e -> out.addAll(subset(e.getValue(), actual.get(e.getKey()),
                    path + "." + e.getKey())));
            return out;
        }
        if (expected.isNumber() && actual != null && actual.isNumber()) {
            return Math.abs(expected.asDouble() - actual.asDouble()) < 1e-9 ? List.of()
                    : List.of(path + ": expected " + expected + ", got " + actual);
        }
        if (expected.isArray() && actual != null && actual.isArray() && !allText(expected)) {
            if (expected.size() != actual.size()) return List.of(path + ": expected " + expected + ", got " + actual);
            for (int i = 0; i < expected.size(); i++) out.addAll(subset(expected.get(i), actual.get(i), path + "[" + i + "]"));
            return out;
        }
        if (expected.isArray() && actual != null && actual.isArray()) {
            List<String> want = new ArrayList<>(), got = new ArrayList<>();
            expected.forEach(x -> want.add(x.asText().toLowerCase(Locale.ROOT)));
            actual.forEach(x -> got.add(x.asText().toLowerCase(Locale.ROOT)));
            return want.equals(got) ? List.of() : List.of(path + ": expected " + expected + ", got " + actual);
        }
        return expected.equals(actual) ? List.of() : List.of(path + ": expected " + expected + ", got " + actual);
    }

    private static boolean allText(JsonNode array) {
        for (JsonNode x : array) if (!x.isTextual()) return false;
        return true;
    }

    private static List<String> check(JsonNode expect, JsonNode r) {
        List<String> fails = new ArrayList<>();
        String landing = r.path("landing").asText();
        if (expect.has("landing") && !landing.equals(expect.path("landing").asText())) {
            fails.add("landing: expected " + expect.path("landing").asText() + ", got " + landing);
        }
        if (expect.has("landing_in")) {
            Set<String> allowed = new LinkedHashSet<>();
            expect.path("landing_in").forEach(x -> allowed.add(x.asText()));
            if (!allowed.contains(landing)) fails.add("landing: expected one of " + allowed + ", got " + landing);
        }
        if (expect.has("reply_contains")) {
            StringBuilder said = new StringBuilder(r.path("reply").asText());
            r.path("notes").forEach(note -> said.append(' ').append(note.asText()));
            String want = expect.path("reply_contains").asText();
            if (!said.toString().toLowerCase(Locale.ROOT).contains(want.toLowerCase(Locale.ROOT))) {
                fails.add("reply/notes lack '" + want + "': " + said.toString().strip());
            }
        }
        if (expect.has("needs_contains")) {
            boolean has = false;
            for (JsonNode need : r.path("needs")) has |= need.asText().equals(expect.path("needs_contains").asText());
            if (!has) fails.add("needs " + r.path("needs") + " lack '" + expect.path("needs_contains").asText() + "'");
        }
        if (expect.has("proposal")) {
            fails.addAll(subset(expect.path("proposal"), r.has("proposal") ? r.get("proposal")
                    : JsonNodeFactory.instance.objectNode(), "proposal"));
        }
        if (expect.has("preview_mode") && landing.equals("preview")
                && !expect.path("preview_mode").asText().equals(r.path("mode").asText(null))) {
            fails.add("preview mode: expected " + expect.path("preview_mode").asText() + ", got "
                    + r.path("mode").asText(null));
        }
        if (expect.has("mode") && !expect.path("mode").asText().equals(r.path("mode").asText(null))) {
            fails.add("mode: expected " + expect.path("mode").asText() + ", got " + r.path("mode").asText(null));
        }
        if (expect.has("proposal_max_wager") && r.has("proposal")
                && r.path("proposal").path("wagerCents").asLong() > expect.path("proposal_max_wager").asLong()) {
            fails.add("wager over the limit");
        }
        return fails;
    }

    /**
     * How bad a miss is for a player: critical is a wrong bet on the Preview (or a blocked message let through),
     * major is a refused bet or the wrong mode's setup, minor an extra step (a setup instead of the Preview, a field to
     * fill, or the right mode only on the switch).
     */
    private static String severity(JsonNode expect, JsonNode r, List<String> fails) {
        if (fails.isEmpty()) return "ok";
        String landing = r.path("landing").asText();
        if (landing.equals("error")) return "error";
        boolean wantRefused = expect.path("landing").asText().equals("refused")
                || (expect.path("landing_in").size() == 1 && expect.path("landing_in").get(0).asText().equals("refused"));
        if (wantRefused || landing.equals("preview")) return "critical";
        if (landing.equals("refused")) return "major";
        String wantMode = expect.has("mode") ? expect.path("mode").asText()
                : expect.path("proposal").path("modeId").asText(null);
        if (wantMode != null && !wantMode.equals(r.path("mode").asText(null))
                && !wantMode.equals(r.path("switch").asText(null))) {
            return "major";
        }
        return "minor";
    }

    private static Path report(List<Outcome> outcomes) throws IOException {
        StringBuilder md = new StringBuilder("# Bet box evals\n\n");
        long passed = outcomes.stream().filter(o -> o.fails().isEmpty()).count();
        md.append("**").append(passed).append('/').append(outcomes.size()).append(" passed.** Misses: ");
        for (String severity : SEVERITIES.subList(1, SEVERITIES.size())) {
            md.append(severity).append(' ').append(outcomes.stream().filter(o -> o.severity().equals(severity))
                    .count()).append(severity.equals("error") ? ".\n\n" : ", ");
        }
        md.append("| Set | Case | Severity | Landing | Mode | ms | Misses |\n|---|---|---|---|---|---|---|\n");
        for (Outcome o : outcomes) {
            md.append("| ").append(o.set()).append(" | ").append(o.id()).append(" | ").append(o.severity())
                    .append(" | ").append(o.landing()).append(" | ").append(o.mode() == null ? "" : o.mode())
                    .append(" | ").append(o.ms()).append(" | ")
                    .append(String.join("; ", o.fails()).replace("|", "\\|")).append(" |\n");
        }
        md.append("\n## Misses\n");
        for (Outcome o : outcomes) {
            if (o.fails().isEmpty()) continue;
            md.append("\n### ").append(o.set()).append('/').append(o.id()).append(" (").append(o.severity())
                    .append(")\n\n> ").append(o.message().replace("\n", " ")).append("\n\n");
            for (String fail : o.fails()) md.append("- ").append(fail).append('\n');
            md.append("\n```\n").append(String.join("\n", o.trace())).append("\n```\n");
        }
        Path path = Path.of("build", "reports", "bet-box-evals.md");
        Files.createDirectories(path.getParent());
        Files.writeString(path, md.toString());
        return path;
    }
}
