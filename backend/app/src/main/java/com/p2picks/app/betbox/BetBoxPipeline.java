package com.p2picks.app.betbox;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One typed bet in, one landing out. Built around the owner's principles (2026-12-20, "Bet box principles"); each lives
 * in one place:
 *
 * <ol>
 *   <li>Code reads first ({@link BetBoxReading}): the slate players and teams named, the phrases said
 *       ({@link Phrases}), the numbers.</li>
 *   <li>When code read every word, it decides alone, with no model call ({@link #byCode}): the phrases' mode, else
 *       the dropdown's, else a name typed alone (a player is a prop on their headline stat, a team the moneyline, a
 *       game its total).</li>
 *   <li>Otherwise Jev, one request: the input guard, the mode, and the game. A message naming the slate or sent with
 *       a dropdown set is a bet attempt: off-topic can't refuse it. The words beat the dropdowns, and a mode the
 *       phrases fix beats Jev's pick (a tracked mode beats a custom question).</li>
 *   <li>Each field takes the first source with a value, in one order: the words, the dropdowns, the game's state,
 *       code's defaults, the last wager ({@link #resolve}). A guess carries a note to the Preview; a field with no
 *       value opens the setup with {@code needs}. Then the real checks ({@link Rules}).</li>
 * </ol>
 *
 * <p>No follow-up questions, ever: the form is the question (owner decision, 2026-12-18).
 */
final class BetBoxPipeline {
    static final int MAX_CHARS = 1000;
    static final double MODE_MIN = 0.50;
    static final double MODE_MARGIN = 0.25;
    static final double GAME_MIN = 0.60;
    static final double GAME_LEAD_MIN = 0.35;
    static final double GAME_LEAD = 2.0;
    static final double OFF_TOPIC_MIN = 0.60;
    static final double FIELD_MIN = 0.50;
    /** Players per team shown in the routing prompt besides those the message names. */
    static final int PROMPT_PLAYERS_PER_TEAM = 3;
    static final Set<String> GUARD_BLOCKS = Set.of("off_topic", "prompt_injection", "abusive");
    static final String NO_FIT_NOTE = "No mode covers this, so it's a custom question.";
    static final String MONEYLINE_NOTE = "Assumed the moneyline: a 0-point spread, so a tie washes.";
    static final String TOTAL_NOTE = "Assumed the game's total.";
    static final Map<String, String> REFUSALS = Map.of(
            "off_topic", "Type a bet or card game for your table, like \"over 220.5 in the Lakers game, 2 points\".",
            "prompt_injection", "Type the bet or card game you'd like to set up.",
            "abusive", "That can't be set up here. Type the bet or card game you'd like.");

    /** The proposal's own rules, as {@code bets.ProposalDrafts} answers them. */
    interface Rules {
        long wagerDefault();

        List<Integer> windowChoices();

        int windowDefault();

        Optional<String> wagerProblem(long cents);

        Optional<String> windowProblem(int seconds);

        Optional<String> u2pickProblem(String question, List<String> choices);

        Optional<String> cardRulesProblem(String mode, Map<String, Object> rules);

        /** The sports draft's problems (field, message) and whether a line or target was suggested. */
        SportsCheck sports(Seed seed);
    }

    record Problem(String field, String message) {}

    /** {@code suggested}: a line or target was suggested; {@code fromLines}: from sportsbook lines. */
    record SportsCheck(List<Problem> problems, boolean suggested, boolean fromLines) {}

    /** The player's dropdowns above the box; null is "any". {@code game}: a game id on the slate (sports bets). */
    record Hints(String league, String mode, String game) {
        static final Hints NONE = new Hints(null, null, null);

        boolean any() {
            return league != null || mode != null || game != null;
        }
    }

    /** Everything one message is read against. {@code modes}: the modes the table offers this player now. */
    record Context(BetBoxSlate slate, Set<String> modes, Hints hints, Long lastWagerCents, Rules rules) {}

    /**
     * The terms that fill the propose form, shaped like a proposal ({@code POST /tables/{id}/bets}); any field may
     * be missing on a setup landing. {@code config}: a sports bet's line, stat, players, targets and stats.
     * {@code rules}: a card game's settings.
     */
    record Seed(String modeId, String gameId, Boolean includesOvertime, Map<String, Object> config, String question,
                List<String> choices, String settledBy, Long wagerCents, Integer durationSec,
                Map<String, Object> rules) {}

    /** One mode filled in: where it lands, its terms, the fields to look at, and the notes shown as toasts. */
    record Fill(String mode, String landing, Seed seed, List<String> needs, List<String> notes) {}

    /** The landing: {@code preview}, {@code setup}, {@code custom} or {@code refused} (with {@code message}). */
    record Result(String landing, String message, Fill fill, Fill alternative, List<String> trace) {
        static Result refused(String message, List<String> trace) {
            return new Result("refused", message, null, null, trace);
        }
    }

    private final BetBoxModels models;
    private final Names names;
    private final Phrases phrases;
    private final HeadlineStats headlines;
    private final ExecutorService parallel = Executors.newVirtualThreadPerTaskExecutor();

    BetBoxPipeline(BetBoxModels models, Names names, Phrases phrases, HeadlineStats headlines) {
        this.models = models;
        this.names = names;
        this.phrases = phrases;
        this.headlines = headlines;
    }

    Result run(String raw, Context context) throws BetBoxModels.Unavailable {
        List<String> trace = new ArrayList<>();
        String message = raw == null ? "" : raw.strip();
        if (message.isEmpty()) return Result.refused("Type the bet or card game you'd like to set up.", trace);
        if (message.length() > MAX_CHARS) {
            return Result.refused(String.format(java.util.Locale.ROOT, "That message is %,d characters; the limit is "
                    + "%,d. Type just the bet, like \"Warriors Nuggets over 226.5, 2 points\".", message.length(),
                    MAX_CHARS), trace);
        }
        Hints hints = context.hints();
        // The modes come already cut to the hinted league (BetBoxService); a sports league also cuts the games.
        BetBoxSlate slate = context.slate().onlyLeague(hints.league());
        Set<String> modes = new LinkedHashSet<>(context.modes());
        if (modes.isEmpty()) return Result.refused("No bet can be set up here right now.", trace);
        String state = "User: " + message;

        // 1. Code reads the message: the slate names, phrases and numbers in it.
        BetBoxReading reading = BetBoxReading.read(message, slate, names, phrases);
        trace.add("read (code): " + reading.summary());

        // 2. Every word read: code decides alone. Names, phrases and filler can't be off-topic, an injection or abuse.
        if (reading.allRead()) {
            Optional<Route> byCode = byCode(reading, hints, slate, modes, trace);
            if (byCode.isPresent()) {
                Route route = byCode.get();
                trace.add("route (code): " + route.mode() + ", from " + route.why());
                Filler filler = new Filler(message, state, context, slate, route.game(), reading, false, false, trace);
                Fill fill = filler.fill(route.mode(), false, route);
                return new Result(fill.landing(), null, fill, null, trace);
            }
        }

        // 3. The model: guard, route and game pick in one request.
        Map<String, BetBoxModels.Question> asked = new LinkedHashMap<>();
        asked.put("intent", BetBoxModels.Question.choice("Classify the user's message.", BetBoxCatalog.INTENT));
        Map<String, String> modeCriteria = new LinkedHashMap<>();
        for (String mode : BetBoxCatalog.MODES) {
            if (modes.contains(mode)) modeCriteria.put(mode, BetBoxCatalog.CRITERIA.get(mode));
        }
        boolean anySports = modes.stream().anyMatch(BetBoxCatalog.SPORTS::contains);
        if (anySports && modes.contains("u2pick") && !slate.games().isEmpty()) {
            modeCriteria.put(BetBoxCatalog.NO_FIT, BetBoxCatalog.NO_FIT_CRITERIA);
        }
        asked.put("mode", BetBoxModels.Question.choice("Which kind of bet or game does the user want to set up? "
                + "Sports modes only cover these games: " + slateLine(slate, message)
                + ". Anything else is a custom question (u2pick).", modeCriteria));
        Map<String, String> gameCriteria = gameCriteria(slate, message);
        BetBoxSlate.Game named = reading.game(slate);
        // A game the words or the dropdown give isn't asked about.
        if (anySports && !slate.games().isEmpty() && named == null && hints.game() == null) {
            asked.put("game", BetBoxModels.Question.choice("Which game is the user's bet about? Team names, cities, "
                    + "nicknames or players count.", gameCriteria));
        }
        Map<String, BetBoxModels.Answer> first = models.decide(state, asked);
        BetBoxModels.Answer intent = first.getOrDefault("intent", BetBoxModels.Answer.NONE);
        BetBoxModels.Answer route = first.getOrDefault("mode", BetBoxModels.Answer.NONE);
        BetBoxModels.Answer gameAnswer = first.getOrDefault("game", BetBoxModels.Answer.NONE);
        trace.add("guard + route + game (jev): intent=" + intent.choice() + " mode=" + route.choice() + " "
                + pct(route.p(route.choice())) + " game=" + gameAnswer.choice() + " " + pct(gameAnswer.p(gameAnswer.choice())));

        // 4. The guard. A message naming the slate, or sent with a dropdown set, is a bet attempt: only an injection
        //    or abuse refuses it. Anything else is refused as off-topic only when the model is fairly sure.
        String kind = intent.choice();
        boolean attempt = reading.namesTheSlate() || hints.any();
        boolean blocked = intent.refused() || ("off_topic".equals(kind)
                ? !attempt && intent.p(kind) >= OFF_TOPIC_MIN
                : kind != null && GUARD_BLOCKS.contains(kind));
        if (blocked) {
            String why = kind != null && GUARD_BLOCKS.contains(kind) ? kind : "off_topic";
            trace.add("input guard: blocked " + why);
            return Result.refused(REFUSALS.get(why), trace);
        }

        // 5. The game: the words, then the dropdown, then the model's pick.
        String game;
        if (named != null) {
            game = named.id();
            trace.add("game: " + game + " (named)");
        } else if (hints.game() != null) {
            game = hints.game();
            trace.add("game: " + game + " (chosen in the dropdown)");
        } else {
            game = pickGame(gameAnswer, gameCriteria, message, slate, trace);
        }
        Filler filler = new Filler(message, state, context, slate, game, reading, true,
                named == null && hints.game() == null, trace);

        // 6. Route. "No mode fits" and a custom question both open U2Pick, so they count as one.
        Map<String, Double> grouped = new LinkedHashMap<>();
        for (String mode : modes) if (!mode.equals("u2pick")) grouped.put(mode, route.p(mode));
        // With U2Pick off at the table, "no mode fits" has nowhere to open, so it doesn't count.
        if (modes.contains("u2pick")) grouped.put("u2pick", route.p("u2pick") + route.p(BetBoxCatalog.NO_FIT));
        // Player modes need a player. With none named and no confident player-mode pick, they drop out.
        double playerP = BetBoxCatalog.PLAYER_MODES.stream().mapToDouble(mode -> grouped.getOrDefault(mode, 0.0)).sum();
        List<Double> ordered = grouped.values().stream().sorted(Comparator.reverseOrder()).toList();
        String top = top(grouped);
        double topP = ordered.isEmpty() ? 0 : ordered.get(0);
        double secondP = ordered.size() > 1 ? ordered.get(1) : 0;
        boolean confidentPlayerPick = top != null && BetBoxCatalog.PLAYER_MODES.contains(top) && topP >= MODE_MIN
                && topP - secondP >= MODE_MARGIN;
        if (playerP > 0 && !confidentPlayerPick && !names.namesAPlayer(message, slate.games())) {
            rescaleWithout(grouped, BetBoxCatalog.PLAYER_MODES);
            trace.add("player check: no player named, player modes dropped");
        }
        if (grouped.getOrDefault("totals", 0.0) > 0 && grouped.containsKey("spreads")
                && BetBoxText.spreadWordsOnly(message)) {
            grouped.merge("spreads", grouped.get("totals"), Double::sum);
            grouped.put("totals", 0.0);
            trace.add("spread words: totals counts as spread");
        }
        List<Map.Entry<String, Double>> ranked = grouped.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()).toList();
        if (ranked.isEmpty()) return Result.refused("No bet can be set up here right now.", trace);
        String best = ranked.get(0).getKey();
        double bestP = ranked.get(0).getValue();
        double runnerUp = ranked.size() > 1 ? ranked.get(1).getValue() : 0;
        boolean confident = bestP >= MODE_MIN && bestP - runnerUp >= MODE_MARGIN;
        // A mode the phrases fix (with its player or game named) beats the model's pick: code knows what the words
        // mean, and a tracked mode beats a custom question.
        String phrased = phraseMode(reading, modes, slate.game(game));

        // The words beat the dropdown: a phrase's mode, or a confident pick of another tracked mode.
        if (hints.mode() != null && modes.contains(hints.mode())) {
            String words = phrased != null ? phrased : confident && !best.equals("u2pick") ? best : null;
            String mode = words != null ? words : hints.mode();
            trace.add("route: " + mode + (mode.equals(hints.mode()) ? " (chosen in the dropdown)"
                    : " (the words, over the dropdown's " + hints.mode() + ")"));
            Fill fill = filler.fill(mode, false, Route.NONE);
            return new Result(fill.landing(), null, fill, null, trace);
        }
        if (phrased != null) {
            trace.add("route: " + phrased + " (the phrases" + (phrased.equals(best) ? ")" : ", over " + best + " "
                    + pct(bestP) + ")"));
            Fill fill = filler.fill(phrased, false, Route.NONE);
            return new Result(fill.landing(), null, fill, null, trace);
        }
        if (confident) {
            boolean noFit = noFit(best, route, modes);
            trace.add("route: " + best + (noFit ? " (no mode fits: custom question)" : ""));
            Fill fill = filler.fill(best, noFit, Route.NONE);
            return new Result(fill.landing(), null, fill, null, trace);
        }

        // Unsure between two modes: fill both in parallel; the setup opens on the likelier with a switch to the other.
        trace.add("route: unsure (" + best + " " + pct(bestP) + ", runner-up " + pct(runnerUp) + "): setup with a switch");
        if (ranked.size() < 2 || runnerUp <= 0) {
            Fill only = asSetup(filler.fill(best, noFit(best, route, modes), Route.NONE));
            return new Result(only.landing(), null, only, null, trace);
        }
        String second = ranked.get(1).getKey();
        // Each writes its own trace, joined in order afterwards: they run at the same time.
        List<String> mainTrace = new ArrayList<>();
        List<String> alternativeTrace = new ArrayList<>();
        CompletableFuture<Fill> main = CompletableFuture.supplyAsync(
                () -> unchecked(() -> filler.tracingTo(mainTrace).fill(best, noFit(best, route, modes), Route.NONE)), parallel);
        CompletableFuture<Fill> alternative = CompletableFuture.supplyAsync(
                () -> unchecked(() -> filler.tracingTo(alternativeTrace).fill(second, noFit(second, route, modes),
                        Route.NONE)), parallel);
        try {
            Fill mainFill = asSetup(main.join());
            Fill alternativeFill = asSetup(alternative.join());
            trace.addAll(mainTrace);
            trace.addAll(alternativeTrace);
            return new Result(mainFill.landing(), null, mainFill, alternativeFill, trace);
        } catch (CompletionException failed) {
            if (failed.getCause() instanceof UncheckedUnavailable unavailable) throw unavailable.cause;
            throw failed;
        }
    }

    /**
     * A route code decided: the mode, its game, why, and what it assumed (a line, and a note per guess). Precedence:
     * the words, then the dropdowns, then the game's state, then code's defaults (owner decision, 2026-12-20).
     */
    record Route(String mode, String game, String why, BigDecimal line, List<String> notes) {
        static final Route NONE = new Route(null, null, null, null, List.of());
    }

    /** Code's route for a message it read in full, or empty to let the model read it. */
    private Optional<Route> byCode(BetBoxReading reading, Hints hints, BetBoxSlate slate, Set<String> modes,
            List<String> trace) {
        BetBoxSlate.Game game = reading.game(slate);
        if (game == null && hints.game() != null) game = slate.game(hints.game());
        // The game's state: the only game on.
        if (game == null && slate.games().size() == 1) game = slate.games().getFirst();
        String gameId = game == null ? null : game.id();
        // The words: the first mode the phrases agree on whose player or game is named.
        List<String> phrased = reading.modes();
        for (String mode : phrased) {
            if (fits(mode, reading, modes, game)) return Optional.of(new Route(mode, gameId, "the phrases", null, List.of()));
        }
        if (!phrased.isEmpty()) {
            trace.add("route (code): the phrases' modes " + phrased + " don't fit what's named");
            return Optional.empty();
        }
        // The dropdown.
        if (hints.mode() != null && modes.contains(hints.mode())) {
            return Optional.of(new Route(hints.mode(), gameId, "the dropdown", null, List.of()));
        }
        if (game == null) return Optional.empty();
        // Code's defaults for a name typed alone: a player is a prop, a team the moneyline, a game its total.
        List<BetBoxSlate.Player> players = reading.playersIn(game);
        if (players.size() == 1 && reading.players().size() == 1 && modes.contains("player_props")) {
            return Optional.of(new Route("player_props", gameId, "a player named alone", null, List.of()));
        }
        if (reading.players().isEmpty() && reading.teamsIn(game) == 1 && modes.contains("spreads")) {
            return Optional.of(new Route("spreads", gameId, "a team named alone", BigDecimal.ZERO,
                    List.of(MONEYLINE_NOTE)));
        }
        if (reading.players().isEmpty() && reading.teamsIn(game) == 2 && modes.contains("totals")) {
            return Optional.of(new Route("totals", gameId, "a game named alone", null, List.of(TOTAL_NOTE)));
        }
        return Optional.empty();
    }

    /**
     * The mode the phrases fix, when the table offers it and its player or game is named; only when code read every
     * word but the numbers and the wager ("who wins the coin toss" isn't a moneyline). Numbers don't change what the
     * words mean: "under 44.5 Niners Seahawks" is a total.
     */
    private static String phraseMode(BetBoxReading reading, Set<String> modes, BetBoxSlate.Game game) {
        if (!reading.readExceptNumbers()) return null;
        for (String mode : reading.modes()) if (fits(mode, reading, modes, game)) return mode;
        return null;
    }

    /** A player mode needs one named player (in the game); the others a game (an NFL one for Predict Drive). */
    private static boolean fits(String mode, BetBoxReading reading, Set<String> modes, BetBoxSlate.Game game) {
        if (!modes.contains(mode) || !BetBoxCatalog.SPORTS.contains(mode) || game == null) return false;
        if (mode.equals("player_props")) return reading.players().size() == 1 && reading.playersIn(game).size() == 1;
        if (mode.equals("king_of_the_hill")) return reading.playersIn(game).size() == 2;
        if (mode.equals("predict_drive")) return game.league().equals("NFL");
        return true;
    }

    private static boolean noFit(String mode, BetBoxModels.Answer route, Set<String> modes) {
        return mode.equals("u2pick") && modes.contains("u2pick") && route.p(BetBoxCatalog.NO_FIT) > route.p("u2pick");
    }

    private static String landing(Fill fill) {
        return fill.landing();
    }

    /** An unsure route never opens the Preview. */
    private static Fill asSetup(Fill fill) {
        return fill.landing().equals("preview") ? new Fill(fill.mode(), "setup", fill.seed(), fill.needs(),
                fill.notes()) : fill;
    }

    private static void rescaleWithout(Map<String, Double> grouped, Set<String> dropped) {
        double drop = dropped.stream().mapToDouble(mode -> grouped.getOrDefault(mode, 0.0)).sum();
        double rest = 1 - drop;
        grouped.replaceAll((mode, p) -> dropped.contains(mode) ? 0.0 : rest > 0 ? p / rest : 0.0);
    }

    private static String top(Map<String, Double> grouped) {
        return grouped.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    /** Jev's game when it's sure enough, else the one game the message names by code, else none. */
    private String pickGame(BetBoxModels.Answer answer, Map<String, String> criteria, String message, BetBoxSlate slate,
            List<String> trace) {
        String choice = answer.choice();
        if (choice != null && !choice.equals("none") && criteria.containsKey(choice) && gameSure(answer)) return choice;
        List<BetBoxSlate.Game> named = names.gamesNamed(message, slate.games());
        trace.add("game by name (code): " + named.stream().map(BetBoxSlate.Game::id).toList());
        return named.size() == 1 ? named.getFirst().id() : null;
    }

    private static boolean gameSure(BetBoxModels.Answer answer) {
        List<Double> ranked = answer.probabilities().values().stream().sorted(Comparator.reverseOrder()).toList();
        double top = ranked.isEmpty() ? answer.confidence() : ranked.get(0);
        double second = ranked.size() > 1 ? ranked.get(1) : 0;
        return top >= GAME_MIN || (top >= GAME_LEAD_MIN && top >= GAME_LEAD * second);
    }

    /** Each game for the routing prompt: its teams, then the players the message names and each team's best few. */
    private String slateLine(BetBoxSlate slate, String message) {
        List<String> lines = new ArrayList<>();
        for (BetBoxSlate.Game game : slate.games()) {
            lines.add(gameLine(game) + " (players: " + String.join(", ", promptPlayers(game, message)) + ")");
        }
        return String.join("; ", lines);
    }

    private Map<String, String> gameCriteria(BetBoxSlate slate, String message) {
        Map<String, String> out = new LinkedHashMap<>();
        for (BetBoxSlate.Game game : slate.games()) {
            out.put(game.id(), gameLine(game) + ". Players: " + String.join(", ", promptPlayers(game, message)));
        }
        out.put("none", "No specific game is named or clearly implied.");
        return out;
    }

    private String gameLine(BetBoxSlate.Game game) {
        return names.teamLabel(game.league(), game.away()) + " at " + names.teamLabel(game.league(), game.home())
                + " (" + game.league() + ", " + game.date() + (game.live() ? ", live" : "") + ")";
    }

    private List<String> promptPlayers(BetBoxSlate.Game game, String message) {
        Set<BetBoxSlate.Player> shown = new LinkedHashSet<>(names.playersNamed(message, game));
        Map<String, Integer> perTeam = new HashMap<>();
        for (BetBoxSlate.Player player : game.players()) {
            boolean known = !names.aliases(game, player).isEmpty();
            int count = perTeam.getOrDefault(player.team(), 0);
            if (known || count < PROMPT_PLAYERS_PER_TEAM) {
                shown.add(player);
                perTeam.put(player.team(), count + 1);
            }
        }
        return shown.stream().map(player -> names.withAliases(game, player)).toList();
    }

    private static String pct(double p) {
        return Math.round(p * 100) + "%";
    }

    private interface ModelCall<T> {
        T call() throws BetBoxModels.Unavailable;
    }

    private static final class UncheckedUnavailable extends RuntimeException {
        final BetBoxModels.Unavailable cause;

        UncheckedUnavailable(BetBoxModels.Unavailable cause) {
            super(cause);
            this.cause = cause;
        }
    }

    private static <T> T unchecked(ModelCall<T> call) {
        try {
            return call.call();
        } catch (BetBoxModels.Unavailable unavailable) {
            throw new UncheckedUnavailable(unavailable);
        }
    }

    /**
     * One source for a field: its value, worked out only when the sources before it had none (null: nothing here),
     * and the note a guess from it carries to the Preview (null: none, as for what the player said).
     */
    record Option<T>(Supplier<T> value, Function<T, String> note) {
        static <T> Option<T> said(Supplier<T> value) {
            return new Option<>(value, null);
        }

        static <T> Option<T> guessed(Supplier<T> value, Function<T, String> note) {
            return new Option<>(value, note);
        }
    }

    /**
     * The field's value from the first source that has one, in the order given (the words, the dropdowns, the game's
     * state, code's defaults, the last wager), adding its note when it's a guess. Null when none has a value.
     */
    @SafeVarargs
    static <T> T resolve(List<String> notes, Option<T>... options) {
        for (Option<T> option : options) {
            T value = option.value().get();
            if (value == null) continue;
            if (option.note() != null) {
                String note = option.note().apply(value);
                if (note != null) notes.add(note);
            }
            return value;
        }
        return null;
    }

    /** Everything after routing for one mode: the fields, then the checks and the landing. */
    private final class Filler {
        private final String message;
        private final String state;
        private final Context context;
        private final BetBoxSlate slate;
        private final String gameId;
        private final BetBoxReading reading;
        /** Ask Jev about the fields (code read every word otherwise, so there's nothing left to ask). */
        private final boolean ask;
        /** The game is Jev's pick, so a team named as the opponent can rule it out. */
        private final boolean modelGame;
        private final List<String> trace;

        Filler(String message, String state, Context context, BetBoxSlate slate, String gameId, BetBoxReading reading,
                boolean ask, boolean modelGame, List<String> trace) {
            this.message = message;
            this.state = state;
            this.context = context;
            this.slate = slate;
            this.gameId = gameId;
            this.reading = reading;
            this.ask = ask;
            this.modelGame = modelGame;
            this.trace = trace;
        }

        /** The same filler writing to another trace, for a fill that runs beside another. */
        Filler tracingTo(List<String> own) {
            return new Filler(message, state, context, slate, gameId, reading, ask, modelGame, own);
        }

        Fill fill(String mode, boolean noFit, Route route) throws BetBoxModels.Unavailable {
            List<String> notes = new ArrayList<>(route.notes());
            Set<String> needs = new LinkedHashSet<>();
            if (noFit) notes.add(NO_FIT_NOTE);
            BetBoxSlate.Game game = null;
            if (BetBoxCatalog.SPORTS.contains(mode)) {
                game = gameId == null ? null : slate.game(gameId);
                if (game != null && modelGame) {
                    String wrong = names.wrongOpponent(message, game, slate.games());
                    if (wrong != null) {
                        notes.add(wrong);
                        game = null;
                    }
                }
            }
            if (BetBoxCatalog.SPORTS.contains(mode) && game == null) {
                String absent = names.absentPlayer(message, slate);
                if (absent != null) {
                    notes.add(absent + " has no game today, so pick a game.");
                    trace.add("no game today: " + absent);
                }
            }
            List<BetBoxText.Number> numbers = reading.numbers();
            BetBoxText.Durations durations = BetBoxText.durations(message);
            Map<String, BetBoxModels.Question> questions = ask ? questions(mode, game, numbers) : Map.of();
            Map<String, BetBoxModels.Answer> answers = questions.isEmpty() ? Map.of()
                    : models.decide(state, questions);
            Picker pick = new Picker(questions, answers, numbers);
            if (ask) trace.add("fields for " + mode + " (jev): " + pick.summary());

            // The wager: 4fun is a wager of 0; said, then the last one here, then the default.
            Long wager;
            boolean saidUnread = false;
            Long said = null;
            if (pick.yes("for_fun") && BetBoxText.FOR_FUN.matcher(message).find()) {
                said = 0L;
            } else {
                Double points = pick.number("wager", true);
                if (points != null) {
                    long cents = Math.round(points * 100);
                    Optional<String> problem = context.rules().wagerProblem(cents);
                    if (problem.isPresent() || Math.abs(points * 100 - cents) > 1e-6) {
                        notes.add(problem.orElse("Wagers go in steps of 0.01 points."));
                        saidUnread = true;
                    } else {
                        said = cents;
                    }
                } else if (pick.low("wager") || BetBoxText.WAGER_SAID.matcher(message).find()) {
                    // Said but not read: the setup asks rather than guessing.
                    saidUnread = true;
                }
            }
            Long saidWager = said;
            if (saidUnread) {
                needs.add("wager");
                wager = null;
            } else {
                wager = resolve(notes, Option.said(() -> saidWager),
                        Option.guessed(context::lastWagerCents,
                                w -> "No wager said: using your last one here, " + points(w) + "."),
                        Option.guessed(() -> context.rules().wagerDefault(),
                                w -> "No wager said: using " + points(w) + "."));
            }

            // The window said; one that isn't a tab snaps to the nearest and opens the setup.
            Integer window = durations.window();
            if (window != null) {
                Optional<String> problem = context.rules().windowProblem(window);
                if (problem.isPresent()) {
                    notes.add(problem.get());
                    needs.add("window");
                    window = null;
                } else if (!context.rules().windowChoices().contains(window)) {
                    int saidWindow = window;
                    int snapped = context.rules().windowChoices().stream()
                            .min(Comparator.comparingInt((Integer c) -> Math.abs(c - saidWindow)).thenComparing(c -> c))
                            .orElse(saidWindow);
                    notes.add("Pick window: " + duration(saidWindow) + " isn't offered, so it's " + duration(snapped)
                            + ".");
                    needs.add("window");
                    window = snapped;
                }
            }

            Seed seed;
            if (BetBoxCatalog.SPORTS.contains(mode)) {
                seed = sports(mode, game, pick, route, wager, window, needs, notes);
            } else if (BetBoxCatalog.CARD_GAMES.contains(mode)) {
                seed = card(mode, pick, durations, wager, window, needs, notes);
            } else {
                seed = custom(noFit, pick, wager, window, needs, notes);
            }
            boolean complete = needs.isEmpty() && pick.unsure().isEmpty();
            needs.addAll(pick.unsure());
            String landing = noFit ? "custom" : BetBoxCatalog.CARD_GAMES.contains(mode) || !complete ? "setup" : "preview";
            trace.add("landing for " + mode + ": " + landing + (needs.isEmpty() ? "" : " needs " + needs));
            return new Fill(mode, landing, seed, List.copyOf(needs), List.copyOf(new LinkedHashSet<>(notes)));
        }

        /**
         * A sports bet's terms. A line comes from the number said, then a phrase ("moneyline" is 0, "TD" is 0.5),
         * then code's route (a team typed alone is the moneyline), then the suggested line; a player from code's
         * reading, then Jev's; a stat from a phrase, then Jev's, then the player's headline stat.
         */
        private Seed sports(String mode, BetBoxSlate.Game game, Picker pick, Route route, Long wager, Integer window,
                Set<String> needs, List<String> notes) {
            if (game == null) {
                needs.add("game");
                return new Seed(mode, null, null, Map.of(), null, null, null, wager, window, null);
            }
            boolean overtime = !pick.yes("no_ot");
            Map<String, String> leagueStats = slate.stats().getOrDefault(game.league(), Map.of());
            // The phrases fix values only when code read every other word: a stat in passing ("he had 12 assists")
            // isn't the bet's.
            Phrases.Phrase linePhrase = reading.readExceptNumbers() ? reading.linePhrase() : null;
            String phraseStat = reading.readExceptNumbers() ? reading.stat(leagueStats.keySet()) : null;
            Map<String, Object> config = new LinkedHashMap<>();
            switch (mode) {
                case "spreads" -> {
                    String team = pick.choice("team");
                    Double spread = pick.number("spread", false);
                    if (spread != null && (team == null || game.side(team) == null)) {
                        // A number said for no clear side: the setup asks.
                        needs.add("line");
                        break;
                    }
                    BigDecimal line = resolve(notes,
                            Option.said(() -> spread == null ? null
                                    : decimal(team.equals(game.home().abbreviation()) ? spread : -spread)),
                            Option.guessed(() -> phraseLine(linePhrase, mode, null), n -> linePhrase.note()),
                            Option.said(route::line));
                    if (line != null) config.put("line", line);
                }
                case "totals" -> {
                    Double total = pick.number("total", true);
                    if (total != null) config.put("line", decimal(total));
                }
                case "player_props" -> {
                    String player = resolve(notes,
                            Option.said(() -> onlyOne(reading.playersIn(game))),
                            Option.said(() -> pick.choice("player")));
                    if (player != null) config.put("players", List.of(player));
                    String stat = resolve(notes,
                            Option.said(() -> phraseStat),
                            Option.said(() -> pick.choice("stat")),
                            Option.guessed(() -> player == null ? null : headline(mode, game, player, overtime),
                                    s -> "Assumed " + label(leagueStats, s) + "."));
                    if (stat != null) config.put("stat", stat);
                    BigDecimal line = resolve(notes,
                            Option.said(() -> {
                                Double said = pick.number("line", true);
                                return said == null ? null : decimal(said);
                            }),
                            Option.guessed(() -> phraseLine(linePhrase, mode, stat), n -> linePhrase.note()));
                    if (line != null) config.put("line", line);
                }
                case "king_of_the_hill" -> {
                    List<String> players = new ArrayList<>();
                    List<String> stats = new ArrayList<>();
                    List<BigDecimal> targets = new ArrayList<>();
                    for (int i = 1; i <= 2; i++) {
                        String player = pick.choice("p" + i);
                        if (player != null) players.add(player);
                        String stat = pick.choice("s" + i);
                        if (stat != null) stats.add(stat);
                        Double target = pick.number("t" + i, true);
                        if (target != null) targets.add(decimal(target));
                    }
                    config.put("players", players);
                    if (!stats.isEmpty()) config.put("stats", stats.size() == 2 && stats.get(0).equals(stats.get(1))
                            ? List.of(stats.get(0)) : stats);
                    if (targets.size() == 2 && players.size() == 2) config.put("targets", targets);
                }
                default -> {
                    // Next Score and Predict Drive need only the game.
                }
            }
            Seed seed = new Seed(mode, game.id(), overtime, config, null, null, null, wager, window, null);
            SportsCheck check = context.rules().sports(seed);
            for (Problem problem : check.problems()) {
                needs.add(problem.field());
                notes.add(problem.message());
            }
            boolean saidLine = config.containsKey("line") || config.containsKey("targets");
            if (!saidLine && check.suggested() && check.problems().stream().noneMatch(p -> p.field().equals("line")
                    || p.field().equals("targets")) && !mode.equals("next_score") && !mode.equals("predict_drive")) {
                notes.add("Using the suggested line.");
            }
            return seed;
        }

        /** A phrase's line, when it's for this mode (and this stat, if it fixes one). */
        private BigDecimal phraseLine(Phrases.Phrase phrase, String mode, String stat) {
            if (phrase == null || !phrase.modes().contains(mode)) return null;
            if (phrase.stat() != null && !phrase.stat().equals(stat)) return null;
            return phrase.line().stripTrailingZeros();
        }

        /**
         * The player's headline stat ({@link HeadlineStats}): the first with a sportsbook line, else the first with any
         * other suggestion (a King Of The Hill floor), else the first.
         */
        private String headline(String mode, BetBoxSlate.Game game, String playerId, boolean overtime) {
            BetBoxSlate.Player player = game.player(playerId);
            Map<String, String> leagueStats = slate.stats().getOrDefault(game.league(), Map.of());
            List<String> order = headlines.order(game.league(), player == null ? null : player.position()).stream()
                    .filter(leagueStats::containsKey).toList();
            String averaged = null;
            for (String stat : order) {
                SportsCheck check = context.rules().sports(new Seed(mode, game.id(), overtime,
                        Map.of("players", List.of(playerId), "stat", stat), null, null, null, null, null, null));
                if (check.fromLines()) {
                    trace.add("headline stat: " + stat + " (has a line)");
                    return stat;
                }
                if (averaged == null && check.suggested()) averaged = stat;
            }
            String stat = averaged != null ? averaged : order.isEmpty() ? null : order.getFirst();
            trace.add("headline stat: " + stat + (averaged != null ? " (suggested, no line)" : " (no line)"));
            return stat;
        }

        private Seed card(String mode, Picker pick, BetBoxText.Durations durations, Long wager, Integer window,
                Set<String> needs, List<String> notes) {
            Map<String, Object> rules = new LinkedHashMap<>();
            if (durations.turn() != null) rules.put("decisionSec", durations.turn());
            Double min = pick.number("min_players", true), max = pick.number("max_players", true);
            if (min != null && min == Math.rint(min)) rules.put("minPlayers", min.intValue());
            if (max != null && max == Math.rint(max)) rules.put("maxPlayers", max.intValue());
            if (mode.equals("jackblack")) {
                Boolean doubling = pick.onOff("doubling"), splitting = pick.onOff("splitting");
                if (doubling != null) rules.put("doubling", doubling);
                if (splitting != null) rules.put("splitting", splitting);
                String pays = pick.choice("pays");
                if (pays != null) rules.put("blackjackPays", pays);
            }
            context.rules().cardRulesProblem(mode, rules).ifPresent(problem -> {
                notes.add(problem);
                needs.add("rules");
            });
            return new Seed(mode, null, null, null, null, null, null, wager, window, rules);
        }

        private Seed custom(boolean noFit, Picker pick, Long wager, Integer window, Set<String> needs,
                List<String> notes) throws BetBoxModels.Unavailable {
            String settledBy = noFit ? "hosts" : Optional.ofNullable(pick.choice("settled_by")).orElse("hosts");
            String question = null;
            List<String> choices = null;
            BetBoxText.Custom parsed = BetBoxText.customQuestion(message);
            if (parsed != null) {
                question = parsed.question();
                choices = parsed.choices();
                trace.add("question (code): " + question + " " + choices);
            } else {
                Optional<BetBoxModels.Wording> worded = models.word(message);
                if (worded.isPresent()) {
                    question = worded.get().question();
                    choices = worded.get().choices();
                }
                trace.add("question (wording model): " + question + " " + choices);
                // Only what the player said: a question about nothing in the message is left for them to write.
                if (question != null && !BetBoxText.groundedIn(question, message)) {
                    trace.add("question check: not about anything in the message, left to write");
                    question = null;
                    choices = null;
                }
            }
            if (question == null) needs.add("question");
            if (choices == null) needs.add("choices");
            if (question != null && choices != null) {
                Optional<String> problem = context.rules().u2pickProblem(question, choices);
                if (problem.isPresent()) {
                    notes.add(problem.get());
                    needs.add("question");
                } else if (!BetBoxText.choicesFromMessage(choices, message)) {
                    // A custom question reaches the Preview only with options the player gave (or Yes/No).
                    notes.add("Check the options: they weren't all in your message.");
                    needs.add("choices");
                }
            }
            return new Seed("u2pick", null, null, null, question, choices, settledBy, wager, window, null);
        }

        /** Jev's questions for one mode, over the candidates code found. */
        private Map<String, BetBoxModels.Question> questions(String mode, BetBoxSlate.Game game,
                List<BetBoxText.Number> numbers) {
            Map<String, BetBoxModels.Question> q = new LinkedHashMap<>();
            q.put("for_fun", BetBoxModels.Question.yesNo(
                    "Does the user say this is for fun / 4fun / with no points at stake?"));
            if (!numbers.isEmpty()) {
                q.put("wager", numberChoice(numbers, "the points each player stakes (the wager, ante or big blind), "
                        + "usually said as 'for a point', ', 2 points' at the end, '1 pt', '3 points each', or as money "
                        + "slang that means points here ('$5', '5 bucks', 'a buck'); never a line, total, spread or "
                        + "stat number"));
            }
            Map<String, String> roster = new LinkedHashMap<>();
            Map<String, String> stats = new LinkedHashMap<>();
            if (game != null) {
                for (BetBoxSlate.Player player : game.players()) {
                    roster.put(player.id(), names.withAliases(game, player) + ", " + player.team());
                }
                slate.stats().getOrDefault(game.league(), Map.of()).forEach((key, label) -> stats.put(key, label));
            }
            switch (mode) {
                case "spreads" -> {
                    if (game == null) break;
                    Map<String, String> teams = new LinkedHashMap<>();
                    teams.put(game.away().abbreviation(), names.teamLabel(game.league(), game.away()));
                    teams.put(game.home().abbreviation(), names.teamLabel(game.league(), game.home()));
                    teams.put("none", "No spread given yet.");
                    q.put("team", BetBoxModels.Question.choice("Which team was the spread number said for?", teams));
                    if (!numbers.isEmpty()) q.put("spread", numberChoice(numbers, "the point spread (handicap) for that team"));
                }
                case "totals" -> {
                    if (!numbers.isEmpty()) q.put("total", numberChoice(numbers, "the over/under line for the combined score"));
                }
                case "player_props" -> {
                    if (game == null) break;
                    q.put("player", BetBoxModels.Question.choice("Which player is the bet about?",
                            with(roster, "none", "No player named.")));
                    q.put("stat", BetBoxModels.Question.choice("Which stat? ('threes' = threes made, 'boards' = "
                            + "rebounds, 'dimes' = assists, 'stocks' = steals plus blocks)", with(stats, "none", "No stat named.")));
                    if (!numbers.isEmpty()) q.put("line", numberChoice(numbers, "the player's over/under line"));
                }
                case "king_of_the_hill" -> {
                    if (game == null) break;
                    for (int i = 1; i <= 2; i++) {
                        String nth = i == 1 ? "first" : "second";
                        q.put("p" + i, BetBoxModels.Question.choice("Which player is the " + nth + " one named in the race?",
                                with(roster, "none", "Not named.")));
                        q.put("s" + i, BetBoxModels.Question.choice("Which stat does the " + nth + " player race in? A "
                                + "shared stat counts for both.", with(stats, "none", "Not said.")));
                        if (!numbers.isEmpty()) {
                            q.put("t" + i, numberChoice(numbers, "the " + nth + " player's target (a shared target "
                                    + "counts for both)"));
                        }
                    }
                }
                case "u2pick" -> q.put("settled_by", BetBoxModels.Question.choice("Who does the user say decides the "
                        + "result?", Map.of("anyone", "Anyone at the table.", "non_participants",
                        "Only people not in the bet.", "hosts", "The table hosts.", "me",
                        "The user themself ('I decide').", "unsaid", "Not mentioned.")));
                case "jackblack" -> {
                    q.put("doubling", onOff("Doubling down is allowed.", "Doubling down is not allowed."));
                    q.put("splitting", onOff("Splitting is allowed.", "Splitting is not allowed."));
                    q.put("pays", BetBoxModels.Question.choice(null, Map.of("3:2", "A natural pays 3:2.", "6:5",
                            "A natural pays 6:5.", "unsaid", "Not mentioned.")));
                }
                default -> {
                    // Next Score, Predict Drive and Hold'em have no fields of their own beyond these.
                }
            }
            if (Set.of("spreads", "totals", "player_props", "king_of_the_hill").contains(mode)) {
                q.put("no_ot", BetBoxModels.Question.yesNo("Does the user say overtime should NOT count?"));
            }
            if (BetBoxCatalog.CARD_GAMES.contains(mode) && !numbers.isEmpty()) {
                q.put("max_players", numberChoice(numbers, "the most players allowed"));
                q.put("min_players", numberChoice(numbers, "the fewest players needed to start"));
            }
            return q;
        }
    }

    private static Map<String, String> with(Map<String, String> criteria, String key, String meaning) {
        Map<String, String> out = new LinkedHashMap<>(criteria);
        out.put(key, meaning);
        return out;
    }

    private static BetBoxModels.Question onOff(String on, String off) {
        return BetBoxModels.Question.choice(null, Map.of("on", on, "off", off, "unsaid", "Not mentioned."));
    }

    private static BetBoxModels.Question numberChoice(List<BetBoxText.Number> numbers, String role) {
        Map<String, String> criteria = new LinkedHashMap<>();
        for (BetBoxText.Number n : numbers) criteria.put(n.key(), n.raw() + " (in: \"…" + n.context() + "…\")");
        criteria.put("none", "No number in the messages is this.");
        return BetBoxModels.Question.choice("Which number in the user's messages is " + role + "?", criteria);
    }

    /** Reads Jev's answers: a choice only when sure enough, and each number in one role only. */
    private static final class Picker {
        /** Roles that may share a number: a race may give both players one target. */
        private static final Set<Set<String>> SHARED = Set.of(Set.of("t1", "t2"));
        private static final Map<String, String> NEED = Map.ofEntries(Map.entry("wager", "wager"),
                Map.entry("team", "line"), Map.entry("spread", "line"), Map.entry("total", "line"),
                Map.entry("player", "players"), Map.entry("stat", "stat"), Map.entry("line", "line"),
                Map.entry("p1", "players"), Map.entry("p2", "players"), Map.entry("s1", "stat"),
                Map.entry("s2", "stat"), Map.entry("t1", "targets"), Map.entry("t2", "targets"),
                Map.entry("max_players", "rules"), Map.entry("min_players", "rules"));

        private final Map<String, BetBoxModels.Question> questions;
        private final Map<String, BetBoxModels.Answer> answers;
        private final List<BetBoxText.Number> numbers;
        private final Set<String> losers;
        private final Set<String> low = new LinkedHashSet<>();

        Picker(Map<String, BetBoxModels.Question> questions, Map<String, BetBoxModels.Answer> answers,
                List<BetBoxText.Number> numbers) {
            this.questions = questions;
            this.answers = answers;
            this.numbers = numbers;
            this.losers = exclusive();
        }

        /** When roles claim the same number, the most confident keeps it. */
        private Set<String> exclusive() {
            Map<String, List<Map.Entry<Double, String>>> byKey = new HashMap<>();
            questions.forEach((id, question) -> {
                BetBoxModels.Answer answer = answers.getOrDefault(id, BetBoxModels.Answer.NONE);
                String key = answer.choice();
                if ("choice".equals(question.type()) && key != null && key.matches("n\\d+")) {
                    byKey.computeIfAbsent(key, k -> new ArrayList<>()).add(Map.entry(answer.p(key), id));
                }
            });
            Set<String> out = new LinkedHashSet<>();
            byKey.values().forEach(roles -> {
                roles.sort(Map.Entry.<Double, String>comparingByKey().reversed());
                String winner = roles.getFirst().getValue();
                for (Map.Entry<Double, String> role : roles.subList(1, roles.size())) {
                    if (!SHARED.contains(Set.of(winner, role.getValue()))) out.add(role.getValue());
                }
            });
            return out;
        }

        String choice(String id) {
            BetBoxModels.Answer answer = answers.get(id);
            if (answer == null) return null;
            String key = answer.choice();
            if (key == null || key.equals("none") || key.equals("unsaid")) return null;
            BetBoxModels.Question question = questions.get(id);
            if (question != null && question.criteria() != null && !question.criteria().containsKey(key)) return null;
            if (answer.p(key) < FIELD_MIN) {
                low.add(id);
                return null;
            }
            return key;
        }

        boolean low(String id) {
            choice(id);
            return low.contains(id);
        }

        Double number(String id, boolean absolute) {
            if (losers.contains(id)) return null;
            String key = choice(id);
            if (key == null) return null;
            for (BetBoxText.Number n : numbers) {
                if (n.key().equals(key)) return absolute ? Math.abs(n.value()) : n.value();
            }
            return null;
        }

        boolean yes(String id) {
            BetBoxModels.Answer answer = answers.get(id);
            return answer != null && answer.yes() >= 0.5;
        }

        Boolean onOff(String id) {
            String key = choice(id);
            return key == null ? null : key.equals("on");
        }

        /** The setup fields Jev answered but wasn't sure of. */
        Set<String> unsure() {
            Set<String> out = new LinkedHashSet<>();
            for (String id : low) if (NEED.containsKey(id)) out.add(NEED.get(id));
            return out;
        }

        String summary() {
            List<String> parts = new ArrayList<>();
            answers.forEach((id, answer) -> parts.add(id + "=" + (answer.choice() != null ? answer.choice()
                    : Math.round(answer.yes() * 100) / 100.0)));
            return String.join(", ", parts);
        }
    }

    static String points(long cents) {
        String amount = cents % 100 == 0 ? Long.toString(cents / 100)
                : BigDecimal.valueOf(cents, 2).stripTrailingZeros().toPlainString();
        return amount + (cents == 100 ? " point" : " points");
    }

    static String duration(int seconds) {
        return seconds >= 60 && seconds % 60 == 0 ? seconds / 60 + "m" : seconds + "s";
    }

    /** The id of the one player, or null for none or several. */
    private static String onlyOne(List<BetBoxSlate.Player> players) {
        return players.size() == 1 ? players.getFirst().id() : null;
    }

    /** A stat as the Preview's note says it: "receiving yards". */
    private static String label(Map<String, String> stats, String stat) {
        return stats.getOrDefault(stat, stat.replace('_', ' ')).toLowerCase(java.util.Locale.ROOT);
    }

    private static BigDecimal decimal(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros();
    }
}
