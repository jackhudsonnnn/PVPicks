package com.p2picks.app.bets;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.ToIntFunction;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sports bets start counting a moment after lock (owner decisions, 2026-12-03; security audit P2-CR1). The feed trails
 * the real game by up to a poll or so, so a score made just before lock can first show up just after it, and someone
 * watching a faster picture could bet on it. What happens while a bet is open is fine; only the seconds around lock
 * matter. So each sports bet starts at lock + {@link #delay()}: the slower of the score and stats polls, times
 * {@code pvpicks.sports.lock-delay-multiplier} (default 1):
 * <ul>
 *   <li>nothing is decided inside the window (an interrupted game still washes at once);</li>
 *   <li>Scorcerer's starting point is the end of the window, so a score first seen inside it doesn't count;</li>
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

    private final Duration delay;

    LiveBetWindow(@Value("${pvpicks.sports.poll-interval:PT60S}") Duration scores,
            @Value("${pvpicks.sports.stats.interval:PT20S}") Duration stats,
            @Value("${pvpicks.sports.lock-delay-multiplier:1}") double multiplier) {
        this.delay = delay(scores, stats, multiplier);
    }

    /** The slower poll times the multiplier: 15 s and 3 s polls with 1 make 15 s; with 2, 30 s. */
    static Duration delay(Duration scores, Duration stats, double multiplier) {
        if (!(multiplier >= 0) || Double.isInfinite(multiplier)) {
            throw new IllegalArgumentException("pvpicks.sports.lock-delay-multiplier must be 0 or more");
        }
        return Duration.ofMillis(Math.round(Math.max(scores.toMillis(), stats.toMillis()) * multiplier));
    }

    Duration delay() {
        return delay;
    }

    /** When a bet that locked at {@code lockedAt} starts counting (null while picks are open). */
    Instant start(Instant lockedAt) {
        return lockedAt == null ? null : lockedAt.plus(delay);
    }

    /**
     * The wash for a line or target the feed shows reached by the bet's start: it may have been reached a moment
     * before lock. {@code combinedAtStart} is Total Disaster's combined score then (null: not comparable, e.g. regulation
     * over with overtime off); {@code valueAtStart} gives a player's stat then.
     */
    static Optional<String> reachedAroundLock(SportsOutcome.Terms terms, Integer combinedAtStart,
            ToIntFunction<String> valueAtStart) {
        switch (terms.mode()) {
            case "total_disaster" -> {
                if (combinedAtStart != null && BigDecimal.valueOf(combinedAtStart).compareTo(terms.line()) >= 0) {
                    return Optional.of(LINE_AROUND_LOCK);
                }
            }
            case "prop_hunt", "king_of_the_hill" -> {
                for (String player : terms.players()) {
                    if (BigDecimal.valueOf(valueAtStart.applyAsInt(player)).compareTo(terms.targetFor(player)) >= 0) {
                        return Optional.of(terms.mode().equals("prop_hunt") ? LINE_AROUND_LOCK : TARGET_AROUND_LOCK);
                    }
                }
            }
            default -> {
                // Spreads, Either/Or and Scorcerer have no line to reach early (Scorcerer moves its start instead).
            }
        }
        return Optional.empty();
    }
}
