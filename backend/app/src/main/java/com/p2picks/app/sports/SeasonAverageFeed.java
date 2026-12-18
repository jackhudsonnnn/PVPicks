package com.p2picks.app.sports;

import java.util.List;

/** This season's per-game averages, used to start lines and rank the player picker. */
interface SeasonAverageFeed {
    /** Averages for up to 100 players; players without a row are left out. */
    List<SeasonAverage> seasonAverages(League league, int season, List<String> providerIds) throws FeedUnavailable;
}
