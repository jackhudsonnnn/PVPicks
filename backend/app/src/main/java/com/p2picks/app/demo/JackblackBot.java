package com.p2picks.app.demo;

import com.p2picks.app.bets.JackblackRules;
import com.p2picks.app.bets.JackblackService;
import java.util.Random;

/**
 * How demo bots play Jackblack: a simplified basic strategy (split pairs by the usual chart, so a split shows up every
 * few dozen hands where the rules allow it; double 10 or 11 against a weak dealer card; stand on hard 17+, soft 18+,
 * and 13–16 against a dealer 2–6), and the rules they propose with.
 */
final class JackblackBot {
    private JackblackBot() {}

    static String move(JackblackService.Turn turn) {
        int up = turn.dealerUp();
        if (turn.canSplit() && splits(turn.cards().getFirst().charAt(0), up)) return "split";
        int total = turn.total();
        if (turn.canDouble() && !turn.soft() && (total == 11 || (total == 10 && up < 10))) return "double";
        if (turn.soft()) return total >= 18 ? "stand" : "hit";
        if (total >= 17) return "stand";
        if (total >= 13) return up <= 6 ? "stand" : "hit";
        if (total == 12) return up >= 4 && up <= 6 ? "stand" : "hit";
        return "hit";
    }

    /**
     * The usual pair-splitting chart against the dealer's up card (2–11, 11 an ace): always aces and eights; nines
     * except against 7, 10 or an ace; twos, threes and sevens against 2–7; sixes against 2–6; fours against 5–6; never
     * tens or fives.
     */
    static boolean splits(char rank, int up) {
        return switch (rank) {
            case 'A', '8' -> true;
            case '9' -> up <= 9 && up != 7;
            case '2', '3', '7' -> up <= 7;
            case '6' -> up <= 6;
            case '4' -> up == 5 || up == 6;
            default -> false;
        };
    }

    /** Rules for a bot's own game: mostly the defaults, with the odd variation. */
    static JackblackRules rules(Random random) {
        JackblackRules d = JackblackRules.defaults();
        return new JackblackRules(random.nextDouble() < 0.8, random.nextDouble() < 0.8, random.nextDouble() < 0.8 ? "3:2" : "6:5",
                d.decisionSec(), d.minPlayers(), d.maxPlayers());
    }
}
