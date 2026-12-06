package com.p2picks.app.tables;

import static com.p2picks.app.common.ApiErrors.error;
import static com.p2picks.app.common.ApiErrors.unauthorized;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.security.MutationAuthentication;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableSettingsController {
    private final TableSettingsService settings;
    private final TableReadController tableReads;

    TableSettingsController(TableSettingsService settings, TableReadController tableReads) {
        this.settings = settings;
        this.tableReads = tableReads;
    }

    private static final java.util.List<String> SETTINGS = java.util.List.of("hostsOnlyBets", "u2pickEnabled",
            "pollsEnabled", "jackblackAccess", "holdemAccess", "sportsModesOff", "leaguesOff");
    /** The Bet types lists: the sports modes and leagues turned off, each replaced whole. */
    private static final java.util.Map<String, java.util.Collection<String>> LIST_SETTINGS = java.util.Map.of(
            "sportsModesOff", BetTypes.SPORTS_MODES.keySet(), "leaguesOff", BetTypes.LEAGUES);
    /** Who may propose a card game (Jackblack, Hold'em). */
    private static final java.util.Set<String> ACCESS = java.util.Set.of("hosts", "everyone", "off");
    private static final java.util.Set<String> ACCESS_SETTINGS = java.util.Set.of("jackblackAccess", "holdemAccess");

    private static Boolean flag(JsonNode input, String name) {
        return input.has(name) ? input.get(name).booleanValue() : null;
    }

    /** A list of distinct ids from {@code allowed}, in their canonical order; null when it isn't one. */
    private static java.util.List<String> list(JsonNode node, java.util.Collection<String> allowed) {
        if (!node.isArray() || node.size() > allowed.size()) return null;
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (JsonNode id : node) {
            if (!id.isTextual() || !allowed.contains(id.textValue()) || !ids.add(id.textValue())) return null;
        }
        return BetTypes.ordered(ids, allowed);
    }

    @PatchMapping("/tables/{tableId}/settings")
    ResponseEntity<?> update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return error(400, "bad_request", "A valid Idempotency-Key is required.");
        if (!input.isObject() || input.isEmpty()
                || input.size() != SETTINGS.stream().filter(input::has).count()
                || SETTINGS.stream().anyMatch(name -> !ACCESS_SETTINGS.contains(name)
                        && !LIST_SETTINGS.containsKey(name) && input.has(name) && !input.get(name).isBoolean())
                || LIST_SETTINGS.entrySet().stream().anyMatch(list -> input.has(list.getKey())
                        && list(input.get(list.getKey()), list.getValue()) == null)
                || ACCESS_SETTINGS.stream().anyMatch(name -> input.has(name)
                        && !ACCESS.contains(input.get(name).asText("")))) {
            return error(400, "bad_request", "Invalid table settings.");
        }
        var changes = new TableSettingsService.Changes(flag(input, "hostsOnlyBets"), flag(input, "u2pickEnabled"),
                flag(input, "pollsEnabled"),
                input.has("jackblackAccess") ? input.get("jackblackAccess").textValue() : null,
                input.has("holdemAccess") ? input.get("holdemAccess").textValue() : null,
                input.has("sportsModesOff") ? list(input.get("sportsModesOff"), BetTypes.SPORTS_MODES.keySet()) : null,
                input.has("leaguesOff") ? list(input.get("leaguesOff"), BetTypes.LEAGUES) : null);
        try {
            return switch (settings.update(jwt, tableId, changes, key)) {
                case UPDATED, REPLAYED -> tableReads.get(jwt, tableId);
                case CONFLICT -> error(409, "conflict", "Idempotency key was used for a different request.");
                case UNAUTHORIZED -> unauthorized();
                case FORBIDDEN -> error(403, "forbidden", "Only a host can change table settings.");
                case NOT_FOUND -> error(404, "not_found", "Table not found.");
            };
        } catch (MutationAuthentication.ExpiredSession exception) {
            return unauthorized();
        }
    }
}
