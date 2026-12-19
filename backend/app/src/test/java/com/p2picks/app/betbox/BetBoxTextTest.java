package com.p2picks.app.betbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** What code reads from a message before any model sees it. */
class BetBoxTextTest {
    private static List<Double> values(String text) {
        return BetBoxText.numbers(text).stream().map(BetBoxText.Number::value).toList();
    }

    @Test
    void numbersKeepTheirSignsAndContext() {
        assertThat(values("Lakers -3.5 tonight, 2 points each")).containsExactly(-3.5, 2.0);
        assertThat(values("Ravens laying five and a half, for a point")).containsExactly(-5.5, 1.0);
        assertThat(values("Bills getting 3, $5")).containsExactly(3.0, 5.0);
        assertThat(values("steph o27.5 points 4fun")).containsExactly(27.5);
        // The same value twice is one candidate.
        assertThat(values("2 points, 2 points")).containsExactly(2.0);
        BetBoxText.Number first = BetBoxText.numbers("Celtics -4.5 vs the Knicks").getFirst();
        assertThat(first.key()).isEqualTo("n0");
        assertThat(first.context()).contains("Celtics -4.5");
    }

    @Test
    void aWrittenQuestionMustBeAboutSomethingInTheMessage() {
        assertThat(BetBoxText.groundedIn("Will it rain tomorrow?", "let's bet")).isFalse();
        assertThat(BetBoxText.groundedIn("Will we bet on something?", "let's bet on something")).isFalse();
        assertThat(BetBoxText.groundedIn("Will Sam be late tonight?", "sam late again? 2 pts")).isTrue();
        assertThat(BetBoxText.groundedIn("Who wins the office chili cook-off?", "chili cookoff winner, Priya or Max"))
                .isTrue();
    }

    @Test
    void durationsTellAWindowFromATurnTimerAndFromThrees() {
        assertThat(BetBoxText.durations("over 220.5, 5 minute window")).isEqualTo(new BetBoxText.Durations(300, null));
        assertThat(BetBoxText.durations("jackblack, 20 second turns")).isEqualTo(new BetBoxText.Durations(null, 20));
        // A bare "3s" is threes, unless a timer word says otherwise.
        assertThat(BetBoxText.durations("Curry over 4.5 3s")).isEqualTo(new BetBoxText.Durations(null, null));
        assertThat(BetBoxText.durations("30s to pick")).isEqualTo(new BetBoxText.Durations(30, null));
    }

    @Test
    void wagerAndFunWordsAreRecognized() {
        assertThat(BetBoxText.WAGER_SAID.matcher("Lakers -3.5, 2 points").find()).isTrue();
        assertThat(BetBoxText.WAGER_SAID.matcher("5 bucks on the Bills").find()).isTrue();
        assertThat(BetBoxText.WAGER_SAID.matcher("Curry over 4.5 threes").find()).isFalse();
        assertThat(BetBoxText.FOR_FUN.matcher("4fun: does it rain?").find()).isTrue();
        assertThat(BetBoxText.spreadWordsOnly("Ravens laying five")).isTrue();
        assertThat(BetBoxText.spreadWordsOnly("over 47 laying the points")).isFalse();
    }

    @Test
    void plainCustomQuestionsParseWithoutAModel() {
        assertThat(BetBoxText.customQuestion("will it snow tomorrow? 1 point"))
                .isEqualTo(new BetBoxText.Custom("Will it snow tomorrow?", List.of("Yes", "No")));
        assertThat(BetBoxText.customQuestion("Who wins pool tonight: Sam, Priya or Max, 2 points"))
                .isEqualTo(new BetBoxText.Custom("Who wins pool tonight?", List.of("Sam", "Priya", "Max")));
        assertThat(BetBoxText.customQuestion("Pritchard to assist a Tatum bucket")).isNull();
        assertThat(BetBoxText.choicesFromMessage(List.of("Yes", "No"), "anything")).isTrue();
        assertThat(BetBoxText.choicesFromMessage(List.of("Sam", "Priya"), "Sam or Priya?")).isTrue();
        assertThat(BetBoxText.choicesFromMessage(List.of("Sam", "Jordan"), "Sam or Priya?")).isFalse();
    }

    @Test
    void theLogKeepsNoEmailAddresses() {
        assertThat(BetBoxText.forLog("ping me at dana.k+bets@example.co.uk if it rains"))
                .isEqualTo("ping me at [email] if it rains");
    }

    @Test
    void similarityMatchesDifflib() {
        assertThat(Similarity.ratio("jokic", "jokic")).isEqualTo(1.0);
        // difflib.SequenceMatcher(None, "jokci", "jokic").ratio() == 0.8
        assertThat(Similarity.ratio("jokci", "jokic")).isEqualTo(0.8);
        assertThat(Similarity.ratio("abc", "xyz")).isZero();
    }
}
