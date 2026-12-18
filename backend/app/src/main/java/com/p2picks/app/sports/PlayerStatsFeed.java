package com.p2picks.app.sports;

import java.util.List;
import java.util.Map;

/** Whole-game player lines in canonical stats (ADR 0005). */
interface PlayerStatsFeed {
    /** Every player's line for a few games, by provider game id; every requested game has an entry. */
    Map<String, List<StatLine>> playerStats(League league, List<String> providerGameIds) throws FeedUnavailable;
}
