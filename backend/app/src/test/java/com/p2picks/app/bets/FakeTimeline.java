package com.p2picks.app.bets;

import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.PlayerStatsLookup.ScoreUpdate;
import com.p2picks.app.sports.PlayerStatsLookup.ScoringTotals;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A game timeline set by hand for mode tests: score updates, scoring totals, and per player a current value, the
 * value before overtime (or before any cutoff) and when they first reached a number.
 */
final class FakeTimeline implements GameTimeline {
    final List<ScoreUpdate> scores = new ArrayList<>();
    final List<Play> plays = new ArrayList<>();
    boolean playsOffered;
    final List<ScoringTotals> totals = new ArrayList<>();
    final Map<String, Integer> now = new HashMap<>();
    final Map<String, Integer> before = new HashMap<>();
    final Map<String, Instant> reached = new HashMap<>();
    final Map<String, Boolean> played = new HashMap<>();
    Instant overtime;

    FakeTimeline player(String id, int value, int beforeCutoff, Instant reachedAt) {
        now.put(id, value);
        before.put(id, beforeCutoff);
        if (reachedAt != null) reached.put(id, reachedAt);
        played.put(id, true);
        return this;
    }

    @Override
    public boolean playsOffered() {
        return playsOffered;
    }

    @Override
    public List<Play> plays() {
        return plays;
    }

    @Override
    public List<ScoreUpdate> scores() {
        return scores;
    }

    @Override
    public List<ScoringTotals> scoringTotals() {
        return totals;
    }

    @Override
    public boolean played(String playerId) {
        return played.getOrDefault(playerId, false);
    }

    @Override
    public int value(String playerId, String stat) {
        return now.getOrDefault(playerId, 0);
    }

    @Override
    public Instant overtimeStart() {
        return overtime;
    }

    @Override
    public int valueBefore(String playerId, String stat, Instant cutoff) {
        return before.getOrDefault(playerId, 0);
    }

    @Override
    public Instant firstReached(String playerId, String stat, int target) {
        // "id/stat@target" or "id@target" when a test needs a specific stat or target, else "id" for any.
        Instant inStat = reached.get(playerId + "/" + stat + "@" + target);
        return inStat != null ? inStat : reached.getOrDefault(playerId + "@" + target, reached.get(playerId));
    }
}
