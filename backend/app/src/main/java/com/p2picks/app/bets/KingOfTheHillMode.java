package com.p2picks.app.bets;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * King Of The Hill: two players, each with their own stat and target; the first to reach theirs wins, else Neither.
 * Decided as soon as someone reaches their target (or after Final, for Neither). With "Overtime counts" off, a target
 * reached in overtime doesn't count. Targets come from season averages (owner decision, 2026-12-19).
 */
final class KingOfTheHillMode extends PlayerMode {
    static final String SAME_UPDATE = "Both reached it in the same update";

    @Override
    public String id() {
        return "king_of_the_hill";
    }

    @Override
    public Shape shape() {
        return new Shape(2, false, false, true, true);
    }

    @Override
    String targetLabel() {
        return "Target";
    }

    @Override
    String aroundLock() {
        return LiveBetWindow.TARGET_AROUND_LOCK;
    }

    @Override
    public Worded draft(Drafting drafting, SportsDraftService.Terms terms, GameLookup.Game game,
            List<SportsDraftService.Problem> problems) {
        // One stat per player (they may differ).
        List<String> statKeys = terms.stats();
        Picked found = pick(drafting, statKeys, terms, game, problems);
        if (found == null) return Worded.incomplete(null, List.of());
        List<PlayerStatsLookup.GamePlayer> picked = found.players();
        // Each player's stat: the second follows the first's until it's set.
        List<String> statOf = new ArrayList<>();
        for (int i = 0; i < picked.size(); i++) statOf.add(statKeys.get(Math.min(i, statKeys.size() - 1)));
        List<SportsDraftService.NumberRule> rules = new ArrayList<>();
        for (int i = 0; i < picked.size(); i++) {
            rules.add(SportsDraftService.TARGET.from(BigDecimal.valueOf(picked.get(i).stat(statOf.get(i)))
                    .add(BigDecimal.ONE)));
        }
        // Suggested targets: the season average, rounded, but never under the stat's floor. With one stat for both, one
        // shared target that suits both (the higher of the two); with different stats, each player's own. Without an
        // average, the floor (no source); the source is the average only when the average set the number.
        boolean shared = statOf.stream().distinct().count() <= 1;
        BigDecimal sharedSuggestion = null;
        boolean allAveraged = true;
        for (int i = 0; i < picked.size(); i++) {
            Double average = found.average(picked.get(i), statOf.get(i));
            allAveraged &= average != null;
            if (!shared) continue;
            BigDecimal own = suggestion(rules.get(i), average, statOf.get(i));
            sharedSuggestion = sharedSuggestion == null ? own : sharedSuggestion.max(own);
        }
        // Shared, the source is the average when a player's average set the shared number.
        boolean sharedFromAverage = false;
        for (int i = 0; i < picked.size() && shared && allAveraged; i++) {
            Double average = found.average(picked.get(i), statOf.get(i));
            sharedFromAverage |= setsTarget(rules.get(i), average, statOf.get(i))
                    && BigDecimal.valueOf(Math.round(average)).compareTo(sharedSuggestion) == 0;
        }
        for (int i = 0; i < rules.size(); i++) {
            Double average = found.average(picked.get(i), statOf.get(i));
            boolean averaged = shared ? sharedFromAverage : setsTarget(rules.get(i), average, statOf.get(i));
            rules.set(i, rules.get(i).suggesting(
                    shared ? sharedSuggestion : suggestion(rules.get(i), average, statOf.get(i)),
                    averaged ? SportsDraftService.FROM_AVERAGE : null));
        }
        if (picked.size() < shape().players()) {
            problems.add(new SportsDraftService.Problem("players", "Pick two players."));
            return Worded.incomplete(null, rules);
        }
        List<BigDecimal> targets = terms.targets().size() == picked.size() ? terms.targets()
                : rules.stream().map(SportsDraftService.NumberRule::suggested).toList();
        BigDecimal lowest = SportsDraftService.TARGET.min();
        BigDecimal highest = SportsDraftService.TARGET.max();
        for (int i = 0; i < targets.size(); i++) {
            SportsDraftService.NumberRule rule = rules.get(i);
            BigDecimal target = targets.get(i);
            if (rule.allows(target)) continue;
            boolean whole = target.stripTrailingZeros().scale() <= 0;
            problems.add(new SportsDraftService.Problem("targets",
                    target.compareTo(rule.min()) < 0 && target.compareTo(lowest) >= 0 && whole
                            ? "Each target must be above that player's current number."
                            : !whole ? "Targets are whole numbers."
                            : "Pick a target from " + lowest + " to " + highest + "."));
            break;
        }
        List<String> labels = statOf.stream()
                .map(key -> PlayerStatsLookup.label(game.league(), key).toLowerCase(Locale.ROOT)).toList();
        List<Integer> wholeTargets = targets.stream().map(t -> t.setScale(0, RoundingMode.FLOOR).intValue()).toList();
        var worded = wording(labels, names(picked), wholeTargets);
        var config = drafting.object();
        var players = config.putArray("players");
        picked.forEach(player -> players.add(player.id()));
        var targetArray = config.putArray("targets");
        wholeTargets.forEach(targetArray::add);
        var stats = config.putArray("stats");
        statOf.forEach(stats::add);
        return new Worded(worded.question(), worded.choices(), null, List.copyOf(rules), config);
    }

