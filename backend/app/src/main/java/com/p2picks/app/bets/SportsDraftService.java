package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.SportsPlans;
import com.p2picks.app.sports.MarketLines;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * A sports proposal's terms as they stand, worked out by the server so clients only render them: the question and
 * choices, what's wrong (each problem with its field), each number's range, step and suggested value, and the live
 * stats the bet would follow. The propose form reads it while it's filled in ({@code GET /modes/{mode}/draft}), and
 * {@link SportsProposalService} validates a proposal with it, so the form and the write can't disagree.
 *
 * <p>Lines go in steps of 0.5 (a whole-number line can push, which washes) and targets are whole numbers (domain
 * rules, "Sports bet rules"). A line or target starts above what's already happened: a live total above the combined
 * score, a player's line or target above their current number (domain rules, "Wash triggers").
 *
 * <p>The suggested line is the median sportsbook line while it's fresh ({@link MarketLines}), and that one is also
 * stored with the bet as its projected line. Without one, a total or spread has no suggestion (the proposer sets it;
 * the slider waits at a typical line for the league), and Player Props falls back to the season average. King Of The
 * Hill targets come from season averages (owner decisions, 2026-12-18 and 2026-12-19).
 */
@Service
public class SportsDraftService {
    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal ONE = BigDecimal.ONE;
    static final NumberRule TOTAL = NumberRule.of(HALF, new BigDecimal("999.5"), HALF);
    static final NumberRule SPREAD = NumberRule.of(new BigDecimal("-99.5"), new BigDecimal("99.5"), HALF);
    static final NumberRule PROP = NumberRule.of(HALF, new BigDecimal("999.5"), HALF);
    static final NumberRule TARGET = NumberRule.of(ONE, new BigDecimal("999"), ONE);
    /** Where an unset line's slider waits without a suggested line: NBA and NFL typical totals and spreads. */
    private static final Map<League, Map<String, BigDecimal>> DEFAULT_LINES = Map.of(
            League.NBA, Map.of("totals", new BigDecimal("224.5"), "spreads", new BigDecimal("-5.5")),
            League.NFL, Map.of("totals", new BigDecimal("45.5"), "spreads", new BigDecimal("-3.5")));

    /**
     * Terms as far as they're filled in. {@code line} is the total, spread or Player Props line; {@code targets} and
     * {@code stats} are King Of The Hill's, one per player. Anything missing is a problem in the draft (or, for a
     * line or target, the suggested value is used), never an error.
     */
    public record Terms(String mode, String gameId, BigDecimal line, boolean includesOvertime, String stat,
                        List<String> players, List<BigDecimal> targets, List<String> stats) {
        public Terms {
            if (!SportsProposalService.MODES.contains(mode)) throw new IllegalArgumentException("Unsupported mode");
            players = players == null ? List.of() : List.copyOf(players);
            targets = targets == null ? List.of() : List.copyOf(targets);
            stats = stats == null ? List.of() : List.copyOf(stats);
        }
    }

    /**
     * A number's allowed values: {@code min}, {@code min + step}, … up to {@code max}. {@code suggested} is the one
     * the form starts with, or null when there's none (the proposer sets it); {@code start} is where the slider waits
     * meanwhile (the suggestion when there is one). {@code source} says where the suggestion came from: "lines" (the
     * median sportsbook line), "average" (the season average) or null.
     */
    public record NumberRule(BigDecimal min, BigDecimal max, BigDecimal step, BigDecimal suggested, BigDecimal start,
                             String source) {
        static NumberRule of(BigDecimal min, BigDecimal max, BigDecimal step) {
            return new NumberRule(min, max, step, null, min, null);
        }

        boolean allows(BigDecimal value) {
            return value.compareTo(min) >= 0 && value.compareTo(max) <= 0
                    && value.subtract(min).remainder(step).signum() == 0;
        }

        /** The nearest allowed value at or above {@code value}, within the range. */
        BigDecimal raise(BigDecimal value) {
            if (value.compareTo(min) <= 0) return min;
            BigDecimal steps = value.subtract(min).divide(step, 0, RoundingMode.CEILING);
            BigDecimal raised = min.add(steps.multiply(step));
            return raised.compareTo(max) > 0 ? max : raised;
        }

        NumberRule from(BigDecimal floor) {
            BigDecimal lowest = floor.max(min);
            return new NumberRule(lowest, max, step, suggested == null ? null : suggested.max(lowest),
                    start.max(lowest), source);
        }

        /** {@code value} (raised into range) as the suggestion, from {@code source}. */
        NumberRule suggesting(BigDecimal value, String source) {
            BigDecimal raised = raise(value);
            return new NumberRule(min, max, step, raised, raised, source);
        }

        /** No suggestion; the slider waits at {@code value} (raised into range). */
        NumberRule waitingAt(BigDecimal value) {
            return new NumberRule(min, max, step, null, raise(value), null);
        }
    }

