package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.WriteOutcome;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hold'em tickets (domain rules, "Hold'em"): propose (the proposer is the first player), join or leave while the join
 * window is open, deal when it closes, then the hands: bets in turn, pre-moves and timeouts, everyone on a fresh stack
 * each hand. Seats, storage, locking and the payout are {@link CardGames}'.
 *
 * <p>Each player's worst case, their whole stack in every hand, is held against their points limit: checked when they
 * join and again at the deal (for the final count), where anyone who can no longer cover it is dropped.
 */
@Service
public class HoldemService implements CardGameMode {
    public static final String MODE = "holdem";
    /** What a player sends: a move on their turn, or a pre-move armed (or cleared) before it. */
    public enum Play {
        FOLD, CHECK, CALL, RAISE, ALL_IN, CHECK_FOLD, CALL_ANY, NO_PRE_MOVE;

        @com.fasterxml.jackson.annotation.JsonValue
        String wire() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** The play named {@code wire} ("all_in"); {@link IllegalArgumentException} for anything else. */
        public static Play of(String wire) {
            for (Play play : values()) if (play.wire().equals(wire)) return play;
            throw new IllegalArgumentException("Invalid action");
        }
    }
    private static final String PROPOSE = "bet.holdem.propose.v1";

    /** {@code amount} only with raise: the raise-to total for this street. */
    record Move(@com.fasterxml.jackson.annotation.JsonProperty(required = true) Play action, Long amount) {}
    /** A whole stack lost in every hand, one hand per player. */
    private static final CardGames.Risk RISK = (bet, players) -> HoldemRules.worstCase(bet.wagerCents(), players);

    private final CardGames games;
    private final BetProposalWriter proposals;
    private final SecureRandom random = new SecureRandom();
    /** Where each hand's deck comes from: its secret's shuffle (tests stack it). */
    private volatile HoldemGame.Decks decks = HoldemGame.FROM_SECRETS;

    HoldemService(CardGames games, BetProposalWriter proposals) {
        this.games = games;
        this.proposals = proposals;
    }

    /** Tests only: deal every hand from {@code decks}; null goes back to the secrets' shuffles. */
    public void dealFrom(HoldemGame.Decks decks) {
        this.decks = decks == null ? HoldemGame.FROM_SECRETS : decks;
    }

    private static HoldemRules rules(CardGames.Bet bet) {
        return HoldemRules.fromConfig(bet.config());
    }

    // ----- Propose and join -----

    /** The wager is the big blind; a 4fun game (0) plays with chips worth nothing. */
    @Transactional
    public BetProposalWriter.Result propose(Jwt jwt, UUID tableId, HoldemRules rules, long wagerCents,
            int durationSec, String key) {
        return propose(jwt, tableId, rules, wagerCents, durationSec, null, key);
    }

    /** A game sent from a suggested bet ({@code suggestionId}; null when it wasn't). */
    @Transactional
    public BetProposalWriter.Result propose(Jwt jwt, UUID tableId, HoldemRules rules, long wagerCents,
            int durationSec, UUID suggestionId, String key) {
        String config = games.write(rules.toMap());
        // The proposer's worst case for the fewest players; joins and the deal check it for the real count.
        long risk = ProposalLimits.forFun(wagerCents) ? 0 : HoldemRules.worstCase(wagerCents, rules.minPlayers());
        BetProposalWriter.Result result = proposals.create(jwt, tableId, key, PROPOSE,
                tableId + "|" + wagerCents + "|" + durationSec + "|" + config
                        + (suggestionId == null ? "" : "|" + suggestionId),
                BetProposalWriter.Gate.HOLDEM, suggestionId,
                () -> new BetProposalWriter.NewBet(MODE, null, config, "Hold'em", "[\"Up\",\"Down\"]",
                        wagerCents, durationSec, null, null, null, risk));
        if (result.outcome() == WriteOutcome.DONE) {
            games.seatProposer(result.betId(), UUID.fromString(jwt.getSubject()), risk);
        }
        return result;
    }

    @Override
    public String mode() {
        return MODE;
    }

    @Override
    @Transactional
    public BetProposalWriter.Result rerun(Jwt jwt, UUID tableId, JsonNode config, long bigBlindCents, int windowSec,
            String key) {
        return propose(jwt, tableId, HoldemRules.fromConfig(config), bigBlindCents, windowSec, key);
    }

    @Override
    @Transactional
    public WriteOutcome join(Jwt jwt, UUID betId, String key) {
        return games.seat(MODE, jwt, betId, true, key, RISK);
    }

    @Override
    @Transactional
    public WriteOutcome leave(Jwt jwt, UUID betId, String key) {
        return games.seat(MODE, jwt, betId, false, key, RISK);
    }

    // ----- Deal and play -----

