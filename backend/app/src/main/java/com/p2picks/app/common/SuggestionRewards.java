package com.p2picks.app.common;

import java.util.UUID;

/**
 * What a bet sent from a suggested ticket teaches its table's For you ranking, told by the bets module. Implemented
 * by the suggestions module; absent, nothing is learned.
 */
public interface SuggestionRewards {
    /** A pick bet locked: how many of the table joined it is a signal. */
    void locked(UUID betId);

    /**
     * A participant set or cleared their thumb on a bet. {@code taught} is what their vote has taught so far (-1, 0
     * or 1); returns what it has taught now, to keep with the vote.
     */
    int voted(UUID betId, UUID userId, int taught, int after);
}
