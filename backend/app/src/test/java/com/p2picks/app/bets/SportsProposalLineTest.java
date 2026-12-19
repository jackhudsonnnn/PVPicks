package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A proposal's shape and each number's magnitude are checked before any arithmetic whose cost grows with the number's
 * size; the ranges and steps are the draft's ({@link SportsDraftService.NumberRule}).
 */
class SportsProposalLineTest {
    private static SportsProposalService.Proposal total(String line) {
        return new SportsProposalService.Proposal("totals", "NBA-1", new BigDecimal(line), true, 100, 60,
                null, List.of());
    }

    @Test
    void aHugeLineIsRefusedAtOnce() {
        // remainder(1) on 1e300000 takes tens of seconds; the range check refuses it first.
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThatThrownBy(() -> total("1e300000")).hasMessageContaining("out of range");
            assertThatThrownBy(() -> total("-1e300000")).hasMessageContaining("out of range");
        });
    }

    private static SportsProposalService.Proposal king(BigDecimal line, String... targets) {
        return new SportsProposalService.Proposal("king_of_the_hill", "NBA-1", line, true, 100, 60, null,
                List.of("a", "b"), java.util.Arrays.stream(targets).map(BigDecimal::new).toList(),
                List.of("points", "rebounds"));
    }

    @Test
    void kingOfTheHillTakesOneWholeTargetPerPlayer() {
        assertThat(king(null, "30", "25.0").targets()).containsExactly(new BigDecimal("30"), new BigDecimal("25"));
        assertThat(king(null, "30", "25").targets().get(0).toPlainString()).isEqualTo("30");
        assertThatThrownBy(() -> king(null, "30")).hasMessageContaining("One target per player");
        assertThatThrownBy(() -> king(null)).hasMessageContaining("Targets mismatch");
        assertThatThrownBy(() -> king(new BigDecimal("30"), "30", "30")).hasMessageContaining("Line mismatch");
        assertThatThrownBy(() -> king(null, "30", "1001")).hasMessageContaining("out of range");
        assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> assertThatThrownBy(() -> king(null, "30", "1e300000")).hasMessageContaining("out of range"));
        // Whole numbers from 1 to 999, the draft's rule.
        assertThat(SportsDraftService.TARGET.allows(new BigDecimal("24.5"))).isFalse();
        assertThat(SportsDraftService.TARGET.allows(BigDecimal.ZERO)).isFalse();
        assertThat(SportsDraftService.TARGET.allows(new BigDecimal("999"))).isTrue();
        assertThatThrownBy(() -> new SportsProposalService.Proposal("player_props", "NBA-1", new BigDecimal("24.5"), true,
                100, 60, "points", List.of("a"), List.of(BigDecimal.TEN), List.of()))
                .hasMessageContaining("Targets mismatch");
    }

    @Test
    void kingOfTheHillTakesOneStatPerPlayerAndPlayerPropsOne() {
        List<BigDecimal> targets = List.of(BigDecimal.TEN, BigDecimal.TEN);
        assertThat(king(null, "30", "10").stats()).containsExactly("points", "rebounds");
        assertThatThrownBy(() -> new SportsProposalService.Proposal("king_of_the_hill", "NBA-1", null, true, 100, 60,
                null, List.of("a", "b"), targets, List.of("points"))).hasMessageContaining("One stat per player");
        assertThatThrownBy(() -> new SportsProposalService.Proposal("king_of_the_hill", "NBA-1", null, true, 100, 60,
                "points", List.of("a", "b"), targets, List.of("points", "points")))
                .hasMessageContaining("Stat mismatch");
        assertThatThrownBy(() -> new SportsProposalService.Proposal("player_props", "NBA-1", new BigDecimal("24.5"),
                true, 100, 60, "points", List.of("a"), List.of(), List.of("points")))
                .hasMessageContaining("One stat per player");
    }

    @Test
    void kingOfTheHillWordsSharedAndOwnTargets() {
        var same = SportsProposalService.kingTerms(List.of("points", "points"), List.of("Ann", "Ben"), List.of(30, 30));
        assertThat(same.question()).isEqualTo("First to 30 points: Ann or Ben?");
        assertThat(same.choices()).containsExactly("Ann", "Ben", "Neither");
        var own = SportsProposalService.kingTerms(List.of("points", "points"), List.of("Ann", "Ben"), List.of(30, 25));
        assertThat(own.question()).isEqualTo("First to their points target: Ann (30) or Ben (25)?");
        assertThat(own.choices()).containsExactly("Ann", "Ben", "Neither");
        var stats = SportsProposalService.kingTerms(List.of("points", "rebounds"), List.of("Ann", "Ben"),
                List.of(30, 10));
        assertThat(stats.question()).isEqualTo("First to their target: Ann (30 points) or Ben (10 rebounds)?");
        assertThat(stats.choices()).containsExactly("Ann", "Ben", "Neither");
    }

    @Test
    void ordinaryLinesStillWork() {
        assertThat(total("210.5").line()).isEqualByComparingTo("210.5");
        assertThat(total("210.50").line().toPlainString()).isEqualTo("210.5");
        assertThatThrownBy(() -> total("1000.5")).hasMessageContaining("out of range");
        // Lines go in steps of 0.5 within range, the draft's rule (a whole number can push, which washes).
        assertThat(SportsDraftService.TOTAL.allows(new BigDecimal("210.5"))).isTrue();
        assertThat(SportsDraftService.TOTAL.allows(new BigDecimal("210"))).isTrue();
        assertThat(SportsDraftService.TOTAL.allows(new BigDecimal("210.25"))).isFalse();
        assertThat(SportsDraftService.SPREAD.allows(new BigDecimal("-3"))).isTrue();
        assertThat(SportsDraftService.SPREAD.allows(BigDecimal.ZERO)).isTrue();
        assertThat(SportsDraftService.SPREAD.allows(new BigDecimal("-3.75"))).isFalse();
        assertThat(SportsDraftService.PROP.allows(new BigDecimal("25"))).isTrue();
    }
}
