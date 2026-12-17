package com.p2picks.app.common;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What a username is: 3 to 15 lowercase letters, numbers or underscores, compared after trimming and lowercasing.
 * Sign-in, accounts, profiles and searches all read it from here; {@code UserForms} sends {@link #RULE} to the app.
 */
public final class Usernames {
    private Usernames() {}

    public static final TextRule RULE = new TextRule(3, 15, "Use at least 3 characters.", "Use 15 characters or fewer.",
            "[a-z0-9_]+", "Use only letters, numbers and underscores.",
            "3–15 lowercase letters, numbers or underscores.");

    /** A search term or page cursor: part of a username, 1 to 15 of the same characters. */
    private static final Pattern SEARCH = Pattern.compile("[a-z0-9_]{1,15}");

    /** How a typed username is stored and compared. */
    public static String normalize(String raw) {
        return raw == null ? "" : PostgresText.trim(raw).toLowerCase(Locale.ROOT);
    }

    /** What's wrong with a username (already normalized), or empty. */
    public static Optional<String> problem(String normalized) {
        return RULE.problem(normalized);
    }

    public static boolean valid(String normalized) {
        return RULE.fits(normalized);
    }

    public static boolean searchTerm(String normalized) {
        return SEARCH.matcher(normalized).matches();
    }
}