    /** {@code field}: game, stat, players, line or targets. */
    public record Problem(String field, String message) {}

    /**
     * The draft. {@code question} and {@code choices} are empty until the terms are complete enough to word them;
     * {@code line} is the score modes' and Player Props' rule, {@code targets} King Of The Hill's (one per picked
     * player); {@code playerCount} is how many players the mode takes. {@code projectedLine} is the suggested line
     * when it came from sportsbook lines, which the bet stores (shown in its details); null otherwise.
     */
    public record Draft(String mode, String gameId, String question, List<String> choices, List<Problem> problems,
                        NumberRule line, List<NumberRule> targets, int playerCount, BetLiveStats.Live liveStats,
                        BigDecimal projectedLine) {}

    static final String FROM_LINES = "lines";
    static final String FROM_AVERAGE = "average";

    private final GameLookup games;
    private final PlayerStatsLookup players;
    private final MarketLines lines;
    private final BetLiveStats liveStats;
    private final ObjectMapper json;
    private final Clock clock;
    private final SportsPlans plans;

    SportsDraftService(GameLookup games, PlayerStatsLookup players, MarketLines lines, BetLiveStats liveStats,
            ObjectMapper json, Clock clock, SportsPlans plans) {
        this.plans = plans;
        this.games = games;
        this.players = players;
        this.lines = lines;
        this.liveStats = liveStats;
        this.json = json;
        this.clock = clock;
    }

    public Draft draft(Terms terms) {
        String mode = terms.mode();
        int playerCount = switch (mode) {
            case "player_props" -> 1;
            case SportsProposalService.KING -> 2;
            default -> 0;
        };
        List<Problem> problems = new ArrayList<>();
        Optional<GameLookup.Game> found = terms.gameId() == null ? Optional.empty() : games.find(terms.gameId());
        if (found.isEmpty()) {
            problems.add(new Problem("game", "Pick a game."));
            return new Draft(mode, terms.gameId(), null, List.of(), problems, null, List.of(), playerCount, null,
                    null);
        }
        GameLookup.Game game = found.get();
        gameProblem(mode, terms.includesOvertime(), game).ifPresent(problems::add);
        String home = game.home().abbreviation();
        String away = game.away().abbreviation();
        Worded worded = switch (mode) {
            case "totals", "spreads" -> scoreMode(terms, game, problems);
            case SportsProposalService.NEXT_SCORE -> new Worded(
                    away + " @ " + home + ": "
                            + (game.league() == League.NFL ? "next touchdown or field goal?" : "next basket?"),
                    NextScoreOutcome.choices(game.league(), away, home), null, List.of(), json.createObjectNode());
            default -> playerMode(terms, game, playerCount, problems);
        };
        BetLiveStats.Live preview = worded.question() == null ? null : liveStats
                .preview(mode, game.id(), worded.config(), !mode.equals(SportsProposalService.NEXT_SCORE)
                        && terms.includesOvertime())
                .orElse(null);
        NumberRule line = worded.line();
        BigDecimal projected = line != null && FROM_LINES.equals(line.source()) ? line.suggested() : null;
        return new Draft(mode, game.id(), worded.question(), worded.choices(), List.copyOf(problems), line,
                worded.targets(), playerCount, preview, projected);
    }

    /** The question and choices (when complete), the number rules, and the config the bet would store. */
    private record Worded(String question, List<String> choices, NumberRule line, List<NumberRule> targets,
                          ObjectNode config) {}

    /** Whether the league's data plan includes what the mode is settled from ({@link SportsProposalService#settledFrom}). */
    boolean offers(String mode, League league) {
        return plans.offers(league, SportsProposalService.settledFrom(mode));
    }

