package com.p2picks.app.points;

import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Bets still open (Active or Pending) at a table: deleting a table waits for all of them; leaving or being removed
 * waits only for the member's own (domain rules, "Starting points"), so other people's bets never hold anyone.
 */
@Component
public class OpenBets {
    private final JdbcTemplate jdbc;

    OpenBets(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Any bet at the table is Active or Pending. */
    public boolean atTable(UUID tableId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM bets WHERE table_id = ? AND status IN ('ACTIVE', 'PENDING'))
                """, Boolean.class, tableId), "Open bet check returned no result");
    }

    /** The member proposed, picked in or joined a bet at the table that's still Active or Pending. */
    public boolean ofMember(UUID tableId, UUID userId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM bets b
                    WHERE b.table_id = ? AND b.status IN ('ACTIVE', 'PENDING')
                      AND (b.proposer_id = ?
                           OR EXISTS (SELECT 1 FROM bet_participants p WHERE p.bet_id = b.id AND p.user_id = ?)
                           OR EXISTS (SELECT 1 FROM picks p WHERE p.bet_id = b.id AND p.user_id = ?)
                           OR EXISTS (SELECT 1 FROM card_players j WHERE j.bet_id = b.id AND j.user_id = ?)))
                """, Boolean.class, tableId, userId, userId, userId, userId), "Open bet check returned no result");
    }
}
