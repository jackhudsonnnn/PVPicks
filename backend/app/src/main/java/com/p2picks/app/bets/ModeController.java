package com.p2picks.app.bets;

import com.p2picks.app.common.BetTypes;
import static com.p2picks.app.common.ApiErrors.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the proposal sheet offers, as data (the client never keeps its own copy of a rule): the shared wager and pick
 * window limits, which modes accept proposals now, each card game's setup ranges and starting rules, and what a
 * card game's settings put at risk ({@code quote}).
 */
@RestController
class ModeController {
    /** Every mode the product knows; the client describes them, the server says which accept proposals. */
    static final List<String> ALL = List.copyOf(BetTypes.MODES.keySet());

    record Limit(long min, long max, long start) {}
    record Windows(List<Integer> choices, int start) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    /** {@code leagues}: the leagues it's in ({@link ProposalDrafts#leagues}); a sports mode in none is unavailable. */
    record Mode(String id, String level, boolean available, CardGameSettings settings, List<BetLeague> leagues) {}

    /**
     * How much a player needs to know to play each mode, shown as a pill on the mode (owner decisions, 2026-12-22,
     * one by one). Every mode in {@link #ALL} has one.
     */
    static final Map<String, String> LEVELS = Map.of(
            "u2pick", "beginner", "totals", "beginner", "next_score", "beginner",
            "spreads", "medium", "player_props", "medium", "jackblack", "medium", "predict_drive", "medium",
            "king_of_the_hill", "advanced", "holdem", "advanced");
    record Modes(Limit wagerCents, Windows pickWindowSec, List<Mode> modes) {}
    record Quote(long fewestCents, long mostCents) {}

    private final CardGameModes cardGames;
    private final SportsDraftService drafts;
    private final ProposalDrafts proposals;

    ModeController(CardGameModes cardGames, SportsDraftService drafts, ProposalDrafts proposals) {
        this.cardGames = cardGames;
        this.drafts = drafts;
        this.proposals = proposals;
    }

    /**
     * A sports proposal's terms as far as they're filled in, worked out by the server: the question and choices, the
     * problems (each with its field), each number's range, step and suggested value, and the live stats the bet would
     * follow. The propose form renders it; the proposal is checked with the same code. A missing line or target is
     * filled with the suggested one.
     */
    @GetMapping("/modes/{mode}/draft")
    ResponseEntity<?> draft(@PathVariable String mode, @RequestParam(required = false) String gameId,
            @RequestParam(required = false) String line,
            @RequestParam(defaultValue = "true") boolean includesOvertime,
            @RequestParam(required = false) String stat,
            @RequestParam(required = false) List<String> players,
            @RequestParam(required = false) List<String> targets,
            @RequestParam(required = false) List<String> stats) {
        if (!SportsProposalService.MODES.contains(mode)) {
            return error(404, "not_found", "Only sports modes have a draft to work out.");
        }
        try {
            if (gameId != null && !gameId.matches("^(NBA|NFL)-[A-Za-z0-9_-]{1,80}$")) throw new IllegalArgumentException();
            if (orEmpty(players).size() > 2 || orEmpty(targets).size() > 2 || orEmpty(stats).size() > 2) {
                throw new IllegalArgumentException();
            }
            for (String text : concat(stat, orEmpty(players), orEmpty(stats))) {
                if (text.length() > 100) throw new IllegalArgumentException();
            }
            return ResponseEntity.ok().body(drafts.draft(new SportsDraftService.Terms(mode, gameId, number(line),
                    includesOvertime, stat, orEmpty(players),
                    orEmpty(targets).stream().map(ModeController::number).toList(), orEmpty(stats))));
        } catch (IllegalArgumentException invalid) {
            return error(400, "bad_request", "That bet setup can't be read. Refresh the page and try again.");
        }
    }

    /** A line or target: a plain number under 1000 (larger ones are never valid, and cost time to work with). */
    private static java.math.BigDecimal number(String text) {
        if (text == null) return null;
        if (text.length() > 12) throw new IllegalArgumentException();
        java.math.BigDecimal value = new java.math.BigDecimal(text);
        if (value.abs().compareTo(java.math.BigDecimal.valueOf(1000)) > 0) throw new IllegalArgumentException();
        return value;
    }

