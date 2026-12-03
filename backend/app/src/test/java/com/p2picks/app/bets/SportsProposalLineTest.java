package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A sports line's range is checked before any arithmetic whose cost grows with the number's size. */
class SportsProposalLineTest {
    private static SportsProposalService.Proposal total(String line) {
        return new SportsProposalService.Proposal("total_disaster", "NBA-1", new BigDecimal(line), true, 100, 60,
                false, null, List.of());
    }

    @Test
    void aHugeLineIsRefusedAtOnce() {
        // remainder(1) on 1e300000 takes tens of seconds; the range check refuses it first.
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThatThrownBy(() -> total("1e300000")).hasMessageContaining("out of range");
            assertThatThrownBy(() -> total("-1e300000")).hasMessageContaining("out of range");
        });
    }

    @Test
    void ordinaryLinesStillWork() {
        assertThat(total("210.5").line()).isEqualByComparingTo("210.5");
        assertThatThrownBy(() -> total("210")).hasMessageContaining(".5");
        assertThatThrownBy(() -> total("1000.5")).hasMessageContaining("out of range");
    }
}