    /** The leagues whose games offer the mode now, for the mode list. */
    List<String> leagues(String mode) {
        return java.util.Arrays.stream(League.values()).filter(league -> offers(mode, league)).map(League::name)
                .toList();
    }

    /** Why the game can't take this bet now, if it can't (the proposal refuses it with the same message). */
    private Optional<Problem> gameProblem(String mode, boolean includesOvertime, GameLookup.Game game) {
        if (game.status() != GameStatus.SCHEDULED && game.status() != GameStatus.LIVE) {
            return Optional.of(new Problem("game", new BetProposalWriter.ModeUnavailable().getMessage()));
        }
        if (!offers(mode, game.league())) {
            return Optional.of(new Problem("game", game.league() + " games don't offer this mode right now. "
                    + "Pick another game or mode."));
        }
        GameLookup.Moment now = games.at(game.id(), clock.instant()).orElse(null);
        if (now == null) return Optional.empty();
        if (now.decided()) return Optional.of(new Problem("game", new BetProposalWriter.ResultSettled(false).getMessage()));
        boolean regulationOnly = !mode.equals(SportsProposalService.NEXT_SCORE) && !includesOvertime;
        if (regulationOnly && now.regulationOver()) {
            return Optional.of(new Problem("game", new BetProposalWriter.ResultSettled(true).getMessage()));
        }
        return Optional.empty();
    }

    private Worded scoreMode(Terms terms, GameLookup.Game game, List<Problem> problems) {
        boolean totals = terms.mode().equals("totals");
        NumberRule rule = totals ? TOTAL : SPREAD;
        if (totals) {
            // A line the score already passed would make Over a sure thing: it starts above the combined score.
            rule = rule.from(BigDecimal.valueOf(SportsOutcome.combinedScore(game, terms.includesOvertime())).add(HALF));
        }
        Optional<BigDecimal> market = lines.gameLine(game.id(), totals ? "total" : "spread",
                game.status() == GameStatus.LIVE, clock.instant());
        rule = market.isPresent() ? rule.suggesting(toStep(market.get()), FROM_LINES)
                : rule.waitingAt(DEFAULT_LINES.get(game.league()).get(terms.mode()));
        BigDecimal line = terms.line() == null ? rule.suggested() : terms.line();
        if (line == null) {
            problems.add(new Problem("line", "Set a line."));
            return new Worded(null, List.of(), rule, List.of(), null);
        }
        if (!rule.allows(line)) {
            problems.add(new Problem("line", line.compareTo(rule.min()) < 0 && totals && rule.min().compareTo(HALF) > 0
                    ? "The line must be above the current combined score."
                    : lineMessage(rule, line)));
        }
        ObjectNode config = json.createObjectNode().put("line", line);
        var worded = SportsProposalService.terms(terms.mode(), line, game.home().abbreviation(),
                game.away().abbreviation());
        return new Worded(worded.question(), worded.choices(), rule, List.of(), config);
    }

    private Worded playerMode(Terms terms, GameLookup.Game game, int playerCount, List<Problem> problems) {
        boolean king = terms.mode().equals(SportsProposalService.KING);
        // Player Props has one stat; King Of The Hill one per player (they may differ).
        List<String> statKeys = king ? terms.stats() : terms.stat() == null ? List.of() : List.of(terms.stat());
        if (statKeys.isEmpty() || statKeys.stream().anyMatch(key -> key == null || key.isBlank())) {
            problems.add(new Problem("stat", "Pick a stat."));
            return new Worded(null, List.of(), null, List.of(), null);
        }
        if (statKeys.stream().anyMatch(key -> !PlayerStatsLookup.isStat(game.league(), key))) {
            problems.add(new Problem("stat", "That stat isn't offered for this game. Pick another."));
            return new Worded(null, List.of(), null, List.of(), null);
        }
        List<PlayerStatsLookup.GamePlayer> picked = new ArrayList<>();
        for (String id : terms.players()) {
            Optional<PlayerStatsLookup.GamePlayer> player = players.player(game.id(), id);
            if (player.isEmpty()) {
                problems.add(new Problem("players", "That player isn't in this game. Pick another."));
                return new Worded(null, List.of(), null, List.of(), null);
            }
            picked.add(player.get());
        }
        if (picked.stream().map(PlayerStatsLookup.GamePlayer::id).distinct().count() != picked.size()) {
            problems.add(new Problem("players", "Pick two different players."));
            return new Worded(null, List.of(), null, List.of(), null);
        }
        if (picked.size() > playerCount) {
            problems.add(new Problem("players", playerCount == 1 ? "Pick one player." : "Pick two players."));
            return new Worded(null, List.of(), null, List.of(), null);
        }
        if (statKeys.size() > Math.max(1, playerCount)) {
            problems.add(new Problem("stat", "Pick a stat for each player."));
            return new Worded(null, List.of(), null, List.of(), null);
        }
        Map<String, Map<String, Double>> averages = players.seasonAverages(
                picked.stream().map(PlayerStatsLookup.GamePlayer::id).toList());
        if (!king) return playerProps(terms, game, picked, statKeys.getFirst(), averages, problems);
        return kingOfTheHill(terms, game, picked, statKeys, averages, playerCount, problems);
    }

