package com.p2picks.app.sports;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * One source's current over/under line for a player and canonical stat ({@link StatLine#STATS}) in a game. Like
 * {@link FeedGameLine}, sources are anonymous and prediction markets are left out.
 */
public record FeedPropLine(League league, String gameProviderId, String playerProviderId, String stat,
                           BigDecimal line, Instant updatedAt) {
    public FeedPropLine {
        Objects.requireNonNull(league, "league");
        Objects.requireNonNull(gameProviderId, "gameProviderId");
        Objects.requireNonNull(playerProviderId, "playerProviderId");
        Objects.requireNonNull(stat, "stat");
        Objects.requireNonNull(line, "line");
    }
}
