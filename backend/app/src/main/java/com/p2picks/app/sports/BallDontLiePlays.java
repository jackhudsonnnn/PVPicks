package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * BallDontLie play-by-play (GOAT): {@code /nba/v1/plays} returns a whole game in one response; {@code /nfl/v1/plays}
 * pages, 100 plays a page (a game is about 180). Neither has a since-cursor. A play without a game or order is
 * skipped; when the provider lists a play twice, its last listing wins.
 */
@Component
class BallDontLiePlays implements PlayFeed {
    private final BallDontLieClient client;

    BallDontLiePlays(BallDontLieClient client) {
        this.client = client;
    }

    @Override
    public List<FeedPlay> plays(League league, String providerGameId) throws FeedUnavailable {
        List<JsonNode> rows = league == League.NBA
                ? client.rows(league, "plays", "/nba/v1/plays", uri -> uri.queryParam("game_id", providerGameId))
                : client.rows(league, "plays", "/nfl/v1/plays",
                        uri -> uri.queryParam("game_id", providerGameId).queryParam("per_page", 100));
        return parse(league, rows);
    }

    /** Plays in response rows, sorted by order, one per order. */
    static List<FeedPlay> parse(League league, Iterable<JsonNode> rows) {
        java.util.Map<Long, FeedPlay> byOrder = new java.util.HashMap<>();
        for (JsonNode row : rows) {
            FeedPlay play = league == League.NBA ? nba(row) : nfl(row);
            if (play != null) byOrder.put(play.order(), play);
        }
        List<FeedPlay> plays = new ArrayList<>(byOrder.values());
        plays.sort(Comparator.comparingLong(FeedPlay::order));
        return plays;
    }

    /** NBA: {@code order} counts from 1; participants are player ids; {@code score_value} is the points scored. */
    static FeedPlay nba(JsonNode row) {
        String game = row.path("game_id").asText("");
        JsonNode order = row.path("order");
        if (game.isEmpty() || !order.canConvertToLong()) return null;
        List<String> participants = new ArrayList<>();
        for (JsonNode id : row.path("participants")) {
            if (id.canConvertToLong()) participants.add(id.asText());
        }
        return new FeedPlay(League.NBA, game, order.asText(), order.asLong(), integer(row, "period"),
                text(row, "clock"), text(row, "type"), text(row, "text"), row.path("scoring_play").asBoolean(false),
                integer(row, "score_value"), integer(row, "home_score"), integer(row, "away_score"),
                text(row.path("team"), "abbreviation"), participants,
                BallDontLieGames.instant(row.path("wallclock").asText(null)));
    }

    /**
     * NFL: the play id is numeric and grows through the game (it's the game id followed by a sequence number), so it
     * is the order; participants are objects with a player id and a role.
     */
    static FeedPlay nfl(JsonNode row) {
        String game = row.path("game").path("id").asText("");
        String id = row.path("id").asText("");
        if (game.isEmpty() || !id.matches("\\d{1,18}")) return null;
        List<String> participants = new ArrayList<>();
        for (JsonNode participant : row.path("participants")) {
            JsonNode player = participant.path("player_id");
            if (player.canConvertToLong()) participants.add(player.asText());
        }
        String type = text(row, "type_text");
        return new FeedPlay(League.NFL, game, id, Long.parseLong(id), integer(row, "period"),
                text(row, "clock_display"), type == null ? text(row, "type_slug") : type, text(row, "text"),
                row.path("scoring_play").asBoolean(false), null, integer(row, "home_score"),
                integer(row, "away_score"), text(row.path("team"), "abbreviation"), participants,
                BallDontLieGames.instant(row.path("wallclock").asText(null)));
    }

    private static Integer integer(JsonNode row, String field) {
        JsonNode value = row.path(field);
        return value.isInt() ? value.asInt() : null;
    }

    private static String text(JsonNode row, String field) {
        JsonNode value = row.path(field);
        if (!value.isTextual() || value.asText().isBlank()) return null;
        return value.asText().trim();
    }
}
