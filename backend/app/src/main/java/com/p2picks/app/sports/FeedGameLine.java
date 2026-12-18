package com.p2picks.app.sports;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * One source's current line for a game: the spread as the home team's line (negative when the home team gives
 * points) and the total, either null when the source has none. Sources are anonymous on purpose: no names, links,
 * odds or prices leave the parser (points language), and prediction markets are left out (decided 2026-12-18).
 */
public record FeedGameLine(League league, String gameProviderId, BigDecimal homeSpread, BigDecimal total,
                           Instant updatedAt) {
    public FeedGameLine {
        Objects.requireNonNull(league, "league");
        Objects.requireNonNull(gameProviderId, "gameProviderId");
    }
}
