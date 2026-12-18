package com.p2picks.app.sports;

import java.util.List;

/** A game's play-by-play. */
interface PlayFeed {
    /**
     * Every play of one game so far, in order. The provider has no since-cursor, so each call returns the whole game;
     * plays can be revised later (reviews, corrections).
     */
    List<FeedPlay> plays(League league, String providerGameId) throws FeedUnavailable;
}
