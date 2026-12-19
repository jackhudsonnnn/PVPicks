package com.p2picks.app.sports;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;

/**
 * A BallDontLie plan, as a profile (ADR 0005): its request cap, the datasets it includes and how often live games
 * and their player stats are wanted. Each league has its own plan ({@code PVPICKS_BALLDONTLIE_PLAN_NBA} and
 * {@code _NFL}), so dropping the NFL to a lower plan in its off-season is a config change. Plans as of 2026-11-13;
 * check the provider's pricing before buying.
 */
public enum SportsPlan {
    /** Games and scores only. */
    FREE(5, EnumSet.of(FeedDataset.GAMES), Duration.ofSeconds(60), null),
    /** Adds per-player game stats, active players, season averages and injuries (and a backfill of them). */
    ALL_STAR(60, EnumSet.of(FeedDataset.GAMES, FeedDataset.STATS, FeedDataset.PLAYERS,
            FeedDataset.SEASON_AVERAGES, FeedDataset.INJURIES, FeedDataset.BACKFILL), Duration.ofSeconds(15),
            Duration.ofSeconds(15)),
    /** Adds live box scores, play-by-play, odds and player props. */
    GOAT(600, EnumSet.allOf(FeedDataset.class), Duration.ofSeconds(5), Duration.ofSeconds(5));

    private final int requestsPerMinute;
    private final Set<FeedDataset> datasets;
    private final Duration liveGames;
    private final Duration liveStats;

    SportsPlan(int requestsPerMinute, Set<FeedDataset> datasets, Duration liveGames, Duration liveStats) {
        this.requestsPerMinute = requestsPerMinute;
        this.datasets = Set.copyOf(datasets);
        this.liveGames = liveGames;
        this.liveStats = liveStats;
    }

    /** The provider's cap for one league on this plan. */
    public int requestsPerMinute() {
        return requestsPerMinute;
    }

    public boolean includes(FeedDataset dataset) {
        return datasets.contains(dataset);
    }

    /** How often the scoreboard is wanted while a game is live or about to start. */
    public Duration liveGames() {
        return liveGames;
    }

    /** How often each live game's player stats are wanted; null when the plan has no player stats. */
    public Duration liveStats() {
        return liveStats;
    }
}
