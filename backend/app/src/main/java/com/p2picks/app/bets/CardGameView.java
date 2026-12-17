package com.p2picks.app.bets;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A card game as one viewer sees it ({@code GET /bets/{id}/game}): typed, so the shape is checked here and matches
 * {@code JackblackGame} and {@code HoldemGame} in the API spec. Absent fields are left out (a waiting game is just its
 * mode, phase and players).
 */
sealed interface CardGameView permits CardGameView.Jackblack, CardGameView.Holdem {
    /** One round's shuffle commitment; its secret (deck count and seed) only once the game is over. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Shuffle(int round, String commitment, Integer decks, String seed) {
        static List<Shuffle> of(List<CardShuffle.Secret> secrets, boolean over) {
            List<Shuffle> shuffles = new ArrayList<>();
            for (CardShuffle.Secret secret : secrets) {
                shuffles.add(new Shuffle(secret.round, secret.commitment(), over ? secret.decks : null,
                        over ? secret.seed : null));
            }
            return shuffles;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Jackblack(String mode, String phase, List<UUID> players, Integer round, Integer rounds, List<UUID> order,
                     String deadline, UUID dealerId, List<String> dealer, Integer dealerTotal, UUID turnId,
                     List<Seat> seats, CardGameMoves moves, List<Shuffle> shuffles, Map<UUID, Long> totals,
                     List<Round> history) implements CardGameView {
        static Jackblack waiting(List<UUID> players) {
            return new Jackblack(JackblackService.MODE, "waiting", players, null, null, null, null, null, null, null,
                    null, null, null, null, null, null);
        }

        /** A seat's hands; a finished round's seat adds its result. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Seat(UUID userId, List<Hand> hands, Long deltaCents) {}

        /** {@code result} and {@code deltaCents} once the hand is settled. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Hand(List<String> cards, int total, boolean soft, long stakeCents, boolean doubled, boolean done,
                    boolean current, String result, Long deltaCents) {}

        record Round(int number, UUID dealerId, List<String> dealer, int dealerTotal, long dealerDeltaCents,
                     List<Seat> seats) {}
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Holdem(String mode, String phase, List<UUID> players, Integer hand, Integer hands, List<UUID> order,
                  Long bigBlindCents, Long smallBlindCents, Long stackCents, Map<UUID, Long> stacks,
                  Map<UUID, Long> totals, String deadline, UUID buttonId, UUID smallBlindId, UUID bigBlindId,
                  String street, List<String> board, Long pot, Long currentBet, UUID toActId, List<Seat> seats,
                  Me me, CardGameMoves moves, List<Hand> history, List<Shuffle> shuffles) implements CardGameView {
        static Holdem waiting(List<UUID> players) {
            return new Holdem(HoldemService.MODE, "waiting", players, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        record Seat(UUID userId, long committed, long contributed, boolean folded, boolean allIn) {}

        /** Your own hole cards, and your best hand once the flop is out. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Me(List<String> hole, String handName) {}

        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Pot(long amount, List<UUID> winners, String handName) {}

        /** A finished hand; everyone's {@code holes} only once the game is over. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        record Hand(int number, UUID buttonId, UUID smallBlindId, UUID bigBlindId, List<String> board,
                    boolean showdown, List<Pot> pots, Map<UUID, List<String>> shown, Map<UUID, String> handNames,
                    List<UUID> atShowdown, Map<UUID, Long> deltas, Map<UUID, List<String>> holes) {}
    }
}
