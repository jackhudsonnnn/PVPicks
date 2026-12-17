package com.p2picks.app.common;

import java.util.Optional;

/** How many entries a list field takes (a poll's options, say), with the message for too few and too many. */
public record CountRule(int min, int max, String tooFew, String tooMany) {
    public Optional<String> problem(int count) {
        if (count < min) return Optional.of(tooFew);
        if (count > max) return Optional.of(tooMany);
        return Optional.empty();
    }
}
