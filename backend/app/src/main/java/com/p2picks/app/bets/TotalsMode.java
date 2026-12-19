package com.p2picks.app.bets;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Totals: over or under the combined score. */
final class TotalsMode extends ScoreMode {
    /** Quarters in an NBA or NFL game; a later period is overtime. */
    private static final int REGULATION_PERIODS = 4;

    @Override
    public String id() {
        return "totals";
    }

    @Override
    SportsDraftService.NumberRule rule(GameLookup.Game game, boolean includesOvertime) {
        // A line the score already passed would make Over a sure thing: it starts above the combined score.
        return SportsDraftService.TOTAL.from(BigDecimal.valueOf(SportsOutcome.combinedScore(game, includesOvertime))
                .add(SportsDraftService.HALF));
    }

    @Override
    String market() {
        return "total";
    }

    @Override
    String belowFloor(SportsDraftService.NumberRule rule, BigDecimal line) {
        return line.compareTo(rule.min()) < 0 && rule.min().compareTo(SportsDraftService.HALF) > 0
                ? "The line must be above the current combined score." : null;
    }

    @Override
    SportsProposalService.Terms wording(BigDecimal line, String home, String away) {
        return new SportsProposalService.Terms(away + " + " + home + " combined: over or under "
                + line.stripTrailingZeros().toPlainString() + "?", List.of("Over", "Under"));
    }

    @Override
    int compare(int home, int away, BigDecimal line) {
        return BigDecimal.valueOf(home + away).compareTo(line);
    }

    @Override
    public List<Tracked> tracked(SportsBet bet, GameLookup.Game game, PlayerStatsLookup players) {
        return List.of(new Tracked("combined", "Combined score", game.away().abbreviation() + " + "
                + game.home().abbreviation() + (bet.includesOvertime() ? "" : ", regulation only"), line(bet), "Line"));
    }

    @Override
    public Map<String, Integer> values(SportsBet bet, GameLookup.Game game, GameTimeline timeline) {
        return Map.of("combined", game.home().score() == null ? 0
                : SportsOutcome.combinedScore(game, bet.includesOvertime()));
    }

    @Override
    public Optional<String> reachedAroundLock(SportsBet bet, Instant from, GameTimeline timeline) {
        Integer combined = combinedAt(timeline, from, bet.includesOvertime());
        return combined != null && BigDecimal.valueOf(combined).compareTo(line(bet)) >= 0
                ? Optional.of(LiveBetWindow.LINE_AROUND_LOCK) : Optional.empty();
    }

    /**
     * The combined score the feed showed at {@code at} (0 before any score). Null with overtime off once regulation
     * was over by then: that total was final before lock, and the lock wash judged it.
     */
    private static Integer combinedAt(GameTimeline timeline, Instant at, boolean includesOvertime) {
        PlayerStatsLookup.ScoreUpdate last = null;
        for (PlayerStatsLookup.ScoreUpdate update : timeline.scores()) {
            if (update.observedAt().isAfter(at)) break;
            last = update;
        }
        if (last == null) return 0;
        if (!includesOvertime && last.period() != null && last.period() > REGULATION_PERIODS) return null;
        return last.home() + last.away();
    }
}
