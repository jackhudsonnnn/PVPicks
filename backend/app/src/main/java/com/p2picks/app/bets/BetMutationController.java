package com.p2picks.app.bets;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.WriteOutcome;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bet writes: propose (every mode), pick, call a U2Pick's result and a host's override. Bodies are read strictly
 * ({@link JsonBodies}); the rules' refusals are {@link com.p2picks.app.common.Refusal}s answered by the shared handler,
 * and an expired session is the security module's 401.
 */
@RestController
class BetMutationController {
    static final String NOT_FOUND = "Bet or table not found.";

    record U2PickBody(@JsonProperty(required = true) String modeId, @JsonProperty(required = true) ObjectNode config,
            @JsonProperty(required = true) String question, @JsonProperty(required = true) List<String> choices,
            @JsonProperty(required = true) long wagerCents, @JsonProperty(required = true) int durationSec,
            @JsonProperty(required = true) boolean forFun, String settledBy) {}

    /** The client may echo a resent bet's question and choices; the server builds its own from the game. */
    record SportsBody(@JsonProperty(required = true) String modeId, @JsonProperty(required = true) String gameId,
            @JsonProperty(required = true) SportsConfig config, Boolean includesOvertime,
            @JsonProperty(required = true) long wagerCents, @JsonProperty(required = true) int durationSec,
            @JsonProperty(required = true) boolean forFun, String question, List<String> choices) {}

    record SportsConfig(BigDecimal line, String stat, List<String> stats, List<String> players,
            List<BigDecimal> targets) {}

    /** Jackblack or Hold'em: the wager is the ante or big blind; the duration is the join window. */
    record CardGameBody(@JsonProperty(required = true) String modeId, @JsonProperty(required = true) JsonNode rules,
            @JsonProperty(required = true) long wagerCents, @JsonProperty(required = true) int durationSec,
            @JsonProperty(required = true) boolean forFun) {}

    record PickBody(@JsonProperty(required = true) String choice) {}

    /** A winning choice, or null to wash. */
    /** winningChoice is required but may be JSON null (a JsonNode field holds it as NullNode): the U2Pick washes. */
    record ResultBody(@JsonProperty(required = true) JsonNode winningChoice) {
        String choice() {
            if (winningChoice.isNull()) return null;
            if (!winningChoice.isTextual()) throw new IllegalArgumentException("winningChoice");
            return winningChoice.textValue();
        }
    }

    private final U2PickProposalService proposals;
    private final SportsProposalService sportsProposals;
    private final BetPickService picks;
    private final U2PickResolutionService resolutions;
    private final HostOverrideService overrides;
    private final BetReadController reads;
    private final JackblackService jackblack;
    private final HoldemService holdem;

    BetMutationController(U2PickProposalService proposals, SportsProposalService sportsProposals,
            BetPickService picks, U2PickResolutionService resolutions, HostOverrideService overrides,
            BetReadController reads, JackblackService jackblack, HoldemService holdem) {
        this.proposals = proposals;
        this.sportsProposals = sportsProposals;
        this.picks = picks;
        this.resolutions = resolutions;
        this.overrides = overrides;
        this.reads = reads;
        this.jackblack = jackblack;
        this.holdem = holdem;
    }

    @PostMapping("/tables/{tableId}/bets")
    ResponseEntity<?> propose(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        String mode = input.path("modeId").asText("");
        if (SportsProposalService.MODES.contains(mode)) return proposeSports(jwt, tableId, key, input);
        if (mode.equals(JackblackService.MODE)) {
            return proposeCardGame(jwt, input, "ante", JackblackRules::parse,
                    (rules, ante, window, forFun) -> jackblack.propose(jwt, tableId, rules, ante, window, forFun, key));
        }
        if (mode.equals(HoldemService.MODE)) {
            return proposeCardGame(jwt, input, "big blind", HoldemRules::parse,
                    (rules, blind, window, forFun) -> holdem.propose(jwt, tableId, rules, blind, window, forFun, key));
        }
        U2PickProposalService.Proposal proposal;
        try {
            proposal = u2pick(JsonBodies.read(input, U2PickBody.class));
        } catch (IllegalArgumentException exception) {
            return ApiErrors.unreadable();
        }
        if (AbusiveLanguage.contains(proposal.definition().question())
                || AbusiveLanguage.containsAny(proposal.definition().choices())) {
            return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        }
        return created(jwt, () -> proposals.create(jwt, tableId, proposal, key));
    }

    private ResponseEntity<?> proposeSports(Jwt jwt, UUID tableId, String key, JsonNode input) {
        SportsProposalService.Proposal proposal;
        try {
            SportsBody body = JsonBodies.read(input, SportsBody.class);
            SportsConfig config = body.config();
            proposal = new SportsProposalService.Proposal(body.modeId(), body.gameId(), config.line(),
                    body.includesOvertime() == null || body.includesOvertime(), body.wagerCents(), body.durationSec(),
                    body.forFun(), config.stat(), orEmpty(config.players()), orEmpty(config.targets()),
                    orEmpty(config.stats()));
        } catch (IllegalArgumentException exception) {
            return ApiErrors.unreadable();
        }
        return created(jwt, () -> sportsProposals.create(jwt, tableId, proposal, key));
    }

