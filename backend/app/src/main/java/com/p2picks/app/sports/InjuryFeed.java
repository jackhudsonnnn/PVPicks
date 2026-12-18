package com.p2picks.app.sports;

import java.util.List;

/** A league's current injury reports, a page at a time. */
interface InjuryFeed {
    /** One page; {@code cursor} is null for the first. */
    InjuryPage injuries(League league, String cursor) throws FeedUnavailable;

    /** One page of reports; {@code nextCursor} is null after the last page. */
    record InjuryPage(List<FeedInjury> injuries, String nextCursor) {}
}
