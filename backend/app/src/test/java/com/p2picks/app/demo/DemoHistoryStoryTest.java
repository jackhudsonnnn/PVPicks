package com.p2picks.app.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/**
 * The demo history resolves its bets as of now, so it leaves out an evening whose story isn't over yet: just after
 * midnight in New York, yesterday's late games still run (it used to leave their score bets pending at night).
 */
class DemoHistoryStoryTest {
    private static Instant newYork(String time) {
        return LocalDateTime.parse(time).atZone(BotMind.NEW_YORK).toInstant();
    }

    @Test
    void aLateEveningIsLeftOutUntilItsGamesAndQuestionsAreDone() {
        Instant lateEvening = newYork("2026-12-21T23:00");
        assertThat(DemoHistory.storyOver(lateEvening, newYork("2026-12-22T00:30"))).isFalse();
        assertThat(DemoHistory.storyOver(lateEvening, newYork("2026-12-22T04:59"))).isFalse();
        assertThat(DemoHistory.storyOver(lateEvening, newYork("2026-12-22T05:00"))).isTrue();
    }

    @Test
    void anEarlyEveningIsInByMidnight() {
        assertThat(DemoHistory.storyOver(newYork("2026-12-21T18:00"), newYork("2026-12-22T00:01"))).isTrue();
    }
}
