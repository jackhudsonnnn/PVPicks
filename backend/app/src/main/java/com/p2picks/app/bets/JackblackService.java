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
 * Jackblack tickets (domain rules, "Jackblack"): propose (the proposer is the first player), join or leave while the
 * join window is open, deal when it closes, players' turns in order, the dealer's button and timeouts. Seats, storage,
 * locking and the payout are {@link CardGames}'.
 *
 * <p>Every player's worst case over the whole ticket is held against their points limit: checked when they join,
 * and again at the deal, where anyone who can no longer cover it is dropped, latest joiner first.
 */
@Service
public class JackblackService implements CardGameMode {
    public static final String MODE = "jackblack";
    private static final java.util.Set<String> MOVES = java.util.Set.of("hit", "stand", "double", "split", "deal");

    record Move(@com.fasterxml.jackson.annotation.JsonProperty(required = true) String action) {}
    private static final String PROPOSE = "bet.jackblack.propose.v1";
    /** Everyone's worst case with this many players. */
    private static final CardGames.Risk RISK =
            (bet, players) -> rules(bet).worstCase(bet.wagerCents(), players);

    private final CardGames games;
    private final BetProposalWriter proposals;
    private final SecureRandom random = new SecureRandom();
    /** Where each round's shoe comes from: its secret's shuffle (tests stack it). */
    private volatile JackblackGame.Shoes shoes = JackblackGame.FROM_SECRETS;

    JackblackService(CardGames games, BetProposalWriter proposals) {
        this.games = games;
        this.proposals = proposals;
    }

    /** Tests only: deal every round from {@code shoes}; null goes back to the secrets' shuffles. */
    public void dealFrom(JackblackGame.Shoes shoes) {
        this.shoes = shoes == null ? JackblackGame.FROM_SECRETS : shoes;
    }

    private static JackblackRules rules(CardGames.Bet bet) {
        return JackblackRules.fromConfig(bet.config());
    }

    // ----- Propose and join -----

    /** The proposer joins their own ticket, so their worst case for the fewest players has to fit. */
    @Transactional
    public BetProposalWriter.Result propose(Jwt jwt, UUID tableId, JackblackRules rules, long anteCents,
            int durationSec, String key) {
        return propose(jwt, tableId, rules, anteCents, durationSec, null, key);
    }

