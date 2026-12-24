package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.StatLine;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * King Of The Hill's target without a line: the stat's floor, never under the current number. With a line it's the
 * next whole number above it ({@code SportsBetIntegrationTest}).
 */
class KingOfTheHillTargetTest {
    private static SportsDraftService.NumberRule above(int current) {
        return SportsDraftService.TARGET.from(BigDecimal.valueOf(current + 1L));
    }

    @Test
    void everyStatHasAFloor() {
        StatLine.STATS.values().forEach(stats -> stats.forEach(stat ->
                assertThat(KingOfTheHillMode.TARGET_FLOORS).containsKey(stat.key())));
    }

    @Test
    void anEarlyOrBenchTargetStartsAtTheFloor() {
        assertThat(KingOfTheHillMode.floor(above(0), "points")).isEqualByComparingTo("10");
        assertThat(KingOfTheHillMode.floor(above(0), "passing_yards")).isEqualByComparingTo("150");
        assertThat(KingOfTheHillMode.floor(above(0), "touchdowns")).isEqualByComparingTo("1");
    }

    @Test
    void theCurrentNumberWinsAboveTheFloor() {
        assertThat(KingOfTheHillMode.floor(above(30), "points")).isEqualByComparingTo("31");
        assertThat(KingOfTheHillMode.floor(above(7), "rebounds")).isEqualByComparingTo("8");
    }
}
