package com.p2picks.app.bets;

/**
 * The leagues a bet mode is in, as players see them on the mode cards and in the bet box: the two sports leagues,
 * Custom (U2Pick) and Card games (Jackblack, Hold'em). A mode can be in several: U2Pick is Custom and can be about
 * either league's games. {@code GET /modes} lists each mode's ({@link ProposalDrafts#leagues}). Not the sports feed's
 * {@link com.p2picks.app.sports.League}, which is only NBA and NFL.
 */
public enum BetLeague {
    NBA, NFL, CUSTOM, CARD_GAMES;

    /** Whether it's a sports league (one whose games the feed follows). */
    public boolean sports() {
        return this == NBA || this == NFL;
    }
}
