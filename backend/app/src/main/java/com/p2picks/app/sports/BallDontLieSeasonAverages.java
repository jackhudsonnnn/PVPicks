package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * BallDontLie season averages: NBA {@code /nba/v1/season_averages/general} (base, regular season), which may need a
 * higher plan (a 401 or 403 says so), and NFL {@code /nfl/v1/season_stats}, mapped by {@link SeasonAverage}.
 */
@Component
class BallDontLieSeasonAverages implements SeasonAverageFeed {
    private final BallDontLieClient client;

    BallDontLieSeasonAverages(BallDontLieClient client) {
        this.client = client;
    }

    /** One request for up to 100 players. Rows that can't be read are skipped. */
    @Override
    public List<SeasonAverage> seasonAverages(League league, int season, List<String> providerIds)
            throws FeedUnavailable {
        BallDontLieClient.Page page = client.page(league, "season_averages",
                league == League.NBA ? "/nba/v1/season_averages/general" : "/nfl/v1/season_stats", uri -> {
                    uri.queryParam("season", season).queryParam("per_page", 100);
                    if (league == League.NBA) uri.queryParam("season_type", "regular").queryParam("type", "base");
                    for (String id : providerIds) uri.queryParam("player_ids[]", id);
                }, null);
        return parse(league, page.data());
    }

    static List<SeasonAverage> parse(League league, Iterable<JsonNode> rows) {
        List<SeasonAverage> averages = new ArrayList<>();
        for (JsonNode row : rows) {
            SeasonAverage average = league == League.NBA ? SeasonAverage.nba(row) : SeasonAverage.nfl(row);
            if (average != null) averages.add(average);
        }
        return averages;
    }
}
