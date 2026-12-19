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

    /** Player lines in an NBA `box_scores_live` response body, every game's players together. */
    public static List<StatLine> boxScoreStats(JsonNode body) {
        return BallDontLieBoxScores.parse(body.path("data")).stream().flatMap(score -> score.lines().stream()).toList();
    }

    /** Plays in a `plays` response body, in game order. */
    public static List<FeedPlay> plays(League league, JsonNode body) {
        return BallDontLiePlays.parse(league, body.path("data"));
    }

    /** Each sportsbook's game line in an `odds` response body (prediction markets left out). */
    public static List<FeedGameLine> lines(League league, JsonNode body) {
        return BallDontLieLines.parse(league, body.path("data"));
    }

    /** Each sportsbook's over/under prop line in a `player_props` response body. */
    public static List<FeedPropLine> propLines(League league, JsonNode body) {
        return BallDontLiePropLines.parse(league, body.path("data"));
    }
}
