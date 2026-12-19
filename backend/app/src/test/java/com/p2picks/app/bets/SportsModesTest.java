package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.p2picks.app.sports.FeedDataset;
import org.junit.jupiter.api.Test;

/** The sports mode registry: each mode's settings that the shared services branch on. */
class SportsModesTest {
    @Test
    void listsEverySportsModeOnce() {
        assertThat(SportsModes.ids()).containsExactly("totals", "spreads", "player_props", "king_of_the_hill",
                "next_score", "predict_drive");
        assertThat(SportsProposalService.MODES).isEqualTo(SportsModes.ids());
        assertThatThrownBy(() -> SportsModes.of("u2pick")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SportsModes.ids().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void eachModeSaysWhatItIsSettledFromAndHowItCounts() {
        assertThat(SportsModes.of("totals").settledFrom()).isEqualTo(FeedDataset.GAMES);
        assertThat(SportsModes.of("spreads").counting()).isEqualTo(SportsMode.Counting.SCOREBOARD);
        assertThat(SportsModes.of("player_props").settledFrom()).isEqualTo(FeedDataset.STATS);
        assertThat(SportsModes.of("king_of_the_hill").counting()).isEqualTo(SportsMode.Counting.MATCHING_STATS);
        SportsMode nextScore = SportsModes.of("next_score");
        assertThat(nextScore.counting()).isEqualTo(SportsMode.Counting.ANY_STATS);
        assertThat(nextScore.overtimeSetting()).as("counts every score").isFalse();
        assertThat(nextScore.shape()).isEqualTo(SportsMode.Shape.NONE);
        assertThat(SportsModes.of("king_of_the_hill").shape())
                .isEqualTo(new SportsMode.Shape(2, false, false, true, true));
    }
}
