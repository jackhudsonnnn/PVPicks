package com.p2picks.app.common;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A text field: {@code min} to {@code max} characters (code points, after trimming), and when {@code pattern} is set,
 * non-empty text that matches it whole (a regular expression both Java and JavaScript read the same way). Each message
 * is what the player sees for that problem; {@code hint}, when set, is the line a form shows under the field.
 */
public record TextRule(int min, int max, String tooShort, String tooLong, String pattern, String badPattern,
        String hint) implements FormRule {

    public TextRule(int min, int max, String tooShort, String tooLong) {
        this(min, max, tooShort, tooLong, null, null, null);
    }

    public TextRule(int min, int max, String tooShort, String tooLong, String pattern, String badPattern) {
        this(min, max, tooShort, tooLong, pattern, badPattern, null);
    }

    /** What's wrong with already-trimmed text, or empty when it fits. */
    public Optional<String> problem(String text) {
        int length = text.codePointCount(0, text.length());
        if (length < min) return Optional.of(tooShort);
        if (length > max) return Optional.of(tooLong);
        if (pattern != null && !text.isEmpty() && !Pattern.matches(pattern, text)) return Optional.of(badPattern);
        return Optional.empty();
    }

    public boolean fits(String text) {
        return problem(text).isEmpty();
    }
}
