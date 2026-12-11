package com.p2picks.app.bets;

import java.util.List;

/**
 * The limits every proposal shares (domain rules, "Proposals"): the wager for a bet with points at stake, and the
 * pick (or join) window. {@code GET /modes} sends them, so the client's sliders come from here.
 */
final class ProposalLimits {
    private ProposalLimits() {}

    /** A wager with points at stake, in cents: 0.10 to 10.00 points, 1.00 to start with. 4fun bets stake nothing. */
    static final long WAGER_MIN = 10, WAGER_MAX = 1000, WAGER_DEFAULT = 100;
    /** The pick window, in seconds, and the choices the proposal sheet offers within it. */
    static final int WINDOW_MIN = 30, WINDOW_MAX = 600, WINDOW_DEFAULT = 30;
    static final List<Integer> WINDOW_CHOICES = List.of(30, 60, 120, 300, 600);

    static boolean wagerAllowed(long cents) {
        return cents >= WAGER_MIN && cents <= WAGER_MAX;
    }

    static boolean windowAllowed(int seconds) {
        return seconds >= WINDOW_MIN && seconds <= WINDOW_MAX;
    }
}
