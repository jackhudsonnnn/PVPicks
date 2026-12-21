package com.p2picks.app.sports;

import com.p2picks.app.sports.PlayerStatsLookup.ScoreUpdate;
import com.p2picks.app.sports.PlayerStatsLookup.ScoringTotals;
import java.time.Instant;
import java.util.List;

/**
 * What the feed showed of one game over time, as sports outcomes read it: the score updates, each team's scoring
 * totals, each player's stat lines with when they changed, and the play-by-play. Outcomes ask the timeline, never
 * the tables, so a mode decides from one picture of the game ({@link GameTimelines} builds it from what's stored).
 */
public interface GameTimeline {
    /**
     * One play, in game order ({@code order}), as first seen ({@code firstSeenAt}). Scores are both teams' scores
     * after the play (null when the provider left them out); {@code scoreValue} is the points it scored when the
     * provider says (NBA). {@code participants} are player ids ({@code NBA-…}); in an NBA scoring play the first is
     * the scorer. {@code type} is the provider's play type ("Rush", "Punt", "Kickoff", …) and {@code team} the
     * team it lists (NFL: the team with the ball after the play: a kickoff or punt lists the receiver, a takeaway the
     * team that took the ball, a score the scorer).
     */
    record Play(long order, Instant firstSeenAt, Integer period, boolean scoring, Integer scoreValue, Integer home,
                Integer away, List<String> participants, String type, String team) {
        public Play {
            participants = List.copyOf(participants);
        }
    }

    /** Whether the league's plan includes play-by-play, so plays are expected for the game. */
    boolean playsOffered();

    /** The game's plays in game order (empty without play-by-play). */
    List<Play> plays();

    /** Each change of the score, in the order seen. */
    List<ScoreUpdate> scores();

    /** Each team's scoring totals from its players' stat lines, one entry per stats fetch that changed them. */
    List<ScoringTotals> scoringTotals();

    /** Whether the player appeared in the game (NBA: any minutes; NFL: a stat row). */
    boolean played(String playerId);

    /** The player's current value of the stat (0 without a line). */
    int value(String playerId, String stat);

    /** When the game was first seen in overtime, or null if it never was. */
    Instant overtimeStart();

    /** The player's stat as last observed before {@code cutoff} (0 without an earlier observation). */
    int valueBefore(String playerId, String stat, Instant cutoff);

    /** When the player's stat was first observed at or above {@code target}, or null. */
    Instant firstReached(String playerId, String stat, int target);

    /** The score as last seen at or before {@code at}: 0–0 before the first update. */
    default ScoreUpdate scoreAt(Instant at) {
        ScoreUpdate found = new ScoreUpdate(at, null, 0, 0);
        for (ScoreUpdate update : scores()) {
            if (update.observedAt().isAfter(at)) break;
            found = update;
        }
        return found;
    }
}
