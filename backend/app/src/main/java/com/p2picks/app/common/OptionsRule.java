package com.p2picks.app.common;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * A list of answers a player writes (a poll's options, a custom bet's choices): how many, each one's {@link TextRule},
 * no two the same ignoring case, and none of the {@code reserved} answers (lowercase), which mean something else.
 */
public record OptionsRule(CountRule count, TextRule each, String duplicate, List<String> reserved,
        String reservedMessage) implements FormRule {

    public OptionsRule {
        reserved = List.copyOf(reserved);
    }

    /** What's wrong with already-trimmed options, or empty when they fit. Checked in the order the app checks. */
    public Optional<String> problem(List<String> options) {
        Optional<String> counted = count.problem(options.size());
        if (counted.isPresent()) return counted;
        for (String option : options) {
            Optional<String> text = each.problem(option);
            if (text.isPresent()) return text;
        }
        Set<String> seen = new HashSet<>();
        for (String option : options) {
            String key = option.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) return Optional.of(duplicate);
            if (reserved.contains(key)) return Optional.of(reservedMessage);
        }
        return Optional.empty();
    }
}
