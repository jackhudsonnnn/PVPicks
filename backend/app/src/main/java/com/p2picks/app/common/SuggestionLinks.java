package com.p2picks.app.common;

import java.util.UUID;

/**
 * The check a proposal makes on the suggested bet it was sent from (suggested bets, {@code POST /tables/{tableId}/bets}
 * with {@code suggestionId}): implemented by the suggestions feature, asked by the bets feature inside the proposal's
 * transaction, after its retry key is claimed as new, so a retried send still answers with its bet.
 */
public interface SuggestionLinks {
    /**
     * Refuses a suggestion that isn't this member's at this table, isn't for these terms (mode, game, the bet's stored
     * config and, for a sports bet, whether overtime counts), or was already sent. {@code gameId} and
     * {@code includesOvertime} are null for a card game; {@code configJson} is the config the bet will store.
     */
    void check(UUID suggestionId, UUID tableId, UUID userId, String mode, String gameId, String configJson,
            Boolean includesOvertime);
}
