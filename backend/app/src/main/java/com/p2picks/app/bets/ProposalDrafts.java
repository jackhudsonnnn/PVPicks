package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.BetTypes;
import com.p2picks.app.common.ProposeRules;
import com.p2picks.app.common.Refusal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The proposal rules other features may check terms against before anything is proposed (the bet box), so they never
 * keep copies: the shared wager and window limits, a U2Pick's question and options, a card game's settings, a sports
 * draft, and what a member may propose at a table. Each check answers with the same message the proposal itself would
 * refuse with.
 */
@Service
public class ProposalDrafts {
    /** The wager (cents) and pick window (seconds) limits every proposal shares, as {@code GET /modes} sends them. */
    public record Limits(long wagerMin, long wagerMax, long wagerDefault, int windowMin, int windowMax,
                         int windowDefault, List<Integer> windowChoices) {}

    public static final Limits LIMITS = new Limits(ProposalLimits.WAGER_MIN, ProposalLimits.WAGER_MAX,
            ProposalLimits.WAGER_DEFAULT, ProposalLimits.WINDOW_MIN, ProposalLimits.WINDOW_MAX,
            ProposalLimits.WINDOW_DEFAULT, ProposalLimits.WINDOW_CHOICES);

    /** A member's standing at a table: what they may propose there, from the table's betting settings. */
    public record Standing(ProposeRules.Settings settings, ProposeRules.Viewer viewer) {
        public Optional<String> proposeBlock() {
            return ProposeRules.proposeBlock(settings, viewer);
        }

        public Optional<String> modeBlock(String mode) {
            return ProposeRules.modeBlock(mode, settings, viewer);
        }

        public Optional<String> leagueBlock(String league) {
            return ProposeRules.leagueBlock(league, settings, viewer);
        }
    }

    private final SportsDraftService sports;
    private final JdbcTemplate jdbc;

    ProposalDrafts(SportsDraftService sports, JdbcTemplate jdbc) {
        this.sports = sports;
        this.jdbc = jdbc;
    }

    /** The member's standing at an open table, or empty when they aren't a member (or it's archived). */
    public Optional<Standing> standing(UUID tableId, UUID userId) {
        List<ProposeRules.Settings> tables = jdbc.query("""
                SELECT hosts_only_bets, u2pick_enabled, jackblack_enabled, holdem_enabled, sports_modes_off, leagues_off
                FROM tables WHERE id = ? AND archived_at IS NULL
                """, (rs, row) -> new ProposeRules.Settings(rs.getBoolean("hosts_only_bets"),
                        rs.getBoolean("u2pick_enabled"), rs.getBoolean("jackblack_enabled"),
                        rs.getBoolean("holdem_enabled"), List.of((String[]) rs.getArray("sports_modes_off").getArray()),
                        List.of((String[]) rs.getArray("leagues_off").getArray())), tableId);
        if (tables.isEmpty()) return Optional.empty();
        List<ProposeRules.Viewer> viewers = jdbc.query(
                "SELECT role, can_bet FROM table_members WHERE table_id = ? AND user_id = ?",
                (rs, row) -> new ProposeRules.Viewer(rs.getString("role").equals("HOST"), rs.getBoolean("can_bet")),
                tableId, userId);
        return viewers.isEmpty() ? Optional.empty() : Optional.of(new Standing(tables.getFirst(), viewers.getFirst()));
    }

    /**
     * The member's most recent wager with points at stake at this table (4fun bets are skipped, so 4fun is never a
     * silent default), or empty when they haven't proposed one there.
     */
    public Optional<Long> lastWager(UUID tableId, UUID userId) {
        return jdbc.query("""
                SELECT wager_cents FROM bets WHERE table_id = ? AND proposer_id = ? AND wager_cents > 0
                ORDER BY created_at DESC LIMIT 1
                """, (rs, row) -> rs.getLong("wager_cents"), tableId, userId).stream().findFirst();
    }

    /** Why a wager (cents) can't be proposed, if it can't. */
    public Optional<String> wagerProblem(long cents) {
        if (ProposalLimits.wagerAllowed(cents)) return Optional.empty();
        return Optional.of("Wagers go from " + points(ProposalLimits.WAGER_MIN) + " to "
                + points(ProposalLimits.WAGER_MAX) + " points, or 0 for 4fun.");
    }

