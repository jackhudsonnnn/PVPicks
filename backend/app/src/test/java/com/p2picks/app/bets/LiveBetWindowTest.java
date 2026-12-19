package com.p2picks.app.bets;

import com.p2picks.app.sports.League;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The window after lock before a sports bet counts, and the line check at its end. */
class LiveBetWindowTest {
    @Test
    void theDelayIsTheLiveRefreshTimesTheMultiplier() {
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(15), 1)).hasSeconds(15);
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(5), 3)).as("GOAT in production").hasSeconds(15);
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(15), 2)).hasSeconds(30);
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(15), 0)).isZero();
        assertThat(LiveBetWindow.delay(Duration.ofSeconds(10), 1.5)).hasSeconds(15);
        assertThatThrownBy(() -> LiveBetWindow.delay(Duration.ofSeconds(15), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LiveBetWindow.delay(Duration.ofSeconds(15), Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        Instant lock = Instant.parse("2026-12-03T20:00:00Z");
        assertThat(new LiveBetWindow(Duration.ofSeconds(15), 1).start(lock, League.NBA))
                .isEqualTo(lock.plusSeconds(15));
        assertThat(new LiveBetWindow(Duration.ofSeconds(15), 1).start(null, League.NBA)).as("picks open").isNull();
    }

    @Test
    void eachLeagueWaitsOutItsOwnFeed() {
        // GOAT NBA and the NFL on Free in its off-season, production's multiplier.
        LiveBetWindow window = new LiveBetWindow(
                league -> league == League.NBA ? Duration.ofSeconds(5) : Duration.ofSeconds(60), 3);
        Instant lock = Instant.parse("2026-12-03T20:00:00Z");
        assertThat(window.start(lock, League.NBA)).as("not slowed by the NFL").isEqualTo(lock.plusSeconds(15));
        assertThat(window.start(lock, League.NFL)).isEqualTo(lock.plusSeconds(180));
        assertThat(window.start(lock, null)).as("game gone: the longest window").isEqualTo(lock.plusSeconds(180));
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

    private static final Instant LOCK = Instant.parse("2026-12-03T20:00:00Z");

    private static java.util.Optional<String> around(SportsBet bet, FakeTimeline timeline) {
        return bet.definition().reachedAroundLock(bet, LOCK, timeline);
    }

    /** The combined score {@code home + away} seen at {@code period} just before the start. */
    private static FakeTimeline scored(Integer period, int home, int away) {
        FakeTimeline timeline = new FakeTimeline();
        timeline.scores.add(new com.p2picks.app.sports.PlayerStatsLookup.ScoreUpdate(LOCK.minusSeconds(5), period,
                home, away));
        return timeline;
    }

    /** Ben's target, then Ann's. */
    private static SportsBet king(int ben, int ann) {
        return Bets.king(List.of("ben", "ann"), List.of("points", "points"), List.of(ben, ann), true,
                List.of("Ben", "Ann", "Neither"), LOCK);
    }

    @Test
    void aLineOrTargetReachedByTheStartWashes() {
        SportsBet total = Bets.score("totals", "210.5", false, List.of("Over", "Under"));
        assertThat(around(total, scored(4, 111, 100))).hasValue(LiveBetWindow.LINE_AROUND_LOCK);
        assertThat(around(total, scored(4, 110, 100))).isEmpty();
        assertThat(around(total, scored(5, 111, 100)))
                .as("regulation over with overtime off: judged at lock").isEmpty();
        assertThat(around(total, new FakeTimeline())).as("no score yet").isEmpty();
        // Ann has 25 points by the start, Ben 12.
        FakeTimeline points = new FakeTimeline().player("ann", 30, 25, null).player("ben", 15, 12, null);
        assertThat(around(Bets.props("ann", "points", "24.5", true, LOCK), points))
                .hasValue(LiveBetWindow.LINE_AROUND_LOCK);
        assertThat(around(Bets.props("ben", "points", "24.5", true, LOCK), points)).isEmpty();
        assertThat(around(king(20, 20), points)).hasValue(LiveBetWindow.TARGET_AROUND_LOCK);
        assertThat(around(king(13, 26), points)).as("each player against their own target").isEmpty();
        assertThat(around(king(12, 26), points)).hasValue(LiveBetWindow.TARGET_AROUND_LOCK);
        assertThat(around(Bets.score("spreads", "4.5", true, List.of("BOS", "NYK")), scored(4, 300, 0)))
                .as("a spread has nothing to reach").isEmpty();
    }
}
