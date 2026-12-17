package com.p2picks.app.bets;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The card games by mode id, and which one a bet is. */
@Component
class CardGameModes {
    private final Map<String, CardGameMode> modes;
    private final JdbcTemplate jdbc;

    CardGameModes(List<CardGameMode> modes, JdbcTemplate jdbc) {
        this.modes = modes.stream().collect(Collectors.toUnmodifiableMap(CardGameMode::mode, Function.identity()));
        this.jdbc = jdbc;
    }

    boolean isCardGame(String mode) {
        return modes.containsKey(mode);
    }

    CardGameMode of(String mode) {
        CardGameMode game = modes.get(mode);
        if (game == null) throw new IllegalArgumentException("Not a card game: " + mode);
        return game;
    }

    /**
     * The bet's card game, when {@code userId} may see the bet: a member of its live table, or with {@code archived}
     * a former member of its archived one. Empty alike for a missing bet, someone else's, or one that isn't a card
     * game, so nobody outside the table learns which a bet id is before anything else is checked.
     */
    Optional<CardGameMode> ofBet(UUID betId, UUID userId, boolean archived) {
        return jdbc.queryForList("""
                SELECT b.mode FROM bets b JOIN tables t ON t.id = b.table_id
                WHERE b.id = ? AND (
                    (t.archived_at IS NULL AND EXISTS (SELECT 1 FROM table_members m
                        WHERE m.table_id = t.id AND m.user_id = ?))
                    OR (? AND t.archived_at IS NOT NULL AND EXISTS (SELECT 1 FROM table_archive_members m
                        WHERE m.table_id = t.id AND m.user_id = ?)))
                """, String.class, betId, userId, archived, userId).stream()
                .map(modes::get).filter(java.util.Objects::nonNull).findFirst();
    }
}
