package com.p2picks.app.bets;

import com.p2picks.app.common.Refusal;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proposals for the sports modes. Score modes: Spreads (the home team's spread) and Totals (over/under the combined
 * score). Player modes, players from the bet's game: Player Props (one player over/under a line) and King Of The Hill
 * (two players, each with their own stat and target: first to reach it, or Neither). Next Score (NFL and NBA):
 * which team scores next and how. The server builds the question and choices from the stored game and players, so
 * clients can't mislabel them. A bet can be proposed until its game is Final, canceled or postponed; picks lock at
 * the window's end or the game's start, whichever is first (domain rules, "Sports bet rules").
 */
@Service
public class SportsProposalService {
    static final Set<String> SCORE_MODES = Set.of("spreads", "totals");
    static final Set<String> PLAYER_MODES = Set.of("player_props", "king_of_the_hill");
    static final String NEXT_SCORE = "next_score";
    static final String KING = "king_of_the_hill";
    static final Set<String> MODES = Set.of("spreads", "totals", "player_props", "king_of_the_hill", NEXT_SCORE);

    /**
     * The feed data a mode is settled from: player stats for the player modes and Next Score (its scoring totals),
     * the scoreboard for the rest. A league whose plan lacks it doesn't offer the mode (the NFL on Free in its
     * off-season).
     */
    static FeedDataset settledFrom(String mode) {
        return PLAYER_MODES.contains(mode) || NEXT_SCORE.equals(mode) ? FeedDataset.STATS : FeedDataset.GAMES;
    }
    private static final String OPERATION = "bet.sports.propose.v1";
    /** Above every mode's largest line or target (999.5). */
    private static final BigDecimal MAX_LINE = new BigDecimal("1000");

