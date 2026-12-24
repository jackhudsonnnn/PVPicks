package com.p2picks.app.points;

import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.security.MutationAuthentication;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The host's points tools (domain rules, "Starting points"): Settle table, Top up, the Settled tick on a standing and
 * changing the table's starting points. Each locks the caller, then the table row, as every writer of points does.
 */
@Service
public class PointsHostService {
    public record Settled(WriteOutcome outcome, UUID sessionId) {}

    public record TopUp(WriteOutcome outcome, long amountCents) {}

    static class SelfTopUp extends Refusal {
        SelfTopUp() {
            super(409, "top_up_self", "Hosts can't top themselves up. Settle the table to put everyone back at the start.");
        }
    }

    static class NothingToTopUp extends Refusal {
        NothingToTopUp() {
            super(409, "top_up_not_needed", "They aren't down here, so there's nothing to top up.");
        }
    }

    static class StartTooLow extends Refusal {
        StartTooLow(long lowestCents) {
            super(409, "starting_points_too_low", "Someone here has more riding than that, so the starting points "
                    + "can't go below " + (lowestCents / 100) + ".");
        }
    }

    static class NothingToSettle extends Refusal {
        NothingToSettle() {
            super(409, "settle_nothing_to_record", Standings.NOTHING_TO_SETTLE);
        }
    }

    private static final String NOT_FOUND = "Table or member not found.";

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final Outbox outbox;
    private final ChatMessageWriter chatMessages;
    private final TablePoints points;
    private final Standings standings;

