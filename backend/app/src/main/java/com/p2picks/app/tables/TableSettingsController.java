package com.p2picks.app.tables;

import com.p2picks.app.common.BetTypes;
import com.p2picks.app.common.JsonBodies;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableSettingsController {
    private final TableSettingsService settings;
    private final TableReadController tableReads;

    TableSettingsController(TableSettingsService settings, TableReadController tableReads) {
        this.settings = settings;
        this.tableReads = tableReads;
    }

    /** Who may propose a card game (Jackblack, Hold'em). */
    private static final java.util.Set<String> ACCESS = java.util.Set.of("hosts", "everyone", "off");

    /**
     * The settings to change; each one left out stays as it is. The Bet types lists (sports modes and leagues turned
     * off) are each replaced whole.
     */
    record SettingsBody(Boolean hostsOnlyBets, Boolean u2pickEnabled, Boolean pollsEnabled, String jackblackAccess,
            String holdemAccess, java.util.List<String> sportsModesOff, java.util.List<String> leaguesOff) {
        boolean empty() {
            return hostsOnlyBets == null && u2pickEnabled == null && pollsEnabled == null && jackblackAccess == null
                    && holdemAccess == null && sportsModesOff == null && leaguesOff == null;
        }
    }

    /** An access setting as given, or unreadable when it isn't one. */
    private static String access(String value) {
        if (value != null && !ACCESS.contains(value)) throw new JsonBodies.Unreadable();
        return value;
    }

    /** Distinct ids from {@code allowed}, in their canonical order; unreadable when they aren't. */
    private static java.util.List<String> list(java.util.List<String> values, java.util.Collection<String> allowed) {
        if (values == null) return null;
        java.util.Set<String> ids = new java.util.HashSet<>(values);
        if (values.size() > allowed.size() || ids.size() != values.size() || !allowed.containsAll(ids)) {
            throw new JsonBodies.Unreadable();
        }
        return BetTypes.ordered(ids, allowed);
    }

    @PatchMapping("/tables/{tableId}/settings")
    ResponseEntity<?> update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key, @RequestBody JsonNode input) {
        var body = JsonBodies.read(input, SettingsBody.class);
        if (body.empty()) throw new JsonBodies.Unreadable();
        var changes = new TableSettingsService.Changes(body.hostsOnlyBets(), body.u2pickEnabled(), body.pollsEnabled(),
                access(body.jackblackAccess()), access(body.holdemAccess()),
                list(body.sportsModesOff(), BetTypes.SPORTS_MODES.keySet()), list(body.leaguesOff(), BetTypes.LEAGUES));
        settings.update(jwt, tableId, changes, key);
        return tableReads.get(jwt, tableId);
    }
}