    /** One card game's proposal: parsed terms in, the new bet out. */
    @FunctionalInterface
    private interface CardProposer<R> {
        BetProposalWriter.Result propose(R rules, long wagerCents, int windowSec, boolean forFun);
    }

    /**
     * A card game (Jackblack, Hold'em). The wager is 0.10–10.00, or 0 for a 4fun game; the join window is 30 s to
     * 10 min (domain rules, "Jackblack" and "Hold'em"). {@code wagerName} labels the 400.
     */
    private <R> ResponseEntity<?> proposeCardGame(Jwt jwt, JsonNode input, String wagerName,
            Function<JsonNode, R> parseRules, CardProposer<R> proposer) {
        CardGameBody body;
        try {
            body = JsonBodies.read(input, CardGameBody.class);
        } catch (IllegalArgumentException exception) {
            return ApiErrors.unreadable();
        }
        R rules;
        try {
            long wager = body.wagerCents();
            if (body.forFun() ? wager != 0 : !ProposalLimits.wagerAllowed(wager)) {
                throw new RuleInput.BadSetting("The " + wagerName + " is 0.10 to 10.00 points, or 0 for a 4fun game");
            }
            if (!ProposalLimits.windowAllowed(body.durationSec())) {
                throw new RuleInput.BadSetting("The join window is 30 seconds to 10 minutes");
            }
            rules = parseRules.apply(body.rules());
        } catch (RuleInput.BadSetting setting) {
            return error(400, "invalid_settings", setting.getMessage() + ".");
        } catch (IllegalArgumentException unreadable) {
            return ApiErrors.unreadable();
        }
        return created(jwt, () -> proposer.propose(rules, body.wagerCents(), body.durationSec(), body.forFun()));
    }

    /** 201 with the new bet (or the replayed one), else the outcome's error. */
    private ResponseEntity<?> created(Jwt jwt, Supplier<BetProposalWriter.Result> create) {
        BetProposalWriter.Result result;
        try {
            result = create.get();
        } catch (IllegalArgumentException exception) {
            return ApiErrors.unreadable();
        }
        if (!result.outcome().succeeded()) return result.outcome().error(NOT_FOUND);
        ResponseEntity<?> bet = reads.get(jwt, result.betId());
        return bet.getStatusCode().is2xxSuccessful()
                ? ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(bet.getBody())
                : bet;
    }

    @PutMapping("/bets/{betId}/pick")
    ResponseEntity<?> putPick(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        String choice;
        try {
            choice = JsonBodies.read(input, PickBody.class).choice();
        } catch (IllegalArgumentException exception) {
            return ApiErrors.unreadable();
        }
        return picks.change(jwt, betId, choice, key).noContent(NOT_FOUND);
    }

    @DeleteMapping("/bets/{betId}/pick")
    ResponseEntity<?> clearPick(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) byte[] body) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (body != null && body.length != 0) return error(400, "bad_request", "This operation does not accept a body.");
        return picks.change(jwt, betId, null, key).noContent(NOT_FOUND);
    }

    @PostMapping("/bets/{betId}/settle")
    ResponseEntity<?> resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        String choice;
        try {
            choice = JsonBodies.read(input, ResultBody.class).choice();
        } catch (IllegalArgumentException exception) {
            return ApiErrors.unreadable();
        }
        return resolutions.resolve(jwt, betId, choice, key).noContent(NOT_FOUND);
    }

    /** A host washes a sports bet or sets its result, until the table's points are settled. */
    @PostMapping("/bets/{betId}/override")
    ResponseEntity<?> override(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        String choice;
        try {
            choice = JsonBodies.read(input, ResultBody.class).choice();
        } catch (IllegalArgumentException exception) {
            return ApiErrors.unreadable();
        }
        return overrides.override(jwt, betId, choice, key).noContent(NOT_FOUND);
    }

    private static U2PickProposalService.Proposal u2pick(U2PickBody body) {
        if (!body.modeId().equals("u2pick")) throw new IllegalArgumentException("modeId");
        U2PickSettler.Rule settler = body.settledBy() == null ? null : switch (body.settledBy()) {
            case "anyone" -> U2PickSettler.Rule.ANYONE;
            case "non_participants" -> U2PickSettler.Rule.NON_PARTICIPANTS;
            case "hosts" -> U2PickSettler.Rule.HOSTS;
            case "me" -> U2PickSettler.Rule.ME;
            default -> throw new IllegalArgumentException("Invalid settler");
        };
        return new U2PickProposalService.Proposal(new U2PickDefinition(body.question(), body.choices()),
                body.config(), body.wagerCents(), body.durationSec(), body.forFun(), settler);
    }

    private static <T> List<T> orEmpty(List<T> values) {
        return values == null ? List.of() : values;
    }
}
