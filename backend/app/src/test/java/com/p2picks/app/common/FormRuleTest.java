package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class FormRuleTest {
    private final TextRule name = new TextRule(1, 3, "short", "long", "[a-z]+", "letters");
    private final OptionsRule options = new OptionsRule(new CountRule(2, 3, "few", "many"),
            new TextRule(1, 4, "blank", "wordy"), "same", List.of("skip"), "reserved");

    @Test
    void textRulesCountCharactersAndMatchTheWholePattern() {
        assertThat(name.problem("")).contains("short");
        assertThat(name.problem("abcd")).contains("long");
        assertThat(name.problem("a1")).contains("letters");
        assertThat(name.problem("abc")).isEmpty();
        // Code points, not UTF-16 units: three emoji are three characters.
        assertThat(new TextRule(0, 3, "", "long").problem("😀😀😀")).isEmpty();
        // An empty optional field skips its pattern.
        assertThat(new TextRule(0, 9, "", "long", "https?://\\S+", "link").problem("")).isEmpty();
    }

    @Test
    void optionsRulesCheckCountThenEachThenDuplicatesAndReservedAnswers() {
        assertThat(options.problem(List.of("a"))).contains("few");
        assertThat(options.problem(List.of("a", "b", "c", "d"))).contains("many");
        assertThat(options.problem(List.of("a", "toolong"))).contains("wordy");
        assertThat(options.problem(List.of("Yes", "yes"))).contains("same");
        assertThat(options.problem(List.of("yes", "Skip"))).contains("reserved");
        assertThat(options.problem(List.of("yes", "no"))).isEmpty();
    }
}
