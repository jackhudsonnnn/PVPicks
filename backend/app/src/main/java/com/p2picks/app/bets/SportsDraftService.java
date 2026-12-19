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
public class SportsDraftService implements SportsMode.Drafting {
    static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal ONE = BigDecimal.ONE;
    static final NumberRule TOTAL = NumberRule.of(HALF, new BigDecimal("999.5"), HALF);
    static final NumberRule SPREAD = NumberRule.of(new BigDecimal("-99.5"), new BigDecimal("99.5"), HALF);
    static final NumberRule PROP = NumberRule.of(HALF, new BigDecimal("999.5"), HALF);
    static final NumberRule TARGET = NumberRule.of(ONE, new BigDecimal("999"), ONE);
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
        SportsMode definition = SportsModes.of(mode);
        int playerCount = definition.shape().players();
        List<Problem> problems = new ArrayList<>();
        Optional<GameLookup.Game> found = terms.gameId() == null ? Optional.empty() : games.find(terms.gameId());
        if (found.isEmpty()) {
            problems.add(new Problem("game", "Pick a game."));
            return new Draft(mode, terms.gameId(), null, List.of(), problems, null, List.of(), playerCount, null,
                    null);
        }
        GameLookup.Game game = found.get();
        gameProblem(definition, terms.includesOvertime(), game).ifPresent(problems::add);
        SportsMode.Worded worded = definition.draft(this, terms, game, problems);
        BetLiveStats.Live preview = worded.question() == null ? null : liveStats
                .preview(mode, game.id(), worded.config(), definition.overtimeSetting() && terms.includesOvertime())
                .orElse(null);
        NumberRule line = worded.line();
        BigDecimal projected = line != null && FROM_LINES.equals(line.source()) ? line.suggested() : null;
        return new Draft(mode, game.id(), worded.question(), worded.choices(), List.copyOf(problems), line,
                worded.targets(), playerCount, preview, projected);
    }

    @Override
    public Optional<BigDecimal> gameLine(GameLookup.Game game, String market) {
        return lines.gameLine(game.id(), market, game.status() == GameStatus.LIVE, clock.instant());
    }

    @Override
    public Optional<BigDecimal> propLine(GameLookup.Game game, String playerId, String stat) {
        return lines.propLine(game.id(), playerId, stat, game.status() == GameStatus.LIVE, clock.instant());
    }

    @Override
    public Optional<PlayerStatsLookup.GamePlayer> player(String gameId, String playerId) {
        return players.player(gameId, playerId);
    }

    @Override
    public Map<String, Map<String, Double>> seasonAverages(List<String> playerIds) {
        return players.seasonAverages(playerIds);
    }

    @Override
    public ObjectNode object() {
        return json.createObjectNode();
    }

    /**
     * Whether the mode exists for the league and the league's data plan includes what it's settled from
     * ({@link SportsMode#settledFrom}).
     */
    boolean offers(String mode, League league) {
        SportsMode definition = SportsModes.of(mode);
        return definition.leagues().contains(league) && plans.offers(league, definition.settledFrom());
    }

    /** The leagues whose games offer the mode now, for the mode list. */
    List<String> leagues(String mode) {
        return java.util.Arrays.stream(League.values()).filter(league -> offers(mode, league)).map(League::name)
                .toList();
    }

    /** Why the game can't take this bet now, if it can't (the proposal refuses it with the same message). */
    private Optional<Problem> gameProblem(SportsMode mode, boolean includesOvertime, GameLookup.Game game) {
        if (game.status() != GameStatus.SCHEDULED && game.status() != GameStatus.LIVE) {
            return Optional.of(new Problem("game", new BetProposalWriter.ModeUnavailable().getMessage()));
        }
        if (!offers(mode.id(), game.league())) {
            return Optional.of(new Problem("game", game.league() + " games don't offer this mode right now. "
                    + "Pick another game or mode."));
        }
        GameLookup.Moment now = games.at(game.id(), clock.instant()).orElse(null);
        if (now == null) return Optional.empty();
        if (now.decided()) return Optional.of(new Problem("game", new BetProposalWriter.ResultSettled(false).getMessage()));
        boolean regulationOnly = mode.overtimeSetting() && !includesOvertime;
        if (regulationOnly && now.regulationOver()) {
            return Optional.of(new Problem("game", new BetProposalWriter.ResultSettled(true).getMessage()));
        }
        return Optional.empty();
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

    static String lineMessage(NumberRule rule, BigDecimal line) {
        if (line.compareTo(rule.min()) < 0 || line.compareTo(rule.max()) > 0) {
            return "Pick a line from " + plain(rule.min()) + " to " + plain(rule.max()) + ".";
        }
        return "Pick a line that ends in .0 or .5.";
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