    /**
     * A sports proposal. {@code line} is the total or spread (score modes) or the stat line (Player Props), and is null
     * otherwise. {@code targets} and {@code stats} are King Of The Hill's, one per player in {@code players} order
     * (they may differ), and empty otherwise; {@code stat} is Player Props'. {@code players} are for the player modes.
     */
    public record Proposal(String mode, String gameId, BigDecimal line, boolean includesOvertime, long wagerCents,
                           int durationSec, String stat, List<String> players,
                           List<BigDecimal> targets, List<String> stats) {
        public Proposal {
            if (!MODES.contains(mode)) throw new IllegalArgumentException("Unsupported sports mode");
            if (gameId == null || !gameId.matches("^(NBA|NFL)-[A-Za-z0-9_-]+$")) {
                throw new IllegalArgumentException("Invalid game");
            }
            players = players == null ? List.of() : List.copyOf(players);
            int wantedPlayers = switch (mode) {
                case "player_props" -> 1;
                case "king_of_the_hill" -> 2;
                default -> 0;
            };
            if (players.size() != wantedPlayers || players.stream().distinct().count() != players.size()) {
                throw new IllegalArgumentException("Wrong players for the mode");
            }
            // Player Props has one stat; King Of The Hill one per player (they may differ).
            if (stats == null) stats = List.of();
            if (stats.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("Invalid stat");
            stats = List.copyOf(stats);
            if (mode.equals("player_props") == (stat == null)) throw new IllegalArgumentException("Stat mismatch");
            if (mode.equals(KING) ? stats.size() != players.size() : !stats.isEmpty()) {
                throw new IllegalArgumentException("One stat per player");
            }
            boolean needsLine = !mode.equals(NEXT_SCORE) && !mode.equals(KING);
            if (needsLine != (line != null)) throw new IllegalArgumentException("Line mismatch");
            if (targets == null) targets = List.of();
            if (mode.equals(KING) == targets.isEmpty()) throw new IllegalArgumentException("Targets mismatch");
            if (mode.equals(KING) && targets.size() != players.size()) {
                throw new IllegalArgumentException("One target per player");
            }
            // Magnitude only (cheap at any size; arithmetic on 1e300000 takes seconds): every line and target is
            // under 1000. Ranges, steps and floors are the draft's (SportsDraftService), checked at create.
            if (line != null && line.abs().compareTo(MAX_LINE) > 0) throw new IllegalArgumentException("Line out of range");
            for (BigDecimal target : targets) {
                if (target == null || target.abs().compareTo(MAX_LINE) > 0) {
                    throw new IllegalArgumentException("Target out of range");
                }
            }
            if (line != null) line = plain(line);
            targets = targets.stream().map(Proposal::plain).toList();
        }

        /** Without trailing zeros, and never in exponent form (30, not 3E+1), as it's stored and shown. */
        private static BigDecimal plain(BigDecimal value) {
            BigDecimal stripped = value.stripTrailingZeros();
            return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
        }

        /** A score-mode proposal. */
        public Proposal(String mode, String gameId, BigDecimal line, boolean includesOvertime, long wagerCents,
                int durationSec) {
            this(mode, gameId, line, includesOvertime, wagerCents, durationSec, null, List.of(), List.of(),
                    List.of());
        }

        /** A Player Props or Next Score proposal. */
        public Proposal(String mode, String gameId, BigDecimal line, boolean includesOvertime, long wagerCents,
                int durationSec, String stat, List<String> players) {
            this(mode, gameId, line, includesOvertime, wagerCents, durationSec, stat, players, List.of(),
                    List.of());
        }
    }

    /** The proposal can't be made on this game as it stands: a player or line the rules don't allow. */
    static class InvalidTerms extends Refusal {
        InvalidTerms(String message) {
            super(409, "invalid_terms", message);
        }
    }

    private final BetProposalWriter writer;
    private final GameLookup games;
    private final SportsDraftService drafts;
    private final ObjectMapper json;

    SportsProposalService(BetProposalWriter writer, GameLookup games, SportsDraftService drafts, ObjectMapper json) {
        this.writer = writer;
        this.games = games;
        this.drafts = drafts;
        this.json = json;
    }

    @Transactional
    public BetProposalWriter.Result create(Jwt jwt, UUID tableId, Proposal proposal, String key) {
        ObjectNode fingerprint = json.createObjectNode();
        fingerprint.put("tableId", tableId.toString());
        fingerprint.put("mode", proposal.mode());
        fingerprint.put("gameId", proposal.gameId());
        fingerprint.put("line", proposal.line() == null ? null : proposal.line().toPlainString());
        fingerprint.put("includesOvertime", proposal.includesOvertime());
        fingerprint.put("wagerCents", proposal.wagerCents());
        fingerprint.put("durationSec", proposal.durationSec());
        fingerprint.put("stat", proposal.stat());
        fingerprint.set("players", json.valueToTree(proposal.players()));
        fingerprint.set("targets", json.valueToTree(proposal.targets().stream().map(BigDecimal::toPlainString).toList()));
        fingerprint.set("stats", json.valueToTree(proposal.stats()));
        // The league is the game id's prefix (NBA-…, NFL-…); hosts can turn a mode or a league off (Bet types).
        String league = proposal.gameId().substring(0, Math.max(0, proposal.gameId().indexOf('-')));
        return writer.create(jwt, tableId, key, OPERATION, write(fingerprint),
                BetProposalWriter.Gate.sports(proposal.mode(), league), () -> {
            GameLookup.Game game = games.find(proposal.gameId())
                    .orElseThrow(BetProposalWriter.ModeUnavailable::new);
            if (game.status() != GameStatus.SCHEDULED && game.status() != GameStatus.LIVE) {
                throw new BetProposalWriter.ModeUnavailable();
            }
            // A clock run out with the result settled (or, with Overtime counts off, regulation over) is a known
            // result before the feed says Final: no new bets (domain rules, "Live bets start after lock").
            GameLookup.Moment now = games.at(game.id(), java.time.Instant.now()).orElse(null);
            boolean regulationOnly = !proposal.mode().equals(NEXT_SCORE) && !proposal.includesOvertime();
            if (now != null && now.decided()) throw new BetProposalWriter.ResultSettled(false);
            if (now != null && regulationOnly && now.regulationOver()) throw new BetProposalWriter.ResultSettled(true);
            // The form's draft, checked again: the same code words the question and finds what's wrong.
            SportsDraftService.Draft draft = drafts.draft(new SportsDraftService.Terms(proposal.mode(), game.id(),
                    proposal.line(), proposal.includesOvertime(), proposal.stat(), proposal.players(),
                    proposal.targets(), proposal.stats()));
            if (!draft.problems().isEmpty()) throw new InvalidTerms(draft.problems().getFirst().message());
            Terms terms = new Terms(draft.question(), draft.choices());
            ObjectNode config = json.createObjectNode();
            if (proposal.line() != null) config.put("line", proposal.line());
            if (proposal.stat() != null) config.put("stat", proposal.stat());
            if (!proposal.players().isEmpty()) config.set("players", json.valueToTree(proposal.players()));
            if (!proposal.targets().isEmpty()) config.set("targets", json.valueToTree(proposal.targets()));
            if (!proposal.stats().isEmpty()) config.set("stats", json.valueToTree(proposal.stats()));
            // The suggested line from sportsbook lines when it was proposed, for the bet's details only.
            if (draft.projectedLine() != null) config.put("projectedLine", draft.projectedLine());
            boolean overtime = !proposal.mode().equals(NEXT_SCORE) && proposal.includesOvertime();
            return new BetProposalWriter.NewBet(proposal.mode(), game.id(), write(config), terms.question(),
                    write(json.valueToTree(terms.choices())), proposal.wagerCents(),
                    proposal.durationSec(), null, proposal.mode().equals(NEXT_SCORE) ? null : overtime,
                    game.startsAt());
        });
    }

    record Terms(String question, List<String> choices) {}

    /**
     * King Of The Hill's question and choices. The choices are the names and Neither; the numbers are in the question
     * only (owner decision, 2026-12-09). One stat and target for both reads "First to 30 points: A or B?"; one stat
     * with different targets puts each player's own target in the question ("A (30)"); different stats put each
     * player's target and stat there ("A (30 points)").
     */
    static Terms kingTerms(List<String> stats, List<String> names, List<Integer> targets) {
        List<String> choices = List.of(names.get(0), names.get(1), "Neither");
        if (!stats.get(0).equals(stats.get(1))) {
            String first = names.get(0) + " (" + targets.get(0) + " " + stats.get(0) + ")";
            String second = names.get(1) + " (" + targets.get(1) + " " + stats.get(1) + ")";
            return new Terms("First to their target: " + first + " or " + second + "?", choices);
        }
        String stat = stats.get(0);
        if (targets.get(0).equals(targets.get(1))) {
            return new Terms("First to " + targets.get(0) + " " + stat + ": " + names.get(0) + " or " + names.get(1)
                    + "?", choices);
        }
        String first = names.get(0) + " (" + targets.get(0) + ")";
        String second = names.get(1) + " (" + targets.get(1) + ")";
        return new Terms("First to their " + stat + " target: " + first + " or " + second + "?", choices);
    }

    /**
     * The question and choices for a score mode; the first choice is "over" or the home side. The line is in the
     * question only (owner decision, 2026-12-09): the choices are "Over" and "Under", or the two teams.
     */
    static Terms terms(String mode, BigDecimal line, String home, String away) {
        String value = line.stripTrailingZeros().toPlainString();
        return switch (mode) {
            case "totals" -> new Terms(away + " + " + home + " combined: over or under " + value + "?",
                    List.of("Over", "Under"));
            // A 0 spread is who wins outright (a tie pushes).
            case "spreads" -> new Terms(line.signum() == 0 ? "Who wins, " + home + " or " + away + "?"
                    : home + " " + signed(line) + ", who covers?", List.of(home, away));
            default -> throw new IllegalArgumentException("Unsupported sports mode");
        };
    }

    private static String signed(BigDecimal value) {
        String plain = value.stripTrailingZeros().toPlainString();
        return value.signum() > 0 ? "+" + plain : plain;
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize bet proposal", exception);
        }
    }
}