    /**
     * The lowest target to suggest for each stat, so an early-game or bench player's suggestion isn't
     * "First to 1 point" (owner decision, 2026-12-22). Only the suggestion: a player can still set any target above the current number.
     */
    static final Map<String, Integer> TARGET_FLOORS = Map.of(
            "points", 10, "rebounds", 5, "assists", 5, "threes", 2, "stocks", 2,
            "passing_yards", 150, "rushing_yards", 40, "receiving_yards", 40, "receptions", 3, "touchdowns", 1);

    /** The suggested target: the rounded average, at least the stat's floor, and above the current number. */
    static BigDecimal suggestion(SportsDraftService.NumberRule rule, Double average, String stat) {
        BigDecimal floor = BigDecimal.valueOf(TARGET_FLOORS.getOrDefault(stat, 1));
        BigDecimal base = average == null ? floor : BigDecimal.valueOf(Math.round(average)).max(floor);
        return base.max(rule.min());
    }

    /** Whether the average sets the suggestion (not the floor, nor a current number already past it). */
    static boolean setsTarget(SportsDraftService.NumberRule rule, Double average, String stat) {
        return average != null
                && suggestion(rule, average, stat).compareTo(BigDecimal.valueOf(Math.round(average))) == 0;
    }

    /**
     * The question and choices. The choices are the names and Neither; the numbers are in the question only (owner
     * decision, 2026-12-09). One stat and target for both reads "First to 30 points: A or B?"; one stat with different
     * targets puts each player's own target in the question ("A (30)"); different stats put each player's target and
     * stat there ("A (30 points)").
     */
    static SportsProposalService.Terms wording(List<String> stats, List<String> names, List<Integer> targets) {
        List<String> choices = List.of(names.get(0), names.get(1), "Neither");
        if (!stats.get(0).equals(stats.get(1))) {
            String first = names.get(0) + " (" + targets.get(0) + " " + stats.get(0) + ")";
            String second = names.get(1) + " (" + targets.get(1) + " " + stats.get(1) + ")";
            return new SportsProposalService.Terms("First to their target: " + first + " or " + second + "?",
                    choices);
        }
        String stat = stats.get(0);
        if (targets.get(0).equals(targets.get(1))) {
            return new SportsProposalService.Terms("First to " + targets.get(0) + " " + stat + ": " + names.get(0)
                    + " or " + names.get(1) + "?", choices);
        }
        String first = names.get(0) + " (" + targets.get(0) + ")";
        String second = names.get(1) + " (" + targets.get(1) + ")";
        return new SportsProposalService.Terms("First to their " + stat + " target: " + first + " or " + second
                + "?", choices);
    }

