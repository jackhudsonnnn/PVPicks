package com.p2picks.app.sports;

import java.util.List;

/** A league's active players, a page at a time. */
interface PlayerFeed {
    /** One page; {@code cursor} is null for the first. */
    PlayerPage activePlayers(League league, String cursor) throws FeedUnavailable;

    /** One page of players; {@code nextCursor} is null after the last page. */
    record PlayerPage(List<FeedPlayer> players, String nextCursor) {}
}
