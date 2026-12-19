package com.p2picks.app.bets;

import com.p2picks.app.sports.League;
import com.p2picks.app.sports.SportsPlans;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sports bets start counting a moment after lock (owner decisions, 2026-12-03; security audit P2-CR1). The feed trails
 * the real game by up to a poll or so, so a score made just before lock can first show up just after it, and someone
 * watching a faster picture could bet on it. What happens while a bet is open is fine; only the seconds around lock
 * matter. So each sports bet starts at lock + {@link #delay()}: how far the stored scores and stats can trail a live
 * game in the bet's league ({@link SportsPlans#liveRefresh(League)}: its live cadence, or its budget when that is
 * slower), times {@code pvpicks.sports.lock-delay-multiplier} (default 1; production 3). Everyone on a bet gets the
 * same window; a league on a lower plan (the NFL off-season) waits longer without slowing the other:
 * <ul>
 *   <li>nothing is decided inside the window (an interrupted game still washes at once);</li>
 *   <li>Next Score's starting point is the end of the window, so a score first seen inside it doesn't count;</li>
 *   <li>a game the feed shows over by then washes, whatever the mode ({@link #endedByStart});</li>
 *   <li>a line or target the feed shows reached by then washes ({@link #reachedAroundLock}).</li>
 * </ul>
 */
@Component
class LiveBetWindow {
    static final String LINE_AROUND_LOCK = "Line reached around lock";
    static final String TARGET_AROUND_LOCK = "Target reached around lock";
    static final String GAME_ENDED_AROUND_LOCK = "Game ended around lock";

    /**
     * Whether the feed showed the game over by the bet's start (or, with overtime off, regulation over): the result was
     * settled before or right around lock, a sure thing for anyone who saw it first, whatever the mode or side (owner
     * decision, 2026-12-03). {@code finalAt} is when the feed first showed Final; {@code overtimeStart} when it first
     * showed an overtime period.
     */
    static boolean endedByStart(Instant finalAt, Instant overtimeStart, boolean includesOvertime, Instant start) {
        if (finalAt != null && !finalAt.isAfter(start)) return true;
        return !includesOvertime && overtimeStart != null && !overtimeStart.isAfter(start);
    }

    private final Map<League, Duration> delays = new EnumMap<>(League.class);

    @Autowired
    LiveBetWindow(SportsPlans plans, @Value("${pvpicks.sports.lock-delay-multiplier:1}") double multiplier) {
        this(plans::liveRefresh, multiplier);
    }

    /** The same refresh for every league (tests). */
    LiveBetWindow(Duration refresh, double multiplier) {
        this(league -> refresh, multiplier);
    }

    LiveBetWindow(Function<League, Duration> refresh, double multiplier) {
        for (League league : League.values()) delays.put(league, delay(refresh.apply(league), multiplier));
    }

    /** How far the feed can trail a live game times the multiplier: 5 s with 3 makes 15 s; 15 s with 1, 15 s. */
    static Duration delay(Duration refresh, double multiplier) {
        if (!(multiplier >= 0) || Double.isInfinite(multiplier)) {
            throw new IllegalArgumentException("pvpicks.sports.lock-delay-multiplier must be 0 or more");
        }
        return Duration.ofMillis(Math.round(refresh.toMillis() * multiplier));
    }

    Duration delay(League league) {
        return delays.get(league);
    }

    /**
     * When a bet on the league's game that locked at {@code lockedAt} starts counting (null while picks are open).
     * A bet whose game is gone (null league) waits the longest window.
     */
    Instant start(Instant lockedAt, League league) {
        if (lockedAt == null) return null;
        Duration delay = league != null ? delays.get(league)
                : delays.values().stream().max(Duration::compareTo).orElseThrow();
        return lockedAt.plus(delay);
    }

    /**
     * The wash for a line or target the feed shows reached by the bet's start: it may have been reached a moment
     * before lock. {@code combinedAtStart} is Totals' combined score then (null: not comparable, e.g. regulation
     * over with overtime off); {@code valueAtStart} gives a player's stat then.
     */
    static Optional<String> reachedAroundLock(SportsOutcome.Terms terms, Integer combinedAtStart,
            ToIntFunction<String> valueAtStart) {
        switch (terms.mode()) {
            case "totals" -> {
                if (combinedAtStart != null && BigDecimal.valueOf(combinedAtStart).compareTo(terms.line()) >= 0) {
                    return Optional.of(LINE_AROUND_LOCK);
                }
            }
            case "player_props", "king_of_the_hill" -> {
                for (String player : terms.players()) {
                    if (BigDecimal.valueOf(valueAtStart.applyAsInt(player)).compareTo(terms.targetFor(player)) >= 0) {
                        return Optional.of(terms.mode().equals("player_props") ? LINE_AROUND_LOCK : TARGET_AROUND_LOCK);
                    }
                }
            }
            default -> {
                // Spreads and Next Score have no line to reach early (Next Score moves its start instead).
            }
        }
        return Optional.empty();
    }
}