    /** Why a pick window (seconds) can't be proposed, if it can't. */
    public Optional<String> windowProblem(int seconds) {
        if (ProposalLimits.windowAllowed(seconds)) return Optional.empty();
        return Optional.of("The window runs " + ProposalLimits.WINDOW_MIN + " seconds to "
                + ProposalLimits.WINDOW_MAX / 60 + " minutes.");
    }

    /** Why a U2Pick's question and options can't be proposed, if they can't (the form's own rules and messages). */
    public Optional<String> u2pickProblem(String question, List<String> choices) {
        Optional<String> problem = BetForms.U2PICK_QUESTION.problem(question == null ? "" : question.trim())
                .or(() -> BetForms.U2PICK_OPTIONS.problem(choices == null ? List.of()
                        : choices.stream().map(String::trim).toList()));
        if (problem.isPresent()) return problem;
        if (AbusiveLanguage.contains(question) || AbusiveLanguage.containsAny(choices)) {
            return Optional.of(AbusiveLanguage.MESSAGE);
        }
        return Optional.empty();
    }

    /** Why a card game's settings ({@code jackblack} or {@code holdem}) can't be proposed, if they can't. */
    public Optional<String> cardRulesProblem(String mode, JsonNode rules) {
        try {
            if (mode.equals(JackblackService.MODE)) JackblackRules.parse(rules);
            else if (mode.equals(HoldemService.MODE)) HoldemRules.parse(rules);
            else throw new IllegalArgumentException("Not a card game: " + mode);
            return Optional.empty();
        } catch (IllegalArgumentException bad) {
            return Optional.of(bad.getMessage().endsWith(".") ? bad.getMessage() : bad.getMessage() + ".");
        } catch (Refusal refusal) {
            return Optional.of(refusal.getMessage());
        }
    }

    /**
     * A card game's settings: {@code config} as a bet stores them (what its ticket reads) and {@code rules} as a
     * proposal sends them.
     */
    public record CardRules(java.util.Map<String, Object> config, Object rules) {}

    /**
     * A card game's settings ({@code jackblack} or {@code holdem}) from {@code last}, a stored config of a game this
     * table played, when it still makes valid rules; else the starting rules.
     */
    public CardRules cardRules(String mode, JsonNode last) {
        if (mode.equals(JackblackService.MODE)) {
            JackblackRules rules;
            try {
                rules = last == null ? JackblackRules.defaults() : JackblackRules.fromConfig(last);
            } catch (IllegalArgumentException | Refusal stale) {
                rules = JackblackRules.defaults();
            }
            return new CardRules(rules.toMap(), rules);
        }
        if (mode.equals(HoldemService.MODE)) {
            HoldemRules rules;
            try {
                rules = last == null ? HoldemRules.defaults() : HoldemRules.fromConfig(last);
            } catch (IllegalArgumentException | Refusal stale) {
                rules = HoldemRules.defaults();
            }
            return new CardRules(rules.toMap(), rules);
        }
        throw new IllegalArgumentException("Not a card game: " + mode);
    }

    /** A sports proposal's terms worked out as the propose form would see them (problems, suggested line, wording). */
    public SportsDraftService.Draft sports(SportsDraftService.Terms terms) {
        return sports.draft(terms);
    }

    /** Every sports mode's id. */
    public static java.util.Set<String> sportsModes() {
        return SportsProposalService.MODES;
    }

    /**
     * The leagues a mode is in now: a sports mode's are those whose games offer it (each league's data plan; none
     * means it can't be proposed), U2Pick is Custom and can be about either league's games, and the card games are
     * Card games.
     */
    public List<BetLeague> leagues(String mode) {
        if (BetTypes.U2PICK.equals(mode)) {
            return List.of(BetLeague.NBA, BetLeague.NFL, BetLeague.CUSTOM);
        }
        if (BetTypes.JACKBLACK.equals(mode) || BetTypes.HOLDEM.equals(mode)) {
            return List.of(BetLeague.CARD_GAMES);
        }
        return sports.leagues(mode).stream().map(BetLeague::valueOf).toList();
    }

    private static String points(long cents) {
        return String.format(java.util.Locale.ROOT, "%.2f", cents / 100.0);
    }
}
