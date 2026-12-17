package com.p2picks.app.bets;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * The viewer's in-game buttons in a card game's view ({@code moves}), so the client renders them and never works out
 * whose turn it is or what's allowed: {@code yourMove} says it's the viewer's move (their turn, or the dealer's
 * button), and each option is one button with the move it sends ({@code action}) and whether it's allowed now. Absent
 * when the viewer has nothing to do in the game. Joining, leaving and running it back are the bet's, not here.
 */
record CardGameMoves(boolean yourMove, List<Option> options) {
    /**
     * One button. {@code amount} is what a call costs; {@code min} and {@code max} bound a raise-to total;
     * {@code armed} marks a pre-move that's set (tapping it again sends {@code no_pre_move}); {@code as} picks the
     * button's wording where one move reads two ways (the dealer's flip, hit or stand; a raise that's the first bet).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Option(String action, boolean enabled, Long amount, Long min, Long max, Boolean armed, String as) {
        static Option of(String action, boolean enabled) {
            return new Option(action, enabled, null, null, null, null, null);
        }
    }

    static CardGameMoves of(boolean yourMove, List<Option> options) {
        return new CardGameMoves(yourMove, List.copyOf(options));
    }
}