    /** Deals once the join window has closed. Returns false when it wasn't due or is already dealt. */
    @Override
    @Transactional
    public boolean deal(UUID betId) {
        CardGames.Bet bet = games.lockForDeal(MODE, betId);
        if (bet == null) return false;
        HoldemRules rules = rules(bet);
        List<UUID> players = games.dealIn(bet, RISK, rules.minPlayers());
        games.start(bet, players.size(), rules.minPlayers(), now -> HoldemGame.start(rules, players,
                HoldemRules.bigBlind(bet.wagerCents(), bet.forFun()), random, decks, now));
        return true;
    }

    /**
     * A player's move: {@code fold}, {@code check}, {@code call}, {@code raise} (with {@code amount}, the raise-to
     * total for this street) or {@code all_in} on their turn; and while it isn't your turn a pre-move,
     * {@code check_fold} or {@code call_any}, or {@code no_pre_move} to clear it.
     */
    @Override
    @Transactional
    public WriteOutcome play(Jwt jwt, UUID betId, JsonNode move, String key) {
        Move parsed = JsonBodies.read(move, Move.class);
        boolean raise = parsed.action() == Play.RAISE;
        if (raise != (parsed.amount() != null) || (raise && parsed.amount() <= 0)) {
            throw new IllegalArgumentException("Invalid amount");
        }
        return act(jwt, betId, parsed.action(), raise ? parsed.amount() : 0, key);
    }

    @Transactional
    public WriteOutcome act(Jwt jwt, UUID betId, Play play, long amount, String key) {
        return games.act(MODE, HoldemGame.class, jwt, betId, key, play.wire() + "|" + amount, this::timeout,
                (bet, game, userId, now) -> {
                    switch (play) {
                        case CHECK_FOLD -> game.preMove(userId, HoldemGame.PreMove.CHECK_FOLD);
                        case CALL_ANY -> game.preMove(userId, HoldemGame.PreMove.CALL_ANY);
                        case NO_PRE_MOVE -> game.preMove(userId, null);
                        default -> game.act(rules(bet), userId, HoldemGame.Action.valueOf(play.name()), amount, decks,
                                now);
                    }
                });
    }

    /** Applies a lapsed timer (the worker). Returns whether the game moved on. */
    @Override
    @Transactional
    public boolean expire(UUID betId) {
        return games.expire(MODE, HoldemGame.class, betId, this::timeout);
    }

    private boolean timeout(CardGames.Bet bet, HoldemGame game, long now) {
        return game.timeout(rules(bet), decks, now);
    }

    /** Players in joining order. */
    List<UUID> players(UUID betId) {
        return games.players(betId);
    }

    // ----- Reading -----

    /**
     * What a player can do on their turn (demo bots read this; it shows only what that player can see).
     * {@code madeHand} is the best hand they've made with the board, 0 (high card) to 8 (straight flush), or −1
     * before the flop.
     */
    public record Turn(List<String> hole, List<String> board, long toCall, long pot, long minRaiseTo,
            long maxRaiseTo, boolean canRaise, long bigBlind, int madeHand) {}

    @Transactional(readOnly = true)
    public Optional<Turn> turn(UUID betId, UUID userId) {
        HoldemGame game = games.load(betId, HoldemGame.class);
        if (game == null || !userId.equals(game.toActId())) return Optional.empty();
        HoldemGame.Seat seat = game.seatOf(userId);
        int made = -1;
        if (!game.board.isEmpty()) {
            List<String> cards = new ArrayList<>(seat.hole);
            cards.addAll(game.board);
            made = HandEvaluator.best(cards).category().ordinal();
        }
        return Optional.of(new Turn(List.copyOf(seat.hole), List.copyOf(game.board), game.toCall(seat),
                game.pot(), game.minRaiseTo(seat), game.maxRaiseTo(seat), game.canRaise(seat), game.bigBlind, made));
    }

    /**
     * What {@code viewer} may see (domain rules, "Hold'em", "Who sees what"): never the deck, and only your own hole
     * cards while a hand is on. At a showdown everyone still in shows.
     * Stacks, bets, the board and whose turn it is are public, as at a real table. Each hand's shuffle commitment is shown from the deal; once the game is over every secret and every hand is revealed (the audit).
     */
    @Override
    public CardGameSettings settings() {
        HoldemRules d = HoldemRules.defaults();
        return new CardGameSettings(
                new CardGameSettings.Range(HoldemRules.MIN_DECISION_SEC, HoldemRules.MAX_DECISION_SEC),
                new CardGameSettings.Range(HoldemRules.MIN_PLAYERS, HoldemRules.MAX_PLAYERS), HoldemRules.STACK_BIG_BLINDS,
                java.util.Map.of("decisionSec", d.decisionSec(), "minPlayers", d.minPlayers(),
                        "maxPlayers", d.maxPlayers()));
    }

    @Override
    public long worstCase(JsonNode rules, long wagerCents, int players) {
        HoldemRules.parse(rules);
        return HoldemRules.worstCase(wagerCents, players);
    }