    PointsHostService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            Outbox outbox, ChatMessageWriter chatMessages, TablePoints points, Standings standings) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.chatMessages = chatMessages;
        this.points = points;
        this.standings = standings;
    }

    /**
     * Settle table: every member's standing is recorded at once, posted to chat as one card, and everyone is back at
     * the starting points (less what they still have in play). Allowed any time there's something to record (points
     * moved, or someone left or was removed, since the last one); pending bets keep running.
     */
    @Transactional
    public Settled settleTable(Jwt jwt, UUID tableId, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        lockTable(tableId);
        requireHost(role(tableId, actor), "Only the host can settle the table.");
        String operation = "table.settle.v2";
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, operation, tableId.toString(),
                IdempotencyGuard.SuccessStatus.CREATED);
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            return new Settled(WriteOutcome.REPLAYED, idempotency.responseReference(actor, key, operation));
        }
        if (!standings.anythingToSettle(tableId)) throw new NothingToSettle();
        UUID sessionId = standings.recordSession(tableId, actor, Standings.Reason.SETTLE);
        chatMessages.settlementCard(tableId, sessionId);
        outbox.append(OutboxEvent.TABLE_POINTS_CHANGED, tableId, Map.of("tableId", tableId));
        idempotency.saveResponseReference(actor, key, operation, sessionId);
        return new Settled(WriteOutcome.DONE, sessionId);
    }

    /**
     * Top up: a member who is down gets back what they've lost since their last standing, posted in chat. What they
     * have in play doesn't count, so once their bets land they're at most at the start plus what they win (unless the
     * host later overrides a result the top-up covered, until the next Settle table). Never the host
     * themselves, who would then be the one player who can't run out; their way back is Settle table, which puts
     * everyone back at once (fairness audit, 2026-12-22).
     */
    @Transactional
    public TopUp topUp(Jwt jwt, UUID tableId, UUID targetId, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        if (actor.equals(targetId)) {
            authentication.lockActive(jwt);
            lockTable(tableId);
            requireHost(role(tableId, actor), "Only the host can top up a member.");
            throw new SelfTopUp();
        }
        if (authentication.lockActivePair(jwt, targetId) == MutationAuthentication.PairStatus.TARGET_UNAVAILABLE) {
            throw Refusal.notFound(NOT_FOUND);
        }
        lockTable(tableId);
        requireHost(role(tableId, actor), "Only the host can top up a member.");
        if (role(tableId, targetId) == null) throw Refusal.notFound(NOT_FOUND);
        String operation = "table.top_up.v1";
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, operation, tableId + "|" + targetId);
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            Long amount = jdbc.query("""
                    SELECT amount_cents FROM top_ups WHERE id = ?
                    """, (rs, row) -> rs.getLong("amount_cents"),
                    idempotency.responseReference(actor, key, operation)).stream().findFirst().orElse(0L);
            return new TopUp(WriteOutcome.REPLAYED, amount);
        }
        TablePoints.Points current = points.of(targetId, tableId).orElseThrow(() -> Refusal.notFound(NOT_FOUND));
        BigInteger missing = current.topUpCents();
        if (missing.signum() <= 0) throw new NothingToTopUp();
        UUID topUpId = UUID.randomUUID();
        long amount = missing.longValueExact();
        jdbc.update("""
                INSERT INTO top_ups (id, table_id, user_id, host_id, amount_cents) VALUES (?, ?, ?, ?, ?)
                """, topUpId, tableId, targetId, actor, amount);
        chatMessages.attributedSystem(tableId,
                "A member was topped up by " + Amounts.points(amount), "top_up", targetId);
        outbox.append(OutboxEvent.TABLE_POINTS_CHANGED, tableId, Map.of("tableId", tableId));
        idempotency.saveResponseReference(actor, key, operation, topUpId);
        return new TopUp(WriteOutcome.DONE, amount);
    }

    /**
     * The Settled tick on a standing: the record, kept by the host it was recorded with (its hub), of who has squared
     * up with them. Only that host ticks it, while they're at the table, hosting or not; a later host can't mark
     * someone square with an earlier one (fairness audit, 2026-12-22). Not on a host's own standing, which is against
     * nobody.
     */
    @Transactional
    public WriteOutcome setSettled(Jwt jwt, UUID standingId, boolean settled, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        List<UUID[]> found = jdbc.query("""
                SELECT s.table_id, s.user_id, s.host_id FROM standings s
                JOIN tables t ON t.id = s.table_id AND t.archived_at IS NULL
                WHERE s.id = ? AND s.user_id <> s.host_id
                """, (rs, row) -> new UUID[] {rs.getObject("table_id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getObject("host_id", UUID.class)}, standingId);
        if (found.isEmpty()) throw Refusal.notFound("Standing not found.");
        UUID tableId = found.getFirst()[0];
        UUID member = found.getFirst()[1];
        UUID hub = found.getFirst()[2];
        lockTable(tableId);
        if (role(tableId, actor) == null || !(actor.equals(hub) || actor.equals(member))) {
            throw Refusal.notFound("Standing not found.");
        }
        if (!actor.equals(hub)) throw Refusal.forbidden("Only the host this standing is with can mark it as settled.");
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "table.standing.settled.v1",
                standingId + "|" + settled);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        int changed = settled
                ? jdbc.update("""
                        UPDATE standings SET settled_at = clock_timestamp(), settled_by = ?
                        WHERE id = ? AND settled_at IS NULL
                        """, actor, standingId)
                : jdbc.update("""
                        UPDATE standings SET settled_at = NULL, settled_by = NULL
                        WHERE id = ? AND settled_at IS NOT NULL
                        """, standingId);
        if (changed != 0) {
            outbox.append(OutboxEvent.TABLE_STANDING_SETTLED, tableId,
                    Map.of("tableId", tableId, "userId", member, "hostId", hub));
        }
        return WriteOutcome.DONE;
    }

    /**
     * The host changes the starting points: everyone's points move by the same amount at once. Never below what
     * anyone already has riding (the refusal names the lowest it can go, in whole points).
     */
    @Transactional
    public WriteOutcome setStartingPoints(Jwt jwt, UUID tableId, int startCents, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        lockTable(tableId);
        requireHost(role(tableId, actor), "Only the host can change the starting points.");
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "table.starting_points.v1",
                tableId + "|" + startCents);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        long lowest = points.lowestStartCents(tableId);
        if (startCents < lowest) throw new StartTooLow(lowest);
        if (jdbc.update("""
                UPDATE tables SET starting_points_cents = ? WHERE id = ? AND starting_points_cents <> ?
                """, startCents, tableId, startCents) != 0) {
            outbox.append(OutboxEvent.TABLE_POINTS_CHANGED, tableId, Map.of("tableId", tableId));
        }
        return WriteOutcome.DONE;
    }

    private void lockTable(UUID tableId) {
        if (jdbc.queryForList("SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE", UUID.class,
                tableId).isEmpty()) {
            throw Refusal.notFound(NOT_FOUND);
        }
    }

    private String role(UUID tableId, UUID userId) {
        return jdbc.query("SELECT role FROM table_members WHERE table_id = ? AND user_id = ?",
                (rs, row) -> rs.getString("role"), tableId, userId).stream().findFirst().orElse(null);
    }

    private static void requireHost(String role, String message) {
        if (role == null) throw Refusal.notFound(NOT_FOUND);
        if (!role.equals("HOST")) throw Refusal.forbidden(message);
    }
}
