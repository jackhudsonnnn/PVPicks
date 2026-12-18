package com.p2picks.app.sports;

import java.time.LocalDate;
import java.util.List;

/** A source of canonical game snapshots (ADR 0004). */
public interface GameFeed {
    /**
     * Games the provider lists for any of the given dates. Providers may date late games by UTC or by local time,
     * so callers ask for neighbouring dates and place games by their own start time.
     */
    List<FeedGame> games(League league, List<LocalDate> dates) throws FeedUnavailable;
}
