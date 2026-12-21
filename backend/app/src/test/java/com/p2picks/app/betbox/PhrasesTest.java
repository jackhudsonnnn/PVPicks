package com.p2picks.app.betbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.StatLine;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The owner-edited tables (sports/phrases.json, sports/headline-stats.json): every entry means something real. */
class PhrasesTest {
    private static final Set<String> STATS = allStats();

    private static Set<String> allStats() {
        Set<String> out = new HashSet<>();
        for (League league : League.values()) StatLine.STATS.get(league).forEach(stat -> out.add(stat.key()));
        return out;
    }

    @Test
    void everyPhraseFixesARealModeStatOrLine() throws Exception {
        Phrases phrases = new Phrases(new ObjectMapper());
        assertThat(phrases.all()).isNotEmpty();
        Set<String> said = new HashSet<>();
        for (Phrases.Phrase phrase : phrases.all()) {
            assertThat(phrase.says()).as("words").isNotEmpty();
            for (String words : phrase.says()) assertThat(said.add(words)).as("said twice: " + words).isTrue();
            assertThat(phrase.modes().isEmpty() && phrase.stat() == null && phrase.line() == null)
                    .as(phrase.says() + " fixes nothing").isFalse();
            assertThat(BetBoxCatalog.MODES).as(phrase.says().toString()).containsAll(phrase.modes());
            if (phrase.stat() != null) assertThat(STATS).contains(phrase.stat());
            // A line needs a mode to be a line of, and the Preview says why it was used.
            if (phrase.line() != null) {
                assertThat(phrase.modes()).as(phrase.says() + " line without a mode").isNotEmpty();
                assertThat(phrase.note()).as(phrase.says() + " line without a note").isNotBlank();
            }
        }
    }

    @Test
    void phrasesAreFoundLongestFirstAndNeverOverlap() throws Exception {
        Phrases phrases = new Phrases(new ObjectMapper());
        List<String> words = List.of(Names.norm("Lamb to score a TD to win").split(" "));
        List<Phrases.Hit> hits = phrases.find(words, new boolean[words.size()]);
        assertThat(hits).extracting(Phrases.Hit::said).containsExactly("score a td", "to win");
        assertThat(phrases.ignored("the")).isTrue();
        assertThat(phrases.ignored("lamb")).isFalse();
    }

    @Test
    void everyHeadlineStatIsALeaguesStat() throws Exception {
        HeadlineStats headlines = new HeadlineStats(new ObjectMapper());
        for (League league : League.values()) {
            Set<String> own = new HashSet<>();
            StatLine.STATS.get(league).forEach(stat -> own.add(stat.key()));
            assertThat(headlines.order(league.name(), null)).as(league + " has a default").isNotEmpty();
            headlines.all().getOrDefault(league.name(), java.util.Map.of()).forEach((position, stats) ->
                    assertThat(own).as(league + " " + position).containsAll(stats));
        }
        assertThat(headlines.order("NFL", "WR").getFirst()).isEqualTo("receiving_yards");
        assertThat(headlines.order("NFL", "RB").getFirst()).isEqualTo("rushing_yards");
        assertThat(headlines.order("NFL", "QB").getFirst()).isEqualTo("passing_yards");
        assertThat(headlines.order("NBA", "G").getFirst()).isEqualTo("points");
    }
}
