package com.p2picks.app.bets;

import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A mode decided by the final score against a line: Totals and Spreads. The line goes in steps of 0.5, so a whole
 * line can push (a wash). The suggested line is the median sportsbook line while it's fresh; without one the slider
 * waits at a typical line for the league and the proposer sets it.
 */
abstract class ScoreMode implements SportsMode {
    static final Shape SHAPE = new Shape(0, true, false, false, false);
    /** Where an unset line's slider waits without a suggested line: NBA and NFL typical totals and spreads. */
    private static final Map<League, Map<String, BigDecimal>> DEFAULT_LINES = Map.of(
            League.NBA, Map.of("totals", new BigDecimal("224.5"), "spreads", new BigDecimal("-5.5")),
            League.NFL, Map.of("totals", new BigDecimal("45.5"), "spreads", new BigDecimal("-3.5")));

    @Override
    public FeedDataset settledFrom() {
        return FeedDataset.GAMES;
    }

    @Override
    public Shape shape() {
        return SHAPE;
    }

    /** The line's allowed values on {@code game} before any suggestion (Totals start above the combined score). */
    abstract SportsDraftService.NumberRule rule(GameLookup.Game game, boolean includesOvertime);

    /** The sportsbook market the suggestion comes from: "total" or "spread". */
    abstract String market();

    /** The question and choices; the first choice is "over" or, in Spreads, the away side. */
    abstract SportsProposalService.Terms wording(BigDecimal line, String home, String away);

    /** The problem for a line below the rule's floor, when the floor isn't the plain minimum. */
    String belowFloor(SportsDraftService.NumberRule rule, BigDecimal line) {
        return null;
    }

    /**
     * Compares the final (or regulation) score against the line: positive for the first choice, negative for the
     * second, 0 for a push.
     */
    abstract int compare(int home, int away, BigDecimal line);

    @Override
    public Optional<BigDecimal> marketLine(SportsBet bet, GameLookup.Game game, MarketLookup lines) {
        return lines.gameLine(game, market()).map(SportsDraftService::toStep);
    }

    static BigDecimal line(SportsBet bet) {
        return bet.config().path("line").decimalValue();
    }

    @Override
    public Worded draft(Drafting drafting, SportsDraftService.Terms terms, GameLookup.Game game,
            List<SportsDraftService.Problem> problems) {
        SportsDraftService.NumberRule rule = rule(game, terms.includesOvertime());
        Optional<BigDecimal> market = drafting.gameLine(game, market());
        rule = market.isPresent()
                ? rule.suggesting(SportsDraftService.toStep(market.get()), SportsDraftService.FROM_LINES)
                : rule.waitingAt(DEFAULT_LINES.get(game.league()).get(id()));
        BigDecimal line = terms.line() == null ? rule.suggested() : terms.line();
        if (line == null) {
            problems.add(new SportsDraftService.Problem("line", "Set a line."));
            return Worded.incomplete(rule, List.of());
        }
        if (!rule.allows(line)) {
            String floor = belowFloor(rule, line);
            problems.add(new SportsDraftService.Problem("line",
                    floor != null ? floor : SportsDraftService.lineMessage(rule, line)));
        }
        var worded = wording(line, game.home().abbreviation(), game.away().abbreviation());
        return new Worded(worded.question(), worded.choices(), rule, List.of(), drafting.object().put("line", line));
    }

    @Override
    public SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline) {
        SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
        if (interrupted != null) return interrupted;
        if (!SportsOutcome.settledFinal(game, now)) return new SportsOutcome.Result.Wait();
        Integer home = bet.includesOvertime() ? game.home().score() : game.home().regulationScore();
        Integer away = bet.includesOvertime() ? game.away().score() : game.away().regulationScore();
        if (home == null || away == null) return new SportsOutcome.Result.Wait();
        int compare = compare(home, away, line(bet));
        return compare > 0 ? bet.winner(0) : compare < 0 ? bet.winner(1) : new SportsOutcome.Result.Wash("Push");
    }
}
