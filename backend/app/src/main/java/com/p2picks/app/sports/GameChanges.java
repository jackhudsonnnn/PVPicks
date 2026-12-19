package com.p2picks.app.sports;

import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Announces that one game's stored data changed (its snapshot, a player line or a play), inside the transaction that
 * changed it: {@link OutboxEvent#SPORTS_GAME_CHANGED}, ids only. After commit it resolves that game's Pending bets
 * and tells clients following it to refetch (docs/site/limits-and-events.md).
 */
@Component
class GameChanges {
    private final Outbox outbox;

    GameChanges(Outbox outbox) {
        this.outbox = outbox;
    }

    void announce(String gameId) {
        outbox.append(OutboxEvent.SPORTS_GAME_CHANGED, gameId, Map.of("gameId", gameId));
    }
}
