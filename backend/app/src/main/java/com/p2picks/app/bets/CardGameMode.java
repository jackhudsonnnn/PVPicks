package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.WriteOutcome;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * One card game (Jackblack, Hold'em) as the shared routes, the worker and "Run it back" see it. Seats, storage, locks
 * and the payout are {@link CardGames}'; a mode supplies only its game.
 */
interface CardGameMode {
    String mode();

    /** The setup's ranges and starting rules. */
    CardGameSettings settings();

    /**
     * The most one player can lose with these proposal {@code rules} (missing ones take their defaults) at this
     * {@code wagerCents} with {@code players} in; {@link IllegalArgumentException} for rules the setup refuses.
     */
    long worstCase(JsonNode rules, long wagerCents, int players);

    /** The players range these proposal {@code rules} set (missing ones take their defaults). */
    CardGameSettings.Range players(JsonNode rules);

    WriteOutcome join(Jwt jwt, UUID betId, String key);

    WriteOutcome leave(Jwt jwt, UUID betId, String key);

    /** A player's move from its request body; {@link IllegalArgumentException} for a body that isn't one (400). */
    WriteOutcome play(Jwt jwt, UUID betId, JsonNode move, String key);

    /** What {@code viewer} may see of the game. */
    CardGameView view(UUID betId, UUID viewer);

    /** The same game again from a finished one's stored rules and stakes ("Run it back"). */
    BetProposalWriter.Result rerun(Jwt jwt, UUID tableId, JsonNode config, long wagerCents, int windowSec,
            boolean forFun, String key);

    boolean deal(UUID betId);

    boolean expire(UUID betId);
}
