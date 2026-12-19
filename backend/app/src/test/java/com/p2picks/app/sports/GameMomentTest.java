package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** When the stored clock shows regulation, or the result, already settled before the feed says Final. */
class GameMomentTest {
    private static GameLookup.Moment live(int period, String clock, int home, int away) {
        return new GameLookup.Moment(GameStatus.LIVE, period, clock, home, away);
    }

    @Test
    void aRunOutClockIsTheEndOfAPeriod() {
        for (String clock : new String[] {"Q4 0:00", "Q4 0.0", "0:00", "00:00", "Q4 0", "End of 4th Qtr", "End Q4",
                "4th Quarter End"}) {
            assertThat(live(4, clock, 1, 0).endOfPeriod()).as(clock).isTrue();
        }
        for (String clock : new String[] {"Q4 11:56", "Q4 10:00", "Q4 0:01", "Q4 0.4", "4th Qtr", "Halftime", ""}) {
            assertThat(live(4, clock, 1, 0).endOfPeriod()).as(clock).isFalse();
        }
        assertThat(live(4, null, 1, 0).endOfPeriod()).isFalse();
    }

    @Test
    void regulationIsOverAtTheEndOfTheFourthOrInOvertime() {
        assertThat(live(4, "Q4 0:00", 100, 100).regulationOver()).isTrue();
        assertThat(live(5, "OT 4:12", 102, 100).regulationOver()).isTrue();
        assertThat(live(4, "Q4 0:12", 100, 100).regulationOver()).isFalse();
        assertThat(live(3, "Q3 0:00", 70, 60).regulationOver()).as("the end of the third").isFalse();
        assertThat(new GameLookup.Moment(GameStatus.SCHEDULED, null, null, null, null).regulationOver()).isFalse();
    }

    @Test
    void theResultIsDecidedWhenAPeriodFromTheFourthOnEndsWithOneSideAhead() {
        assertThat(live(4, "Q4 0:00", 101, 99).decided()).isTrue();
        assertThat(live(5, "OT 0:00", 110, 108).decided()).isTrue();
        assertThat(live(4, "Q4 0:00", 100, 100).decided()).as("tied: overtime comes").isFalse();
        assertThat(live(4, "Q4 0:30", 101, 99).decided()).isFalse();
        assertThat(new GameLookup.Moment(GameStatus.FINAL, null, null, 101, 99).decided()).isTrue();
    }
}
