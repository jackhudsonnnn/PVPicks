package com.p2picks.app.sports;

import java.util.List;

/** Current spreads and totals per game, one row per source. */
interface LineFeed {
    List<FeedGameLine> lines(League league, List<String> providerGameIds) throws FeedUnavailable;
}