    @Override
    public SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline) {
        SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
        if (interrupted != null) return interrupted;
        Instant cutoff = cutoff(bet, timeline);
        List<Racer> racers = racers(bet);
        // Each player races to their own target in their own stat.
        Instant first = reached(timeline, racers.get(0), cutoff);
        Instant second = reached(timeline, racers.get(1), cutoff);
        if (first != null || second != null) {
            if (first != null && first.equals(second)) return byPlays(bet, game, now, timeline, racers, cutoff, first);
            boolean firstWins = second == null || (first != null && first.isBefore(second));
            return bet.winner(firstWins ? 0 : 1);
        }
        if (!SportsOutcome.settledFinal(game, now)) return new SportsOutcome.Result.Wait();
        if (racers.stream().anyMatch(racer -> !timeline.played(racer.player()))) {
            return new SportsOutcome.Result.Wash(DID_NOT_PLAY);
        }
        return bet.winner(2);
    }

    /** The stats plays can count, by stat: what one scoring play of {@code points} adds (NBA only). */
    private static final Map<String, IntUnaryOperator> PLAY_STATS = Map.of(
            "points", points -> points,
            "threes", points -> points == 3 ? 1 : 0);
    private static final int REGULATION_PERIODS = 4;

    /**
     * Both players reached their targets in the same stats update ({@code observed}): the play-by-play tells who got
     * there first (owner decision, 2026-12-19: NBA points and threes, counted from scoring plays; other stats and the
     * NFL keep update timing). Each player's count from plays must reach what that update showed, so no basket the
     * stats saw is missing from the plays; until then the bet waits up to {@link SportsOutcome#PLAY_LAG} from the
     * update, and then washes as before. With "Overtime counts" off, overtime plays don't count.
     */
    private static SportsOutcome.Result byPlays(SportsBet bet, GameLookup.Game game, Instant now,
            GameTimeline timeline, List<Racer> racers, Instant cutoff, Instant observed) {
        SportsOutcome.Result wash = new SportsOutcome.Result.Wash(SAME_UPDATE);
        if (game.league() != League.NBA || !timeline.playsOffered()
                || racers.stream().anyMatch(racer -> !PLAY_STATS.containsKey(racer.stat()))) {
            return wash;
        }
        int[] counts = new int[racers.size()];
        Long[] reached = new Long[racers.size()];
        for (GameTimeline.Play play : timeline.plays()) {
            if (!play.scoring() || play.scoreValue() == null || play.participants().isEmpty()) continue;
            if (cutoff != null && play.period() != null && play.period() > REGULATION_PERIODS) continue;
            String scorer = play.participants().getFirst();
            for (int i = 0; i < racers.size(); i++) {
                Racer racer = racers.get(i);
                if (!racer.player().equals(scorer)) continue;
                counts[i] += PLAY_STATS.get(racer.stat()).applyAsInt(play.scoreValue());
                if (reached[i] == null && racer.target().compareTo(BigDecimal.valueOf(counts[i])) <= 0) {
                    reached[i] = play.order();
                }
            }
        }
        boolean complete = true;
        for (int i = 0; i < racers.size(); i++) {
            Racer racer = racers.get(i);
            // As the update showed it (the database keeps microseconds).
            int shown = timeline.valueBefore(racer.player(), racer.stat(), observed.plusNanos(1_000));
            complete &= reached[i] != null && counts[i] >= shown;
        }
        if (!complete) {
            return now.isBefore(observed.plus(SportsOutcome.PLAY_LAG)) ? new SportsOutcome.Result.Wait() : wash;
        }
        return bet.winner(reached[0] < reached[1] ? 0 : 1);
    }

    /** When the player reached the target, ignoring a time at or after the overtime cutoff. */
    private static Instant reached(GameTimeline timeline, Racer racer, Instant cutoff) {
        Instant at = timeline.firstReached(racer.player(), racer.stat(), racer.target().intValueExact());
        return at == null || (cutoff != null && !at.isBefore(cutoff)) ? null : at;
    }
}
