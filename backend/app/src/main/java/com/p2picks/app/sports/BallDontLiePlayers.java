package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** BallDontLie active players ({@code /v1/players/active}, {@code /nfl/v1/players/active}), 100 a page. */
@Component
class BallDontLiePlayers implements PlayerFeed {
    private final BallDontLieClient client;

    BallDontLiePlayers(BallDontLieClient client) {
        this.client = client;
    }

    @Override
    public PlayerPage activePlayers(League league, String cursor) throws FeedUnavailable {
        BallDontLieClient.Page page = client.page(league, "players_active",
                league == League.NBA ? "/v1/players/active" : "/nfl/v1/players/active",
                uri -> uri.queryParam("per_page", 100), cursor);
        return new PlayerPage(parse(league, page.data()), page.nextCursor());
    }

    /** Players in response rows, with their team; rows without a usable id are skipped. */
    static List<FeedPlayer> parse(League league, Iterable<JsonNode> rows) {
        List<FeedPlayer> players = new ArrayList<>();
        for (JsonNode row : rows) {
            FeedPlayer player = FeedPlayer.from(league, row, row.path("team"));
            if (player != null) players.add(player);
        }
        return players;
    }
}