    @Override
    public CardGameSettings.Range players(JsonNode rules) {
        HoldemRules parsed = HoldemRules.parse(rules);
        return new CardGameSettings.Range(parsed.minPlayers(), parsed.maxPlayers());
    }

    @Override
    @Transactional(readOnly = true)
    public CardGameView.Holdem view(UUID betId, UUID viewer) {
        HoldemGame game = games.load(betId, HoldemGame.class);
        if (game == null) return CardGameView.Holdem.waiting(games.players(betId));
        boolean over = HoldemGame.DONE.equals(game.phase);
        boolean play = HoldemGame.PLAY.equals(game.phase);
        String deadline = game.deadline > 0 ? Instant.ofEpochMilli(game.deadline).toString() : null;
        UUID toAct = play ? game.toActId() : null;
        List<CardGameView.Holdem.Seat> seats = null;
        CardGameView.Holdem.Me me = null;
        CardGameMoves moves = null;
        if (play) {
            seats = new ArrayList<>();
            for (HoldemGame.Seat seat : game.seats) {
                seats.add(new CardGameView.Holdem.Seat(seat.userId, seat.committed, seat.contributed, seat.folded,
                        seat.allIn));
            }
            HoldemGame.Seat mine = game.seatOf(viewer);
            if (mine != null) {
                // Your best hand so far, once the flop is out (only ever your own cards and the public board).
                String handName = null;
                if (game.board.size() >= 3) {
                    List<String> cards = new ArrayList<>(mine.hole);
                    cards.addAll(game.board);
                    handName = HandEvaluator.best(cards).name();
                }
                me = new CardGameView.Holdem.Me(mine.hole, handName);
                moves = moves(game, mine, viewer.equals(toAct));
            }
        } else if (HoldemGame.RESULTS.equals(game.phase)) {
            List<String> hole = game.history.getLast().holes.get(viewer);
            if (hole != null) me = new CardGameView.Holdem.Me(hole, null);
        }
        List<CardGameView.Holdem.Hand> history = new ArrayList<>();
        for (HoldemGame.Hand hand : game.history) history.add(hand(hand, over));
        return new CardGameView.Holdem(MODE, game.phase, null, game.hand, game.hands, game.order, game.bigBlind,
                game.smallBlind, game.stack, game.stacks, game.totals, deadline,
                play ? game.buttonId : null, play ? game.smallBlindId : null, play ? game.bigBlindId : null,
                play ? game.street : null, play ? game.board : null, play ? game.pot() : null,
                play ? game.currentBet : null, toAct, seats, me, moves, history,
                CardGameView.Shuffle.of(game.secrets, over));
    }

    /**
     * The viewer's buttons. On their turn: fold; check, or call with its cost; and raise with its bounds (worded as a
     * bet when nobody has bet this street), or all in when a raise isn't open. While they're still in the hand and
     * it isn't their turn, the pre-moves, the one that's set marked. Null once they've folded or are all in.
     */
    private static CardGameMoves moves(HoldemGame game, HoldemGame.Seat mine, boolean turn) {
        if (turn) {
            long toCall = game.toCall(mine);
            long max = game.maxRaiseTo(mine);
            List<CardGameMoves.Option> options = new ArrayList<>();
            options.add(CardGameMoves.Option.of("fold", true));
            options.add(toCall == 0 ? CardGameMoves.Option.of("check", true)
                    : new CardGameMoves.Option("call", true, toCall, null, null, null, null));
            if (game.canRaise(mine) && max > game.currentBet) {
                options.add(new CardGameMoves.Option("raise", true, null, game.minRaiseTo(mine), max, null,
                        game.currentBet == 0 ? "bet" : null));
            } else {
                // All in only adds something when the stack is more than the call (otherwise calling is all in).
                options.add(CardGameMoves.Option.of("all_in", toCall < game.stacks.get(mine.userId)));
            }
            return CardGameMoves.of(true, options);
        }
        if (mine.folded || mine.allIn) return null;
        return CardGameMoves.of(false, List.of(
                new CardGameMoves.Option("check_fold", true, null, null, null,
                        mine.preMove == HoldemGame.PreMove.CHECK_FOLD, null),
                new CardGameMoves.Option("call_any", true, null, null, null,
                        mine.preMove == HoldemGame.PreMove.CALL_ANY, null)));
    }

    private static CardGameView.Holdem.Hand hand(HoldemGame.Hand hand, boolean over) {
        List<CardGameView.Holdem.Pot> pots = new ArrayList<>();
        for (HoldemGame.Pot pot : hand.pots) pots.add(new CardGameView.Holdem.Pot(pot.amount, pot.winners, pot.handName));
        // Everyone's cards only once the game is over: the audit reveals every deck then anyway.
        return new CardGameView.Holdem.Hand(hand.number, hand.buttonId, hand.smallBlindId, hand.bigBlindId, hand.board,
                hand.showdown, pots, hand.shown, hand.handNames, hand.atShowdown, hand.deltas, over ? hand.holes : null);
    }
}
