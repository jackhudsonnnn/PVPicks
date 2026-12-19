package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Sports bets for mode tests, with the config each mode stores. */
final class Bets {
    private Bets() {}

    /** Totals or Spreads at {@code line}. */
    static SportsBet score(String mode, String line, boolean overtime, List<String> choices) {
        return new SportsBet(mode, overtime, choices, null, config().put("line", new BigDecimal(line)));
    }

    /** Player Props: one player's stat against a line. */
    static SportsBet props(String player, String stat, String line, boolean overtime, Instant lockedAt) {
        ObjectNode config = config().put("line", new BigDecimal(line)).put("stat", stat);
        config.putArray("players").add(player);
        return new SportsBet("player_props", overtime, List.of("Over", "Under"), lockedAt, config);
    }

    /** King Of The Hill: two players, each with their own stat and target. */
    static SportsBet king(List<String> players, List<String> stats, List<Integer> targets, boolean overtime,
            List<String> choices, Instant lockedAt) {
        ObjectNode config = config();
        players.forEach(config.putArray("players")::add);
        stats.forEach(config.putArray("stats")::add);
        targets.forEach(config.putArray("targets")::add);
        return new SportsBet("king_of_the_hill", overtime, choices, lockedAt, config);
    }

    static SportsBet nextScore(List<String> choices, Instant lockedAt) {
        return new SportsBet("next_score", true, choices, lockedAt, config());
    }

    static SportsBet predictDrive(Instant lockedAt) {
        return new SportsBet("predict_drive", false, PredictDriveMode.CHOICES, lockedAt, config());
    }

    /** The bet's automatic result from its mode. */
    static SportsOutcome.Result decide(SportsBet bet, com.p2picks.app.sports.GameLookup.Game game,
            Instant suspendedSince, Instant now, com.p2picks.app.sports.GameTimeline timeline) {
        return bet.definition().decide(bet, game, suspendedSince, now, timeline);
    }

    private static ObjectNode config() {
        return JsonNodeFactory.instance.objectNode();
    }
}
