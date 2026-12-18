package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * Reads saved BallDontLie response bodies with the same mapping the live feed uses, so replayed recordings go
 * through the real parsing path (dev chunks, tests).
 */
public final class ProviderParsing {
    private ProviderParsing() {}

    /** Games in a `games` response body; unreadable games are skipped, as live. */
    public static List<FeedGame> games(League league, JsonNode body) {
        return BallDontLieGames.parse(league, body.path("data"));
    }

    /** Player lines in a `stats` response body; unreadable rows are skipped, as live. */
    public static List<StatLine> stats(League league, JsonNode body) {
        return BallDontLieStats.parse(league, body.path("data"));
    }
}