    private Worded playerProps(Terms terms, GameLookup.Game game, List<PlayerStatsLookup.GamePlayer> picked,
            String stat, Map<String, Map<String, Double>> averages, List<Problem> problems) {
        if (picked.isEmpty()) {
            // No line until there's a player: it starts above their number.
            problems.add(new Problem("players", "Pick a player."));
            return new Worded(null, List.of(), null, List.of(), null);
        }
        PlayerStatsLookup.GamePlayer player = picked.getFirst();
        // Above the player's current number. The median sportsbook line while it's fresh, else their season average
        // (as a .5 line), else none.
        NumberRule rule = PROP.from(BigDecimal.valueOf(player.stat(stat)).add(HALF));
        Optional<BigDecimal> market = lines.propLine(game.id(), player.id(), stat,
                game.status() == GameStatus.LIVE, clock.instant());
        Double average = averages.getOrDefault(player.id(), Map.of()).get(stat);
        rule = market.isPresent() ? rule.suggesting(toStep(market.get()), FROM_LINES)
                : average != null ? rule.suggesting(BigDecimal.valueOf(Math.floor(average)).add(HALF), FROM_AVERAGE)
                : rule.waitingAt(rule.min());
        BigDecimal line = terms.line() == null ? rule.suggested() : terms.line();
        if (line == null) {
            problems.add(new Problem("line", "Set a line."));
            return new Worded(null, List.of(), rule, List.of(), null);
        }
        if (!rule.allows(line)) {
            problems.add(new Problem("line", line.compareTo(rule.min()) < 0 && line.compareTo(PROP.min()) >= 0
                    ? "The line must be above the player's current number."
                    : lineMessage(rule, line)));
        }
        String name = names(picked).getFirst();
        String label = PlayerStatsLookup.label(game.league(), stat).toLowerCase(java.util.Locale.ROOT);
        ObjectNode config = json.createObjectNode().put("line", line).put("stat", stat);
        config.set("players", json.valueToTree(List.of(player.id())));
        return new Worded(name + " " + label + ": over or under " + line.stripTrailingZeros().toPlainString() + "?",
                List.of("Over", "Under"), rule, List.of(), config);
    }

