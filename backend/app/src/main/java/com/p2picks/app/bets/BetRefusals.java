package com.p2picks.app.bets;

import com.p2picks.app.common.Refusal;

/** The answers every bet write shares when the bet isn't there for the player, or isn't theirs to change. */
final class BetRefusals {
    private BetRefusals() {}

    /** Also the 404 for a bet at a table the player isn't at, so a bet's existence never leaks. */
    static final String NOT_FOUND = "Bet or table not found.";

    static Refusal notFound() {
        return Refusal.notFound(NOT_FOUND);
    }

    static Refusal forbidden() {
        return Refusal.forbidden(Refusal.NOT_ALLOWED);
    }
}
