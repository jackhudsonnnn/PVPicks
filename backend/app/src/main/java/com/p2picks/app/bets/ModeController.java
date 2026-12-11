package com.p2picks.app.bets;

import static com.p2picks.app.common.ApiErrors.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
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
    static final List<String> ALL = List.of("u2pick", "spreads", "totals", "player_props",
            "king_of_the_hill", "next_score", "jackblack", "holdem");

    record Limit(long min, long max, long start) {}
    record Windows(List<Integer> choices, int start) {}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Mode(String id, boolean available, CardGameSettings settings) {}
    record Modes(Limit wagerCents, Windows pickWindowSec, List<Mode> modes) {}
    record Quote(long fewestCents, long mostCents) {}

    private final CardGameModes cardGames;

    ModeController(CardGameModes cardGames) {
        this.cardGames = cardGames;
    }

    /** The proposal limits and every mode, available or not. Later availability follows each league's data plan (ADR 0005). */
    @GetMapping("/modes")
    ResponseEntity<Modes> list() {
        List<Mode> modes = ALL.stream().map(id -> cardGames.isCardGame(id)
                ? new Mode(id, true, cardGames.of(id).settings())
                : new Mode(id, id.equals("u2pick") || SportsProposalService.MODES.contains(id), null)).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Modes(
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
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Quote(fewest, most));
        } catch (NumberFormatException notANumber) {
            return error(400, "invalid_settings", "The wager and player counts are whole numbers.");
        } catch (RuleInput.BadSetting setting) {
            return error(400, "invalid_settings", setting.getMessage() + ".");
        } catch (IllegalArgumentException invalid) {
            return error(400, "invalid_settings", "Those settings couldn't be read. Refresh the page and try again.");
        }
    }
}
