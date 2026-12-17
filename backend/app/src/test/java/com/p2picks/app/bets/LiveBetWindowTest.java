package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The window after lock before a sports bet counts, and the line check at its end. */
class LiveBetWindowTest {
    @Test
    void theDelayIsTheSlowerPollTimesTheMultiplier() {
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(15), Duration.ofSeconds(3), 1)).hasSeconds(15);
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(5), Duration.ofSeconds(3), 1)).hasSeconds(5);
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(15), Duration.ofSeconds(3), 2)).hasSeconds(30);
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(5), Duration.ofSeconds(20), 1)).as("stats slower")
                .hasSeconds(20);
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(15), Duration.ofSeconds(3), 0)).isZero();
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(10), Duration.ofSeconds(3), 1.5)).hasSeconds(15);
        assertThatThrownBy(() -> LiveBetWindow.delay(Duration.ofSeconds(15), Duration.ofSeconds(3), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LiveBetWindow.delay(Duration.ofSeconds(15), Duration.ofSeconds(3), Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        Instant lock = Instant.parse("2026-12-03T20:00:00Z");
        assertThat(new LiveBetWindow(Duration.ofSeconds(15), Duration.ofSeconds(3), 1).start(lock))
                .isEqualTo(lock.plusSeconds(15));
    }

    @Test
    void aGameOverByTheStartIsASureThing() {
        Instant start = Instant.parse("2026-12-03T20:00:15Z");
        assertThat(LiveBetWindow.endedByStart(start.minusSeconds(10), null, true, start)).isTrue();
        assertThat(LiveBetWindow.endedByStart(start, null, true, start)).as("at the start counts").isTrue();
        assertThat(LiveBetWindow.endedByStart(start.plusSeconds(1), null, true, start)).isFalse();
        assertThat(LiveBetWindow.endedByStart(null, null, true, start)).isFalse();
        assertThat(LiveBetWindow.endedByStart(null, start.minusSeconds(5), false, start))
                .as("overtime off: regulation over by the start").isTrue();
        assertThat(LiveBetWindow.endedByStart(null, start.minusSeconds(5), true, start))
                .as("overtime counts: still playing").isFalse();
    }

    private static SportsOutcome.Terms terms(String mode, String line, List<String> players) {
        return new SportsOutcome.Terms(mode, new BigDecimal(line), true, List.of("Over", "Under"), "points", players,
                Instant.parse("2026-12-03T20:00:00Z"));
    }

    /** Ben's target, then Ann's. */
    private static SportsOutcome.Terms king(String ben, String ann) {
        return new SportsOutcome.Terms("king_of_the_hill", null, true, List.of("Ben", "Ann", "Neither"), null,
                List.of("ben", "ann"), Instant.parse("2026-12-03T20:00:00Z"),
                List.of(new BigDecimal(ben), new BigDecimal(ann)), List.of("points", "points"));
    }

    @Test
    void aLineOrTargetReachedByTheStartWashes() {
        assertThat(LiveBetWindow.reachedAroundLock(terms("totals", "210.5", List.of()), 211, p -> 0))
                .hasValue(LiveBetWindow.LINE_AROUND_LOCK);
        assertThat(LiveBetWindow.reachedAroundLock(terms("totals", "210.5", List.of()), 210, p -> 0)).isEmpty();
        assertThat(LiveBetWindow.reachedAroundLock(terms("totals", "210.5", List.of()), null, p -> 0))
                .as("regulation over with overtime off: judged at lock").isEmpty();
        Map<String, Integer> points = Map.of("ann", 25, "ben", 12);
        assertThat(LiveBetWindow.reachedAroundLock(terms("player_props", "24.5", List.of("ann")), null, points::get))
                .hasValue(LiveBetWindow.LINE_AROUND_LOCK);
        assertThat(LiveBetWindow.reachedAroundLock(terms("player_props", "24.5", List.of("ben")), null, points::get))
                .isEmpty();
        assertThat(LiveBetWindow.reachedAroundLock(king("20", "20"), null, points::get))
                .hasValue(LiveBetWindow.TARGET_AROUND_LOCK);
        assertThat(LiveBetWindow.reachedAroundLock(king("13", "26"), null, points::get))
                .as("each player against their own target").isEmpty();
        assertThat(LiveBetWindow.reachedAroundLock(king("12", "26"), null, points::get))
                .hasValue(LiveBetWindow.TARGET_AROUND_LOCK);
        assertThat(LiveBetWindow.reachedAroundLock(terms("spreads", "4.5", List.of()), 300, p -> 99))
                .as("a spread has nothing to reach").isEmpty();
    }
}
