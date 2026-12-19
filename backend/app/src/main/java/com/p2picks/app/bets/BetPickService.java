package com.p2picks.app.bets;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.common.PostgresText;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.settlement.PointsLimits;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BetPickService {
    static class Closed extends Refusal {
        Closed() {
            super(409, "bet_closed", "The pick window has closed. Refresh the bet before continuing.");
        }
    }

    static class InvalidChoice extends Refusal {
        InvalidChoice() {
            super(400, "invalid_choice", "That pick isn't one of the bet's choices.");
        }
    }

    static class DebtCapExceeded extends Refusal {
        DebtCapExceeded(PointsLimits.Source source) {
            super(409, "debt_cap_exceeded", "This pick would put you past " + source.noun() + ".");
        }
    }

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final PointsLimits limits;
    private final Outbox outbox;

    BetPickService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            PointsLimits limits, Outbox outbox) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.limits = limits;
        this.outbox = outbox;
    }

    // A null choice clears a pick; it never creates participation.
    @Transactional
    public WriteOutcome change(Jwt jwt, UUID betId, String choice, String key) {
        if (!IdempotencyGuard.validKey(key)) throw new IllegalArgumentException("Invalid idempotency key");
        if (choice != null && (!PostgresText.valid(choice) || PostgresText.trim(choice).isEmpty())) {
            throw new InvalidChoice();
        }
        UUID userId = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        String role = jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, userId);
        if (!"PLAYER".equals(role)) throw BetRefusals.forbidden();

        List<UUID> tableIds = jdbc.query("SELECT table_id FROM bets WHERE id = ?",
                (rs, row) -> rs.getObject("table_id", UUID.class), betId);
        if (tableIds.isEmpty()) throw BetRefusals.notFound();
        UUID tableId = tableIds.getFirst();
        List<UUID> tables = jdbc.query("SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE",
                (rs, row) -> rs.getObject("id", UUID.class), tableId);
        if (tables.isEmpty()) throw BetRefusals.notFound();
        List<Boolean> permissions = jdbc.query("""
                SELECT can_bet FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> rs.getBoolean("can_bet"), tableId, userId);
        if (permissions.isEmpty()) throw BetRefusals.notFound();
        if (!permissions.getFirst()) throw BetRefusals.forbidden();
        List<Bet> bets = jdbc.query("""
                SELECT status, wager_cents, is_4fun, mode FROM bets WHERE id = ? AND table_id = ? FOR UPDATE
                """, (rs, row) -> new Bet(rs.getString("status"), rs.getLong("wager_cents"),
                        rs.getBoolean("is_4fun"), rs.getString("mode")), betId, tableId);
        if (bets.isEmpty()) throw new IllegalStateException("Bet disappeared during pick");

        String operation = choice == null ? "bet.pick.clear.v1" : "bet.pick.put.v1";
        String request = choice == null ? betId.toString() : betId + "|" + choice;
        IdempotencyGuard.Claim claim = idempotency.claim(userId, key, operation, request);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        Bet bet = bets.getFirst();
        // The card games are played on their tickets (JackblackService, HoldemService), never picked.
        if (bet.mode().equals(JackblackService.MODE) || bet.mode().equals(HoldemService.MODE)) {
            throw new InvalidChoice();
        }
        if (!bet.status().equals("ACTIVE")) throw new Closed();
        requireOpen(betId, choice == null);
        // Past the deadline only a clear gets here: a leave in the exit window.
        boolean exiting = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT locks_at <= clock_timestamp() FROM bets WHERE id = ?", Boolean.class, betId));
        if (choice != null) {
            Boolean valid = jdbc.queryForObject("SELECT jsonb_exists(choices, ?) FROM bets WHERE id = ?",
                    Boolean.class, choice, betId);
            if (!Boolean.TRUE.equals(valid)) throw new InvalidChoice();
            limits.blocked(userId, tableId, betId, bet.wager(), bet.forFun()).ifPresent(source -> {
                throw new DebtCapExceeded(source);
            });
        }

        List<String> previous = jdbc.query("SELECT choice FROM picks WHERE bet_id = ? AND user_id = ?",
                (rs, row) -> rs.getString("choice"), betId, userId);
        int changed;
        if (choice == null) {
            changed = jdbc.update("DELETE FROM picks WHERE bet_id = ? AND user_id = ?", betId, userId);
            // Leaves in the exit window stay in the public count, with no count event, and show together at lock.
            if (exiting && changed != 0) {
                jdbc.update("UPDATE bet_participants SET left_in_exit = true WHERE bet_id = ? AND user_id = ?",
                        betId, userId);
            }
        } else {
            jdbc.update("""
                    INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)
                    ON CONFLICT (bet_id, user_id) DO NOTHING
                    """, betId, userId);
            changed = jdbc.update("""
                    INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, ?)
                    ON CONFLICT (bet_id, user_id) DO UPDATE SET choice = EXCLUDED.choice, picked_at = clock_timestamp()
                    WHERE picks.choice IS DISTINCT FROM EXCLUDED.choice
                    """, betId, userId, choice);
        }
        requireOpen(betId, choice == null);
        if (changed != 0) {
            jdbc.update("UPDATE bets SET version = version + 1 WHERE id = ?", betId);
            if (!exiting && ((previous.isEmpty() && choice != null) || (!previous.isEmpty() && choice == null))) {
                outbox.append(OutboxEvent.BET_PICK_COUNT_CHANGED, betId,
                        Map.of("tableId", tableId, "betId", betId));
            }
        }
        return WriteOutcome.DONE;
    }

    /** Picks go in before the deadline; leaving (a clear) also works through the exit window after it. */
    private void requireOpen(UUID betId, boolean leaving) {
        Boolean open = jdbc.queryForObject("SELECT locks_at + " + (leaving ? BetLockService.EXIT_INTERVAL
                : "interval '0 seconds'") + " > clock_timestamp() FROM bets WHERE id = ?", Boolean.class, betId);
        if (!Boolean.TRUE.equals(open)) throw new Closed();
    }

    private record Bet(String status, long wager, boolean forFun, String mode) {}
}
