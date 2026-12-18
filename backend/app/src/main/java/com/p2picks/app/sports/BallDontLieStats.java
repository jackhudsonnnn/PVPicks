package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** BallDontLie per-game player stats ({@code /v1/stats}, {@code /nfl/v1/stats}), mapped by {@link StatLine}. */
@Component
class BallDontLieStats implements PlayerStatsFeed {
    private final BallDontLieClient client;

    BallDontLieStats(BallDontLieClient client) {
        this.client = client;
    }

    /**
     * Every player's line for a few games in one request (several pages if needed, up to
     * {@link BallDontLieClient#MAX_PAGES}). Unreadable rows and rows for other games are skipped.
     */
    @Override
    public Map<String, List<StatLine>> playerStats(League league, List<String> providerGameIds)
            throws FeedUnavailable {
        List<JsonNode> rows = client.rows(league, "stats", league == League.NBA ? "/v1/stats" : "/nfl/v1/stats",
                uri -> {
                    for (String id : providerGameIds) uri.queryParam("game_ids[]", id);
                    uri.queryParam("per_page", 100);
                });
        Map<String, List<StatLine>> lines = new LinkedHashMap<>();
        for (String id : providerGameIds) lines.put(id, new ArrayList<>());
        for (StatLine line : parse(league, rows)) {
            if (lines.containsKey(line.gameProviderId())) lines.get(line.gameProviderId()).add(line);
        }
        return lines;
    }

    /** Player lines in response rows; unreadable rows are skipped. */
    static List<StatLine> parse(League league, Iterable<JsonNode> rows) {
        List<StatLine> lines = new ArrayList<>();
        for (JsonNode row : rows) {
            StatLine line = league == League.NBA ? StatLine.nba(row) : StatLine.nfl(row);
            if (line != null) lines.add(line);
        }
        return lines;
    }
}
