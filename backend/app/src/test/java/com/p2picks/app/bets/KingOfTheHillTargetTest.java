package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.StatLine;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** King Of The Hill's suggested target: the season average, never under the stat's floor or the current number. */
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
    void anEarlyOrBenchSuggestionStartsAtTheFloor() {
        assertThat(KingOfTheHillMode.suggestion(above(0), null, "points")).isEqualByComparingTo("10");
        assertThat(KingOfTheHillMode.suggestion(above(0), 0.4, "points")).isEqualByComparingTo("10");
        assertThat(KingOfTheHillMode.suggestion(above(0), null, "passing_yards")).isEqualByComparingTo("150");
        assertThat(KingOfTheHillMode.suggestion(above(0), 0.2, "touchdowns")).isEqualByComparingTo("1");
    }

    @Test
    void theAverageWinsAboveTheFloorAndTheCurrentNumberAboveBoth() {
        assertThat(KingOfTheHillMode.suggestion(above(4), 26.3, "points")).isEqualByComparingTo("26");
        assertThat(KingOfTheHillMode.suggestion(above(30), 26.3, "points")).isEqualByComparingTo("31");
        assertThat(KingOfTheHillMode.suggestion(above(7), null, "rebounds")).isEqualByComparingTo("8");
    }

    @Test
    void itsSeasonAvgOnlyWhenTheAverageSetIt() {
        assertThat(KingOfTheHillMode.setsTarget(above(4), 26.3, "points")).isTrue();
        assertThat(KingOfTheHillMode.setsTarget(above(30), 26.3, "points")).isFalse();
        assertThat(KingOfTheHillMode.setsTarget(above(0), 4.2, "points")).isFalse();
        assertThat(KingOfTheHillMode.setsTarget(above(0), null, "points")).isFalse();
    }
}