    private Worded kingOfTheHill(Terms terms, GameLookup.Game game, List<PlayerStatsLookup.GamePlayer> picked,
            List<String> statKeys, Map<String, Map<String, Double>> averages, int playerCount,
            List<Problem> problems) {
        // Each player's stat: the second follows the first's until it's set.
        List<String> statOf = new ArrayList<>();
        for (int i = 0; i < picked.size(); i++) statOf.add(statKeys.get(Math.min(i, statKeys.size() - 1)));
        List<NumberRule> rules = new ArrayList<>();
        for (int i = 0; i < picked.size(); i++) {
            rules.add(TARGET.from(BigDecimal.valueOf(picked.get(i).stat(statOf.get(i))).add(ONE)));
        }
        // Suggested targets: the season average, rounded. With one stat for both, one shared target that suits both
        // (the higher of the two); with different stats, each player's own.
        // Without an average for one of them, the lowest allowed target (no source).
        boolean shared = statOf.stream().distinct().count() <= 1;
        BigDecimal sharedSuggestion = null;
        boolean allAverages = true;
        for (int i = 0; i < picked.size(); i++) {
            allAverages &= hasAverage(averages, picked.get(i), statOf.get(i));
            if (!shared) continue;
            BigDecimal own = suggestion(rules.get(i), averages, picked.get(i), statOf.get(i));
            sharedSuggestion = sharedSuggestion == null ? own : sharedSuggestion.max(own);
        }
        for (int i = 0; i < rules.size(); i++) {
            boolean averaged = shared ? allAverages : hasAverage(averages, picked.get(i), statOf.get(i));
            rules.set(i, rules.get(i).suggesting(shared ? sharedSuggestion
                    : suggestion(rules.get(i), averages, picked.get(i), statOf.get(i)),
                    averaged ? FROM_AVERAGE : null));
        }
        if (picked.size() < playerCount) {
            problems.add(new Problem("players", "Pick two players."));
            return new Worded(null, List.of(), null, List.copyOf(rules), null);
        }
        List<BigDecimal> targets = terms.targets().size() == picked.size() ? terms.targets()
                : rules.stream().map(NumberRule::suggested).toList();
        for (int i = 0; i < targets.size(); i++) {
            NumberRule rule = rules.get(i);
            BigDecimal target = targets.get(i);
            if (rule.allows(target)) continue;
            problems.add(new Problem("targets", target.compareTo(rule.min()) < 0 && target.compareTo(TARGET.min()) >= 0
                    && target.stripTrailingZeros().scale() <= 0
                    ? "Each target must be above that player's current number."
                    : target.stripTrailingZeros().scale() > 0 ? "Targets are whole numbers."
                    : "Pick a target from " + TARGET.min() + " to " + TARGET.max() + "."));
            break;
        }
        List<String> labels = statOf.stream()
                .map(key -> PlayerStatsLookup.label(game.league(), key).toLowerCase(java.util.Locale.ROOT)).toList();
        List<Integer> whole = targets.stream().map(target -> target.setScale(0, RoundingMode.FLOOR).intValue()).toList();
        var worded = SportsProposalService.kingTerms(labels, names(picked), whole);
        ObjectNode config = json.createObjectNode();
        config.set("players", json.valueToTree(picked.stream().map(PlayerStatsLookup.GamePlayer::id).toList()));
        config.set("targets", json.valueToTree(whole));
        config.set("stats", json.valueToTree(statOf));
        return new Worded(worded.question(), worded.choices(), null, List.copyOf(rules), config);
    }

    private static boolean hasAverage(Map<String, Map<String, Double>> averages, PlayerStatsLookup.GamePlayer player,
            String stat) {
        return averages.getOrDefault(player.id(), Map.of()).get(stat) != null;
    }

    /**
     * A median line on the 0.5 grid lines use: the nearest point, and a median halfway between two (an even count of
     * books) goes to the one ending in .5, which can't push.
     */
    static BigDecimal toStep(BigDecimal median) {
        BigDecimal doubled = median.multiply(BigDecimal.TWO);
        BigDecimal down = doubled.setScale(0, RoundingMode.FLOOR);
        BigDecimal fraction = doubled.subtract(down);
        int compare = fraction.compareTo(HALF);
        BigDecimal pick = compare < 0 ? down : compare > 0 ? down.add(ONE)
                // Exactly between: the odd one of the two (an odd count of halves ends in .5).
                : down.remainder(BigDecimal.TWO).signum() != 0 ? down : down.add(ONE);
        return pick.divide(BigDecimal.TWO).stripTrailingZeros();
    }

    private static BigDecimal suggestion(NumberRule rule, Map<String, Map<String, Double>> averages,
            PlayerStatsLookup.GamePlayer player, String stat) {
        Double average = averages.getOrDefault(player.id(), Map.of()).get(stat);
        return average == null ? rule.min() : BigDecimal.valueOf(Math.round(average)).max(rule.min());
    }

    private static String lineMessage(NumberRule rule, BigDecimal line) {
        if (line.compareTo(rule.min()) < 0 || line.compareTo(rule.max()) > 0) {
            return "Pick a line from " + plain(rule.min()) + " to " + plain(rule.max()) + ".";
        }
        return "Pick a line that ends in .0 or .5.";
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /** Display names as choices; two players with the same name are told apart by team. */
    static List<String> names(List<PlayerStatsLookup.GamePlayer> players) {
        List<String> names = players.stream().map(PlayerStatsLookup.GamePlayer::name).toList();
        if (names.size() == 2 && names.get(0).equalsIgnoreCase(names.get(1))) {
            return players.stream().map(player -> player.name() + " (" + player.team() + ")").toList();
        }
        return names;
    }
}
