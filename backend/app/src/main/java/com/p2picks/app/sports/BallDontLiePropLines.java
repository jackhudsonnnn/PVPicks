package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * BallDontLie player props (GOAT): {@code /nba/v2/odds/player_props} and {@code /nfl/v1/odds/player_props}, every
 * prop of one game in one response. Only over/under markets on a canonical stat are read (milestones, combined stats
 * and period props like {@code passing_tds_1q} are dropped); odds, source names and links never leave the parser,
 * and prediction markets are left out, as for game lines.
 */
@Component
class BallDontLiePropLines implements PropLineFeed {
    /**
     * Canonical stat key per provider prop type, checked against live responses on 2026-12-19. NFL touchdowns have
     * no over/under market (only "anytime" milestones), so their props start with no line.
     */
    static final Map<League, Map<String, String>> STATS = Map.of(
            League.NBA, Map.of("points", "points", "rebounds", "rebounds", "assists", "assists", "threes", "threes",
                    "steals_blocks", "stocks"),
            League.NFL, Map.of("passing_yards", "passing_yards", "rushing_yards", "rushing_yards",
                    "receiving_yards", "receiving_yards", "receptions", "receptions"));

    private final BallDontLieClient client;

    BallDontLiePropLines(BallDontLieClient client) {
        this.client = client;
    }

    @Override
    public List<FeedPropLine> propLines(League league, String providerGameId) throws FeedUnavailable {
        BallDontLieClient.Page page = client.page(league, "player_props",
                league == League.NBA ? "/nba/v2/odds/player_props" : "/nfl/v1/odds/player_props",
                uri -> uri.queryParam("game_id", providerGameId), null);
        return parse(league, page.data());
    }

    static List<FeedPropLine> parse(League league, Iterable<JsonNode> rows) {
        List<FeedPropLine> lines = new ArrayList<>();
        Map<String, String> stats = STATS.get(league);
        for (JsonNode row : rows) {
            String stat = stats.get(row.path("prop_type").asText(""));
            String game = row.path("game_id").asText("");
            String player = row.path("player_id").asText("");
            BigDecimal line = BallDontLieLines.decimal(row.path("line_value"));
            if (stat == null || game.isEmpty() || !player.matches("[A-Za-z0-9_-]+") || line == null
                    || !row.path("market").path("type").asText("").equals("over_under")
                    || BallDontLieLines.predictionMarket(row)) {
                continue;
            }
            lines.add(new FeedPropLine(league, game, player, stat, line,
                    BallDontLieGames.instant(row.path("updated_at").asText(null))));
        }
        return lines;
    }
}
