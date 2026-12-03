package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A finished card game is paid only when its results could be real: zero-sum, seated players, within what's held. */
class CardGamePayoutCheckTest {
    private final UUID ann = UUID.randomUUID();
    private final UUID bo = UUID.randomUUID();
    private final UUID cy = UUID.randomUUID();
    private final Map<UUID, Long> held = Map.of(ann, 600L, bo, 600L, cy, 600L);

    private static Map<UUID, Long> results(Object... pairs) {
        Map<UUID, Long> results = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) results.put((UUID) pairs[i], (Long) pairs[i + 1]);
        return results;
    }

    @Test
    void zeroSumResultsWithinWhatsHeldArePaid() {
        assertThat(CardGames.payoutProblem(results(ann, 600L, bo, -400L, cy, -200L), held)).isNull();
        assertThat(CardGames.payoutProblem(results(ann, 0L, bo, 0L), held)).as("a game everyone broke even").isNull();
    }

    @Test
    void resultsThatWouldCreateOrDestroyPointsAreRefused() {
        assertThat(CardGames.payoutProblem(results(ann, 500L, bo, -400L), held)).contains("add up to 100");
        assertThat(CardGames.payoutProblem(results(ann, 700L, bo, -700L), held))
                .as("more than the worst case held for Bo").contains("more than the 600 held");
        assertThat(CardGames.payoutProblem(results(ann, 100L, UUID.randomUUID(), -100L), held))
                .contains("not seated");
        assertThat(CardGames.payoutProblem(results(ann, Long.MAX_VALUE, bo, 1L),
                Map.of(ann, 0L, bo, 0L))).isEqualTo("results overflow");
    }
}
