package com.p2picks.app.sports;

import java.util.List;

/** Current player over/under lines for one game, one row per source, player and stat. */
interface PropLineFeed {
    List<FeedPropLine> propLines(League league, String providerGameId) throws FeedUnavailable;
}
