package com.p2picks.app.sports;

import java.util.Locale;

/** A kind of provider data, polled and tracked on its own ({@code sports_feed_status}, one row per league). */
public enum FeedDataset {
    GAMES, STATS, PLAYERS, SEASON_AVERAGES, BOX_SCORES, PLAYS, LINES, PROPS, INJURIES, BACKFILL;

    /** The dataset's name in {@code sports_feed_status.dataset}. */
    String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    static FeedDataset of(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