    private static <T> List<T> orEmpty(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static List<String> concat(String one, List<String> more, List<String> rest) {
        List<String> all = new java.util.ArrayList<>(more);
        all.addAll(rest);
        if (one != null) all.add(one);
        return all;
    }

    /**
     * The proposal limits and every mode, available or not. A sports mode lists the leagues whose data plan can settle
     * it (ADR 0005), and is unavailable when none can.
     */
    @GetMapping("/modes")
    ResponseEntity<Modes> list() {
        List<Mode> modes = ALL.stream().map(id -> {
            List<BetLeague> leagues = proposals.leagues(id);
            String level = LEVELS.get(id);
            if (cardGames.isCardGame(id)) return new Mode(id, level, true, cardGames.of(id).settings(), leagues);
            if (!SportsProposalService.MODES.contains(id)) return new Mode(id, level, id.equals("u2pick"), null, leagues);
            return new Mode(id, level, !leagues.isEmpty(), null, leagues);
        }).toList();
        return ResponseEntity.ok().body(new Modes(
                new Limit(ProposalLimits.WAGER_MIN, ProposalLimits.WAGER_MAX, ProposalLimits.WAGER_DEFAULT),
                new Windows(ProposalLimits.WINDOW_CHOICES, ProposalLimits.WINDOW_DEFAULT), modes));
    }

    /**
     * The most one player could lose in a card game with these settings: {@code wagerCents} (the ante or big blind,
     * 0 for 4fun), its rules as query parameters ({@code doubling=true&minPlayers=3}, missing ones at their defaults),
     * and {@code players} for a game already dealt. Without {@code players}, the fewest and most the rules allow.
     */
    @GetMapping("/modes/{mode}/quote")
    ResponseEntity<?> quote(@PathVariable String mode, @RequestParam MultiValueMap<String, String> parameters) {
        if (!cardGames.isCardGame(mode)) return error(404, "not_found", "Only card games have a worst case to work out.");
        try {
            ObjectNode rules = JsonNodeFactory.instance.objectNode();
            Long wager = null;
            Integer players = null;
            for (Map.Entry<String, List<String>> parameter : parameters.entrySet()) {
                if (parameter.getValue().size() != 1) throw new IllegalArgumentException("Send each setting once");
                String name = parameter.getKey();
                String value = parameter.getValue().getFirst();
                switch (name) {
                    case "wagerCents" -> wager = Long.parseLong(value);
                    case "players" -> players = Integer.parseInt(value);
                    default -> {
                        if (value.equals("true") || value.equals("false")) rules.put(name, Boolean.parseBoolean(value));
                        else if (value.matches("-?\\d{1,9}")) rules.put(name, Integer.parseInt(value));
                        else rules.put(name, value);
                    }
                }
            }
            if (wager == null || wager < 0 || wager > ProposalLimits.WAGER_MAX) {
                throw new RuleInput.BadSetting("The wager is 0 to " + ProposalLimits.WAGER_MAX / 100 + " points");
            }
            CardGameMode game = cardGames.of(mode);
            CardGameSettings.Range range = game.players(rules);
            if (players != null && (players < 1 || players > range.max())) {
                throw new RuleInput.BadSetting("Players are 1 to " + range.max());
            }
            long fewest = game.worstCase(rules, wager, players == null ? range.min() : players);
            long most = game.worstCase(rules, wager, players == null ? range.max() : players);
            return ResponseEntity.ok().body(new Quote(fewest, most));
        } catch (NumberFormatException notANumber) {
            return error(400, "invalid_settings", "The wager and player counts are whole numbers.");
        } catch (RuleInput.BadSetting setting) {
            return error(400, "invalid_settings", setting.getMessage() + ".");
        } catch (IllegalArgumentException invalid) {
            return error(400, "invalid_settings", "Those settings couldn't be read. Refresh the page and try again.");
        }
    }
}
