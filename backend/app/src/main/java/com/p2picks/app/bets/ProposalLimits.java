package com.p2picks.app.bets;

import java.util.List;

/**
 * The limits every proposal shares (domain rules, "Proposals"): the wager for a bet with points at stake, and the
 * pick (or join) window. {@code GET /modes} sends them, so the client's sliders come from here.
 */
final class ProposalLimits {
    private ProposalLimits() {}

    /** A wager in cents: 0.10 to 10.00 points, 1.00 to start with, or 0 for a 4fun bet (nothing at stake). */
    static final long WAGER_MIN = 10, WAGER_MAX = 1000, WAGER_DEFAULT = 100;
    /** The pick window, in seconds, and the choices the proposal sheet offers within it. */
    static final int WINDOW_MIN = 30, WINDOW_MAX = 600, WINDOW_DEFAULT = 60;
    static final List<Integer> WINDOW_CHOICES = List.of(30, 60, 120, 300, 600);

    static boolean wagerAllowed(long cents) {
        return cents == 0 || (cents >= WAGER_MIN && cents <= WAGER_MAX);
    }

    /** A wager of 0 is a 4fun bet: same play, no points, nothing tracked. */
    static boolean forFun(long cents) {
        return cents == 0;
    }

    static boolean windowAllowed(int seconds) {
        return seconds >= WINDOW_MIN && seconds <= WINDOW_MAX;
    }
}
