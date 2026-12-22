package com.p2picks.app.suggestions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;

/**
 * One bet the feed could suggest, with terms that would pass {@code POST /tables/{tableId}/bets} as they stand (the
 * proposal's own draft checked them). {@code config} is a sports bet's line, stat, players and targets as a proposal
 * sends them, or a card game's rules as its bet stores them (what its ticket reads); {@code rules} is a card game's
 * rules as a proposal sends them (null for sports). {@code key} names the kind of bet without its line or targets,
 * so a feed session shows each kind once and a table's open bet of that kind hides it.
 */
record Candidate(String key, String mode, String league, String gameId, ObjectNode config, JsonNode rules,
                 Boolean includesOvertime, String question, List<String> choices, Facts facts) {
    Candidate {
        choices = List.copyOf(choices);
    }

    /**
     * What the ranking reads about the bet's game and players. {@code margin} is the live score difference (null before
     * the start); {@code teams} the game's two abbreviations; {@code marketLine} whether the line is the sportsbooks'
     * median rather than a season average. All empty for a card game.
     */
    record Facts(boolean live, Instant startsAt, Integer margin, List<String> teams, List<String> players,
                 boolean marketLine) {
        Facts {
            teams = List.copyOf(teams);
            players = List.copyOf(players);
        }

        static final Facts CARD_GAME = new Facts(false, null, null, List.of(), List.of(), false);
    }

    /** A kind of bet: the mode, then its game, players and stat where it has them ("player_props:NBA-1:NBA-7:points"). */
    static String key(String mode, String gameId, List<String> players, String stat) {
        StringBuilder key = new StringBuilder(mode);
        if (gameId != null) key.append(':').append(gameId);
        if (!players.isEmpty()) key.append(':').append(String.join(",", players));
        if (stat != null) key.append(':').append(stat);
        return key.toString();
    }
}
