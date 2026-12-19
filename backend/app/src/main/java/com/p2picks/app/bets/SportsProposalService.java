package com.p2picks.app.bets;

import com.p2picks.app.common.Refusal;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.util.ArrayList;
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
    private static final String OPERATION = "bet.sports.propose.v1";
    private static final BigDecimal HALF = new BigDecimal("0.5");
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
            if (mode.equals(KING)) {
                if (targets.size() != players.size()) throw new IllegalArgumentException("One target per player");
                List<BigDecimal> whole = new ArrayList<>();
                for (BigDecimal target : targets) {
                    // Magnitude first, as for lines below. Targets are whole numbers, so they never push.
                    if (target == null || target.abs().compareTo(MAX_LINE) > 0 || target.signum() <= 0
                            || target.stripTrailingZeros().scale() > 0 || target.compareTo(new BigDecimal("999")) > 0) {
                        throw new IllegalArgumentException("Target must be a whole number");
                    }
                    whole.add(BigDecimal.valueOf(target.intValueExact()));
                }
                targets = List.copyOf(whole);
            }
            if (line != null) {
                // First, a magnitude check (cheap at any size): every mode's line is under 1000, and the arithmetic
                // below costs time that grows with a number's exponent (1e300000 takes seconds).
                if (line.abs().compareTo(MAX_LINE) > 0) throw new IllegalArgumentException("Line out of range");
                // Lines end in .5, so they never push (owner decision, 2026-11-22).
                if (line.remainder(BigDecimal.ONE).abs().compareTo(HALF) != 0) {
                    throw new IllegalArgumentException("Line must end in .5");
                }
                if (mode.equals("totals") && (line.signum() <= 0 || line.compareTo(new BigDecimal("999.5")) > 0)) {
                    throw new IllegalArgumentException("Total line out of range");
                }
                if (mode.equals("spreads") && line.abs().compareTo(new BigDecimal("99.5")) > 0) {
                    throw new IllegalArgumentException("Spread out of range");
                }
                if (mode.equals("player_props") && (line.signum() <= 0 || line.compareTo(new BigDecimal("999.5")) > 0)) {
                    throw new IllegalArgumentException("Prop line out of range");
                }
                line = line.stripTrailingZeros();
            }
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
            super(409, "invalid_terms", message + ".");
        }
    }

    private final BetProposalWriter writer;
    private final GameLookup games;
    private final PlayerStatsLookup players;
    private final ObjectMapper json;

    SportsProposalService(BetProposalWriter writer, GameLookup games, PlayerStatsLookup players, ObjectMapper json) {
        this.writer = writer;
        this.games = games;
        this.players = players;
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
            Terms terms = terms(proposal, game);
            ObjectNode config = json.createObjectNode();
            if (proposal.line() != null) config.put("line", proposal.line());
            if (proposal.stat() != null) config.put("stat", proposal.stat());
            if (!proposal.players().isEmpty()) config.set("players", json.valueToTree(proposal.players()));
            if (!proposal.targets().isEmpty()) config.set("targets", json.valueToTree(proposal.targets()));
            if (!proposal.stats().isEmpty()) config.set("stats", json.valueToTree(proposal.stats()));
            boolean overtime = !proposal.mode().equals(NEXT_SCORE) && proposal.includesOvertime();
            return new BetProposalWriter.NewBet(proposal.mode(), game.id(), write(config), terms.question(),
                    write(json.valueToTree(terms.choices())), proposal.wagerCents(),
                    proposal.durationSec(), null, proposal.mode().equals(NEXT_SCORE) ? null : overtime,
                    game.startsAt());
        });
    }

    record Terms(String question, List<String> choices) {}

    private Terms terms(Proposal proposal, GameLookup.Game game) {
        String home = game.home().abbreviation();
        String away = game.away().abbreviation();
        if (proposal.mode().equals("totals") && BigDecimal.valueOf(
                SportsOutcome.combinedScore(game, proposal.includesOvertime())).compareTo(proposal.line()) >= 0) {
            // Like Player Props: a line the score already passed would make Over a sure thing (domain rules).
            throw new InvalidTerms("The line must be above the current combined score");
        }
        if (SCORE_MODES.contains(proposal.mode())) return terms(proposal.mode(), proposal.line(), home, away);
        if (proposal.mode().equals(NEXT_SCORE)) {
            // Away team first (owner decision, 2026-11-21). NFL: safeties and other 2-point plays don't count; NBA:
            // free throws don't.
            String what = game.league() == League.NFL ? "next touchdown or field goal?" : "next basket?";
            return new Terms(away + " @ " + home + ": " + what, NextScoreOutcome.choices(game.league(), away, home));
        }
        List<String> statKeys = proposal.stats().isEmpty() ? List.of(proposal.stat()) : proposal.stats();
        for (String key : statKeys) {
            if (!PlayerStatsLookup.isStat(game.league(), key)) throw new InvalidTerms("Unknown stat");
        }
        List<PlayerStatsLookup.GamePlayer> picked = new ArrayList<>();
        for (String id : proposal.players()) {
            picked.add(players.player(game.id(), id).orElseThrow(() -> new InvalidTerms("Player isn't in this game")));
        }
        List<String> labels = statKeys.stream()
                .map(key -> PlayerStatsLookup.label(game.league(), key).toLowerCase(java.util.Locale.ROOT)).toList();
        String stat = labels.getFirst();
        List<String> names = names(picked);
        return switch (proposal.mode()) {
            case "player_props" -> {
                PlayerStatsLookup.GamePlayer player = picked.getFirst();
                // The line must start above the player's current number (domain rules, "Wash triggers").
                if (BigDecimal.valueOf(player.stat(proposal.stat())).compareTo(proposal.line()) >= 0) {
                    throw new InvalidTerms("The line must be above the player's current number");
                }
                String line = proposal.line().toPlainString();
                yield new Terms(names.getFirst() + " " + stat + ": over or under " + line + "?",
                        List.of("Over", "Under"));
            }
            case "king_of_the_hill" -> {
                List<Integer> targets = proposal.targets().stream().map(BigDecimal::intValueExact).toList();
                for (int i = 0; i < picked.size(); i++) {
                    // Each target starts above its own player's number in their stat (domain rules, "Wash triggers").
                    if (picked.get(i).stat(statKeys.get(i)) >= targets.get(i)) {
                        throw new InvalidTerms("Each target must be above that player's current number");
                    }
                }
                yield kingTerms(labels, names, targets);
            }
            default -> throw new IllegalStateException("Not a player mode");
        };
    }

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

    /** Display names as choices; two players with the same name are told apart by team. */
    private static List<String> names(List<PlayerStatsLookup.GamePlayer> players) {
        List<String> names = players.stream().map(PlayerStatsLookup.GamePlayer::name).toList();
        if (names.size() == 2 && names.get(0).equalsIgnoreCase(names.get(1))) {
            return players.stream().map(player -> player.name() + " (" + player.team() + ")").toList();
        }
        return names;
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
            case "spreads" -> new Terms(home + " " + signed(line) + ", who covers?", List.of(home, away));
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
