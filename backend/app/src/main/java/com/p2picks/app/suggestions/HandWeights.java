package com.p2picks.app.suggestions;

/**
 * The starting weights every table's ranking begins from (owner decision, 2026-12-21: the same for every table, then
 * each table learns only from its own play). Until the learned ranking ships (suggested bets, Phase 4), they are the
 * ranking. A candidate's score is the sum of each feature times its weight.
 */
final class HandWeights {
    private HandWeights() {}

    static final double[] WEIGHTS = new double[Features.SIZE];

    static {
        double[] w = WEIGHTS;
        // Mode: spreads and totals are what most tables start with; props next; the newer or slower modes later.
        w[0] = 0.6;   // spreads
        w[1] = 0.6;   // totals
        w[2] = 0.5;   // player_props
        w[3] = 0.2;   // king_of_the_hill
        w[4] = 0.35;  // next_score
        w[5] = 0.3;   // predict_drive
        w[6] = 0.15;  // jackblack
        w[7] = 0.1;   // holdem
        // Game timing: something to bet on now beats tonight's late game.
        w[Features.LIVE] = 0.5;
        w[Features.STARTS_SOON] = 0.4;
        w[Features.CLOSE_GAME] = 0.4;
        // Tables usually follow one game at a time: strong, and the learned ranking can lower it per table.
        w[Features.FOCUS_GAME] = 1.2;
        // What this table plays, newest bets first.
        w[Features.TEAM_AFFINITY] = 0.8;
        w[Features.LEAGUE_AFFINITY] = 0.6;
        w[Features.MODE_AFFINITY] = 0.9;
        // A mode the table has moved toward beats one it loved long ago.
        w[Features.MODE_DRIFT] = 0.6;
        w[Features.PLAYER_AFFINITY] = 0.7;
        // The same bet again within hours is rarely wanted.
        w[Features.RECENT_REPEAT] = -1.0;
        // A sportsbook line is a fairer starting line than one the proposer has to guess.
        w[Features.MARKET_LINE] = 0.4;
        // League and time of day: nothing to start with; the learned ranking may find a table's habits.
        w[Features.LEAGUE_NBA] = 0;
        w[Features.LEAGUE_NFL] = 0;
        w[Features.HOUR_SIN] = 0;
        w[Features.HOUR_COS] = 0;
    }

    static double score(double[] features) {
        double score = 0;
        for (int i = 0; i < Features.SIZE; i++) score += WEIGHTS[i] * features[i];
        return score;
    }
}
