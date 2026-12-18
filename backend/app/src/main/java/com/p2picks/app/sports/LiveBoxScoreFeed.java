package com.p2picks.app.sports;

import java.util.List;

/** Every live game with its player lines in one request (NBA only: the NFL has no live box-score endpoint). */
interface LiveBoxScoreFeed {
    List<LiveBoxScore> liveBoxScores() throws FeedUnavailable;

    /** A live game's snapshot and every listed player's line so far. */
    record LiveBoxScore(FeedGame game, List<StatLine> lines) {
        public LiveBoxScore {
            lines = List.copyOf(lines);
        }
    }
}
