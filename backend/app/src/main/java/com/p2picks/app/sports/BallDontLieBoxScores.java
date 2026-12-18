package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * BallDontLie NBA live box scores ({@code /nba/v1/box_scores/live}, GOAT): every live game and its players' lines in
 * one request. The game fields match {@code /v1/games} and the player rows match {@code /v1/stats}, so the same
 * mappings read them.
 */
@Component
class BallDontLieBoxScores implements LiveBoxScoreFeed {
    private final BallDontLieClient client;

    BallDontLieBoxScores(BallDontLieClient client) {
        this.client = client;
    }

    @Override
    public List<LiveBoxScore> liveBoxScores() throws FeedUnavailable {
        return parse(client.page(League.NBA, "box_scores_live", "/nba/v1/box_scores/live", uri -> {}, null).data());
    }

    /** Box scores in response rows; a game that can't be read is skipped with its players. */
    static List<LiveBoxScore> parse(Iterable<JsonNode> rows) {
        List<LiveBoxScore> scores = new ArrayList<>();
        for (JsonNode row : rows) {
            FeedGame game = BallDontLieGames.nba(row);
            if (game == null) continue;
            String gameId = row.path("id").asText("");
            List<StatLine> lines = new ArrayList<>();
            for (String side : List.of("home_team", "visitor_team")) {
                JsonNode team = row.path(side);
                for (JsonNode player : team.path("players")) {
                    StatLine line = StatLine.nba(player, team, gameId);
                    if (line != null) lines.add(line);
                }
            }
            scores.add(new LiveBoxScore(game, lines));
        }
        return scores;
    }
}
