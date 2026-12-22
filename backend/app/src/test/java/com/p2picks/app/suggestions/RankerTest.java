package com.p2picks.app.suggestions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import org.junit.jupiter.api.Test;

class RankerTest {
    private static Candidate candidate(String mode, String game) {
        return new Candidate(Candidate.key(mode, game, List.of(), null), mode, "NBA", game,
                JsonNodeFactory.instance.objectNode(), null, true, "Q", List.of("A", "B"),
                new Candidate.Facts(false, null, null, List.of(), List.of(), false));
    }

    private static Ranker.Scored scored(String mode, String game, double score) {
        return new Ranker.Scored(candidate(mode, game), score);
    }

    private static List<String> modes(List<Ranker.Scored> order) {
        return order.stream().map(scored -> scored.candidate().mode() + "@" + scored.candidate().gameId()).toList();
    }

    @Test
    void theFirstTicketIsTheBestScoredAndTiesGoByKey() {
        List<Ranker.Scored> pool = List.of(scored("totals", "G1", 1.0), scored("spreads", "G2", 2.0),
                scored("spreads", "G1", 2.0));
        assertThat(modes(Ranker.order(pool, List.of(), 2))).containsExactly("spreads@G1", "spreads@G2");
    }

    @Test
    void noThirdInARowOfOneModeOrGameUnlessItClearlyWins() {
        List<Ranker.Scored> close = List.of(scored("spreads", "G1", 3.0), scored("spreads", "G2", 2.9),
                scored("spreads", "G3", 2.8), scored("totals", "G4", 2.5));
        assertThat(modes(Ranker.order(close, List.of(), 4)))
                .containsExactly("spreads@G1", "spreads@G2", "totals@G4", "spreads@G3");
        // A third spread that beats the varied ticket by the margin still goes third.
        List<Ranker.Scored> clear = List.of(scored("spreads", "G1", 3.0), scored("spreads", "G2", 2.9),
                scored("spreads", "G3", 2.8), scored("totals", "G4", 2.8 - Ranker.VARIETY_MARGIN - 0.1));
        assertThat(modes(Ranker.order(clear, List.of(), 4)).get(2)).isEqualTo("spreads@G3");
        // One game three times in a row, across modes.
        List<Ranker.Scored> game = List.of(scored("spreads", "G1", 3.0), scored("totals", "G1", 2.9),
                scored("next_score", "G1", 2.8), scored("totals", "G2", 2.7));
        assertThat(modes(Ranker.order(game, List.of(), 3)).get(2)).isEqualTo("totals@G2");
    }

    @Test
    void varietyCarriesAcrossPages() {
        List<Ranker.Served> before = List.of(new Ranker.Served("spreads", "G1", false),
                new Ranker.Served("spreads", "G2", false));
        List<Ranker.Scored> pool = List.of(scored("spreads", "G3", 3.0), scored("totals", "G4", 2.9));
        assertThat(modes(Ranker.order(pool, before, 1))).containsExactly("totals@G4");
    }

    @Test
    void twoQuickSkipsOfAModeLeanTheRestOfTheSessionAway() {
        List<Ranker.Scored> pool = List.of(scored("spreads", "G3", 3.0), scored("totals", "G4", 2.7));
        List<Ranker.Served> oneSkip = List.of(new Ranker.Served("spreads", "G1", true),
                new Ranker.Served("next_score", "G2", false));
        assertThat(modes(Ranker.order(pool, oneSkip, 1))).containsExactly("spreads@G3");
        List<Ranker.Served> twoSkips = List.of(new Ranker.Served("spreads", "G1", true),
                new Ranker.Served("spreads", "G2", true), new Ranker.Served("next_score", "G5", false));
        assertThat(modes(Ranker.order(pool, twoSkips, 1))).containsExactly("totals@G4");
    }
}
