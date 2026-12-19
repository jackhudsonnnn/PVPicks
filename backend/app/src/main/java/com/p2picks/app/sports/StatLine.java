package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One player's whole-game line in canonical stat keys (ADR 0005). Every provider maps into these keys; the player
 * modes read only them. {@code played} decides player-prop washes: an NBA player played with any minutes; an NFL
 * player played when the provider lists a row for them (it lists only players who recorded something).
 */
public record StatLine(League league, String gameProviderId, FeedPlayer player, boolean played,
                       Map<String, Integer> stats) {
    /** Canonical stats per league, in the order the proposal sheet offers them. */
    public static final Map<League, List<Stat>> STATS = Map.of(
            League.NBA, List.of(new Stat("points", "Points Scored"), new Stat("rebounds", "Rebounds"),
                    new Stat("assists", "Assists"), new Stat("threes", "Threes Made"),
                    new Stat("stocks", "Steals + Blocks")),
            League.NFL, List.of(new Stat("passing_yards", "Passing Yards"),
                    new Stat("rushing_yards", "Rushing Yards"), new Stat("receiving_yards", "Receiving Yards"),
                    new Stat("receptions", "Receptions"), new Stat("touchdowns", "Touchdowns")));

    public record Stat(String key, String label) {}

    /**
     * Scoring keys that aren't offered as bet stats: Next Score sums them per team to tell what scored. NFL: kickers'
     * field goals and extra points (with {@code touchdowns}); NBA: made 2-pointers and free throws (with
     * {@code threes}).
     */
    public static final Map<League, List<String>> SCORING = Map.of(
            League.NFL, List.of("field_goals", "extra_points"),
            League.NBA, List.of("twos", "free_throws"));

    public StatLine {
        Objects.requireNonNull(league, "league");
        Objects.requireNonNull(player, "player");
        stats = Map.copyOf(stats);
    }

    /** NBA row from {@code /v1/stats}; null when the player or game can't be read. */
    static StatLine nba(JsonNode row) {
        return nba(row, row.path("team"), row.path("game").path("id").asText(""));
    }

    /**
     * NBA player row from a live box score, where the team and game come from the enclosing objects; the stat fields
     * are the same as in {@code /v1/stats}.
     */
    static StatLine nba(JsonNode row, JsonNode team, String game) {
        FeedPlayer player = FeedPlayer.from(League.NBA, row.path("player"), team);
        if (player == null || game == null || game.isEmpty()) return null;
        Map<String, Integer> stats = new LinkedHashMap<>();
        stats.put("points", count(row, "pts"));
        stats.put("rebounds", count(row, "reb"));
        stats.put("assists", count(row, "ast"));
        stats.put("threes", count(row, "fg3m"));
        stats.put("stocks", count(row, "stl") + count(row, "blk"));
        // Made field goals include threes; Next Score counts the rest as twos, and free throws apart.
        stats.put("twos", count(row, "fgm") - count(row, "fg3m"));
        stats.put("free_throws", count(row, "ftm"));
        return new StatLine(League.NBA, game, player, minutesPlayed(row.path("min").asText("")), stats);
    }

    /**
     * NFL row from {@code /nfl/v1/stats}. The provider sends null for stats a player didn't record (a known
     * deviation from its spec), which count as zero. "Touchdowns" are every touchdown the player scored: rushing,
     * receiving, returns, fumble recoveries and interceptions; passing touchdowns go to the receiver, not the passer.
     */
    static StatLine nfl(JsonNode row) {
        FeedPlayer player = FeedPlayer.from(League.NFL, row.path("player"), row.path("team"));
        String game = row.path("game").path("id").asText("");
        if (player == null || game.isEmpty()) return null;
        Map<String, Integer> stats = new LinkedHashMap<>();
        stats.put("passing_yards", count(row, "passing_yards"));
        stats.put("rushing_yards", count(row, "rushing_yards"));
        stats.put("receiving_yards", count(row, "receiving_yards"));
        stats.put("receptions", count(row, "receptions"));
        // Every touchdown the player scored himself (owner decision, 2026-11-15): rushing, receiving, kick and punt
        // returns, fumble recoveries and interceptions. Passing touchdowns go to the receiver. A fumbled kick or punt
        // returned for a score shows in the feed as both a return and a fumble touchdown, so those two count as the
        // larger of them, not the sum (owner decision, 2026-12-19: one in 15 finals double-counted it).
        int returns = count(row, "kick_return_touchdowns") + count(row, "punt_return_touchdowns");
        stats.put("touchdowns", count(row, "rushing_touchdowns") + count(row, "receiving_touchdowns")
                + Math.max(returns, count(row, "fumbles_touchdowns")) + count(row, "interception_touchdowns"));
        stats.put("field_goals", count(row, "field_goals_made"));
        stats.put("extra_points", count(row, "extra_points_made"));
        return new StatLine(League.NFL, game, player, true, stats);
    }

    /** A whole-number stat; null or missing is zero. Yards can be negative (a loss). */
    private static int count(JsonNode row, String field) {
        JsonNode value = row.path(field);
        return value.isNumber() ? value.asInt() : 0;
    }

    /** NBA minutes as "MM:SS", "MM" or blank; any time on the court counts. */
    static boolean minutesPlayed(String minutes) {
        String trimmed = minutes == null ? "" : minutes.trim();
        if (trimmed.isEmpty()) return false;
        for (char c : trimmed.toCharArray()) {
            if (c >= '1' && c <= '9') return true;
        }
        return false;
    }
}