    /** A game sent from a suggested bet ({@code suggestionId}; null when it wasn't). */
    @Transactional
    public BetProposalWriter.Result propose(Jwt jwt, UUID tableId, JackblackRules rules, long anteCents,
            int durationSec, UUID suggestionId, String key) {
        String config = games.write(rules.toMap());
        long risk = ProposalLimits.forFun(anteCents) ? 0 : rules.worstCase(anteCents, rules.minPlayers());
        BetProposalWriter.Result result = proposals.create(jwt, tableId, key, PROPOSE,
                tableId + "|" + anteCents + "|" + durationSec + "|" + config
                        + (suggestionId == null ? "" : "|" + suggestionId),
                BetProposalWriter.Gate.JACKBLACK, suggestionId,
                () -> new BetProposalWriter.NewBet(MODE, null, config, "Jackblack", "[\"Up\",\"Down\"]",
                        anteCents, durationSec, null, null, null, risk));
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
    public BetProposalWriter.Result rerun(Jwt jwt, UUID tableId, JsonNode config, long anteCents, int windowSec,
            String key) {
        return propose(jwt, tableId, JackblackRules.fromConfig(config), anteCents, windowSec, key);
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
        JackblackRules rules = rules(bet);
        List<UUID> players = games.dealIn(bet, RISK, rules.minPlayers());
        games.start(bet, players.size(), rules.minPlayers(),
                now -> JackblackGame.start(rules, players, bet.wagerCents(), random, shoes, now));
        return true;
    }

    /** {@code {action}}: see {@link #act}. */
    @Override
    @Transactional
    public WriteOutcome play(Jwt jwt, UUID betId, JsonNode move, String key) {
        String action = JsonBodies.read(move, Move.class).action();
        if (!MOVES.contains(action)) throw new IllegalArgumentException("Invalid action");
        return act(jwt, betId, action, key);
    }

    /** {@code hit}, {@code stand}, {@code double} or {@code split} for a player; {@code deal} for the round's dealer. */
    @Transactional
    public WriteOutcome act(Jwt jwt, UUID betId, String action, String key) {
        return games.act(MODE, JackblackGame.class, jwt, betId, key, action, this::timeout,
                (bet, game, userId, now) -> {
                    if (action.equals("deal")) {
                        if (!game.dealerId().equals(userId)) throw new NotAllowed("You aren't dealing this round.");
                        game.dealerStep(rules(bet), shoes, now);
                    } else {
                        game.choose(rules(bet), userId,
                                JackblackGame.Action.valueOf(action.toUpperCase(Locale.ROOT)), shoes, now);
                    }
                });
    }

    /** Applies a lapsed timer (the worker). Returns whether the game moved on. */
    @Override
    @Transactional
    public boolean expire(UUID betId) {
        return games.expire(MODE, JackblackGame.class, betId, this::timeout);
    }

    private boolean timeout(CardGames.Bet bet, JackblackGame game, long now) {
        return game.timeout(rules(bet), shoes, now);
    }

    // ----- Reading -----

    /** What a player can decide right now (demo bots read this; it shows only what that player can see). */
    public record Turn(List<String> cards, int total, boolean soft, int dealerUp, boolean canDouble,
            boolean canSplit) {}

    @Transactional(readOnly = true)
    public Optional<Turn> turn(UUID betId, UUID userId) {
        JackblackGame game = games.load(betId, JackblackGame.class);
        if (game == null || !game.deciding(userId)) return Optional.empty();
        JackblackRules rules = rules(betId);
        JackblackGame.Seat seat = game.seatOf(userId);
        JackblackGame.Hand hand = JackblackGame.current(seat);
        String up = game.dealer.getFirst();
        int dealerUp = JackblackGame.rank(up) == 'A' ? 11 : JackblackGame.value(up);
        return Optional.of(new Turn(List.copyOf(hand.cards), JackblackGame.total(hand.cards),
                JackblackGame.soft(hand.cards), dealerUp, game.canDouble(rules, hand),
                game.canSplit(rules, seat, hand)));
    }

    /** The dealer's button right now (flip, hit or stand) when {@code userId} is dealing, for demo bots. */
    @Transactional(readOnly = true)
    public Optional<String> dealerMove(UUID betId, UUID userId) {
        JackblackGame game = games.load(betId, JackblackGame.class);
        if (game == null || !JackblackGame.DEALER.equals(game.phase) || !game.dealerId().equals(userId)) {
            return Optional.empty();
        }
        return Optional.ofNullable(game.dealerMove());
    }

    /** Players in joining order. */
    List<UUID> players(UUID betId) {
        return games.players(betId);
    }

    /**
     * What {@code viewer} may see (domain rules, "Jackblack", "Who sees what"): no shoe and the dealer's hole card only
     * once it's turned over. Every seat's cards are public, as at a real table (owner decision, 2026-11-25: each round's
     * shoe is fresh and of a random size, so seeing them doesn't help counting), and so is whose turn it is
     * ({@code turnId}, with that hand marked current). Each round's shuffle
     * commitment is shown from the deal; its secret (deck count and seed) only once the game is over.
     */
    @Override
    public CardGameSettings settings() {
        JackblackRules d = JackblackRules.defaults();
        return new CardGameSettings(
                new CardGameSettings.Range(JackblackRules.MIN_DECISION_SEC, JackblackRules.MAX_DECISION_SEC),
                new CardGameSettings.Range(JackblackRules.MIN_PLAYERS, JackblackRules.MAX_PLAYERS), null,
                java.util.Map.of("doubling", d.doubling(), "splitting", d.splitting(), "blackjackPays", d.blackjackPays(),
                        "decisionSec", d.decisionSec(), "minPlayers", d.minPlayers(), "maxPlayers", d.maxPlayers()));
    }

    @Override
    public long worstCase(JsonNode rules, long wagerCents, int players) {
        return JackblackRules.parse(rules).worstCase(wagerCents, players);
    }

    @Override
    public CardGameSettings.Range players(JsonNode rules) {
        JackblackRules parsed = JackblackRules.parse(rules);
        return new CardGameSettings.Range(parsed.minPlayers(), parsed.maxPlayers());
    }

    @Override
    @Transactional(readOnly = true)
    public CardGameView.Jackblack view(UUID betId, UUID viewer) {
        JackblackGame game = games.load(betId, JackblackGame.class);
        if (game == null) return CardGameView.Jackblack.waiting(games.players(betId));
        JackblackRules rules = rules(betId);
        boolean pause = JackblackGame.RESULTS.equals(game.phase);
        boolean over = JackblackGame.DONE.equals(game.phase);
        // During the pause between rounds the finished round is the one shown (its results are in history).
        int round = pause ? game.round : Math.min(game.round + 1, game.rounds);
        String deadline = game.deadline > 0 && !over ? Instant.ofEpochMilli(game.deadline).toString() : null;
        UUID dealerId = null;
        List<String> dealer = null;
        Integer dealerTotal = null;
        UUID turnId = null;
        List<CardGameView.Jackblack.Seat> seats = null;
        CardGameMoves moves = null;
        if (!pause && !over) {
            dealerId = game.dealerId();
            dealer = game.revealed ? game.dealer : List.of(game.dealer.getFirst(), "??");
            if (game.revealed) dealerTotal = JackblackGame.total(game.dealer);
            JackblackGame.Seat acting = game.acting();
            if (acting != null) turnId = acting.userId;
            seats = new ArrayList<>();
            for (JackblackGame.Seat seat : game.seats) seats.add(seat(seat, acting, false));
            moves = moves(rules, game, viewer, acting, game.dealerMove());
        }
        List<CardGameView.Jackblack.Round> history = new ArrayList<>();
        for (JackblackGame.Round played : game.history) {
            List<CardGameView.Jackblack.Seat> playedSeats = new ArrayList<>();
            for (JackblackGame.Seat seat : played.seats) playedSeats.add(seat(seat, null, true));
            history.add(new CardGameView.Jackblack.Round(played.number, played.dealerId, played.dealer,
                    JackblackGame.total(played.dealer), played.dealerDelta, playedSeats));
        }
        return new CardGameView.Jackblack(MODE, game.phase, null, round, game.rounds, game.order, deadline, dealerId,
                dealer, dealerTotal, turnId, seats, moves, CardGameView.Shuffle.of(game.secrets, over), game.totals,
                history);
    }

    /**
     * The viewer's buttons: the dealer's one button on their turn; for a seat with a hand still to play, hit, stand,
     * double and split (allowed only on their turn, and double and split only where the rules and the hand allow them).
     * The seat's buttons show while it waits, so the ticket keeps its shape; null for anyone else.
     */
    private static CardGameMoves moves(JackblackRules rules, JackblackGame game, UUID viewer,
            JackblackGame.Seat acting, String dealerMove) {
        if (dealerMove != null && viewer.equals(game.dealerId())) {
            return CardGameMoves.of(true, List.of(new CardGameMoves.Option("deal", true, null, null, null, null,
                    dealerMove)));
        }
        if (!JackblackGame.PLAY.equals(game.phase)) return null;
        JackblackGame.Seat mine = game.seatOf(viewer);
        JackblackGame.Hand hand = mine == null ? null : JackblackGame.current(mine);
        if (hand == null) return null;
        boolean turn = mine == acting;
        return CardGameMoves.of(turn, List.of(
                CardGameMoves.Option.of("hit", turn),
                CardGameMoves.Option.of("stand", turn),
                CardGameMoves.Option.of("double", turn && game.canDouble(rules, hand)),
                CardGameMoves.Option.of("split", turn && game.canSplit(rules, mine, hand))));
    }

    /** A seat's hands; the acting seat's hand in play is marked current. A finished round's seat adds its result. */
    private static CardGameView.Jackblack.Seat seat(JackblackGame.Seat seat, JackblackGame.Seat acting,
            boolean finished) {
        JackblackGame.Hand current = seat == acting ? JackblackGame.current(seat) : null;
        List<CardGameView.Jackblack.Hand> hands = new ArrayList<>();
        for (JackblackGame.Hand hand : seat.hands) {
            boolean settled = hand.result != null;
            hands.add(new CardGameView.Jackblack.Hand(hand.cards, JackblackGame.total(hand.cards),
                    JackblackGame.soft(hand.cards), hand.stake, hand.doubled, hand.done, hand == current,
                    settled ? hand.result : null, settled ? hand.delta : null));
        }
        return new CardGameView.Jackblack.Seat(seat.userId, hands, finished ? seat.delta : null);
    }

    private JackblackRules rules(UUID betId) {
        return JackblackRules.fromConfig(games.config(betId));
    }
}
