package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** A median sportsbook line moves onto the 0.5 grid lines use. */
class SportsDraftStepTest {
    private static String step(String median) {
        return SportsDraftService.toStep(new BigDecimal(median)).toPlainString();
    }

    @Test
    void aMedianGoesToTheNearestHalfPointAndHalfwayToTheOneEndingInAHalf() {
        assertThat(step("224.5")).isEqualTo("224.5");
        assertThat(step("224.00")).isEqualTo("224");
        assertThat(step("224.1")).isEqualTo("224");
        assertThat(step("224.4")).isEqualTo("224.5");
        assertThat(step("224.25")).isEqualTo("224.5");
        assertThat(step("224.75")).isEqualTo("224.5");
        assertThat(step("-3.25")).isEqualTo("-3.5");
        assertThat(step("-2.75")).isEqualTo("-2.5");
        assertThat(step("-3.1")).isEqualTo("-3");
        assertThat(step("0.25")).isEqualTo("0.5");
    }
}
