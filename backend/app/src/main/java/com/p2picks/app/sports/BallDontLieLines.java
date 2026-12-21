package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * BallDontLie game odds (GOAT): {@code /nba/v2/odds} and {@code /nfl/v1/odds}, one row per game and source. Only the
 * spread (as the home line) and the total are read: moneylines, odds, prices, source names and links are dropped
 * here (points language), and so are prediction markets (decided 2026-12-18). A row with neither line is skipped.
 */
@Component
class BallDontLieLines implements LineFeed {
    /** Sources that are prediction markets, not sportsbooks; their rows are left out of suggested lines. */
    static final Set<String> PREDICTION_MARKETS = Set.of("kalshi", "polymarket");

    private final BallDontLieClient client;

    BallDontLieLines(BallDontLieClient client) {
        this.client = client;
    }

    @Override
    public List<FeedGameLine> lines(League league, List<String> providerGameIds) throws FeedUnavailable {
        if (providerGameIds.isEmpty()) return List.of();
        List<JsonNode> rows = client.rows(league, "odds", league == League.NBA ? "/nba/v2/odds" : "/nfl/v1/odds",
                uri -> {
                    uri.queryParam("per_page", 100);
                    // game_ids[] even for one game: a bare game_ids is a 400 ("must be an array").
                    for (String id : providerGameIds) uri.queryParam("game_ids[]", id);
                });
        return parse(league, rows);
    }

    static List<FeedGameLine> parse(League league, Iterable<JsonNode> rows) {
        List<FeedGameLine> lines = new ArrayList<>();
        for (JsonNode row : rows) {
            String game = row.path("game_id").asText("");
            if (game.isEmpty() || predictionMarket(row)) continue;
            BigDecimal spread = decimal(row.path("spread_home_value"));
            BigDecimal total = decimal(row.path("total_value"));
            if (spread == null && total == null) continue;
            lines.add(new FeedGameLine(league, game, spread, total,
                    BallDontLieGames.instant(row.path("updated_at").asText(null))));
        }
        return lines;
    }

    static boolean predictionMarket(JsonNode row) {
        return PREDICTION_MARKETS.contains(row.path("vendor").asText("").trim().toLowerCase(Locale.ROOT));
    }

    /** A line sent as a string ("-7.5") or number; null when missing or unreadable. */
    static BigDecimal decimal(JsonNode value) {
        if (value.isNumber()) return value.decimalValue().stripTrailingZeros();
        if (!value.isTextual()) return null;
        try {
            return new BigDecimal(value.asText().trim()).stripTrailingZeros();
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
