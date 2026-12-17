package com.p2picks.app.tables;

import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.settlement.PointsLimits;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changing a table's points limits (domain rules, "Points limits"): the table's own and each member's, which hosts
 * set, and your own. Any of them can change at any time, but never to below what that person (for the table's limit,
 * anyone) is already down at the table counting open bets, so a change never cancels something already riding.
 *
 * <p>Each change locks the table row like every writer that adds risk does, so no pick, join or lock can slip in
 * against the old limit while the new one is checked.
 */
@Service
class TablePointsLimitService {
    /** The new limit is below what's already riding: the message names the lowest it can go. */
    static class TooLow extends Refusal {
        TooLow(String message) {
            super(409, "points_limit_too_low", message);
        }
    }

    private static final String NOT_FOUND = "Table or member not found.";

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final Outbox outbox;
    private final PointsLimits limits;

    TablePointsLimitService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            Outbox outbox, PointsLimits limits) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.limits = limits;
    }

    /** A host sets the limit for everyone at the table. */
    @Transactional
    public WriteOutcome setTable(Jwt jwt, UUID tableId, Integer limitCents, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        lockTable(tableId);
        requireHost(roles(tableId, List.of(actor)).get(actor), "Only the host can change the table's points limit.");
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "table.points_limit.table.v1",
                tableId + "|" + value(limitCents));
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (limitCents != null) {
            BigInteger most = limits.committedByMember(tableId).values().stream()
                    .max(BigInteger::compareTo).orElse(BigInteger.ZERO);
            if (most.compareTo(BigInteger.valueOf(limitCents)) > 0) {
                // Only the whole-point floor: the exact amount includes settle-ups private to each pair.
                throw new TooLow("Someone here has more riding than that counting open bets, so the table's limit "
                        + "can't go below " + floor(most) + ".");
            }
        }
        if (jdbc.update("""
                UPDATE tables SET points_limit_cents = ? WHERE id = ? AND points_limit_cents IS DISTINCT FROM ?
                """, limitCents, tableId, limitCents) != 0) {
            outbox.append(OutboxEvent.TABLE_SETTINGS_CHANGED, tableId, Map.of("tableId", tableId));
        }
        return WriteOutcome.DONE;
    }

    /** A host sets one member's limit: anyone at the table, hosts and themselves included. */
    @Transactional
    public WriteOutcome setMember(Jwt jwt, UUID tableId, UUID targetId, Integer limitCents, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        if (authentication.lockActivePair(jwt, targetId) == MutationAuthentication.PairStatus.TARGET_UNAVAILABLE) {
            throw Refusal.notFound(NOT_FOUND);
        }
        lockTable(tableId);
        Map<UUID, String> roles = roles(tableId, List.of(actor, targetId));
        requireHost(roles.get(actor), "Only the host can change a member's points limit.");
        if (!roles.containsKey(targetId)) throw Refusal.notFound(NOT_FOUND);
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "table.points_limit.member.v1",
                tableId + "|" + targetId + "|" + value(limitCents));
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (limitCents != null) {
            BigInteger down = limits.committed(targetId, tableId);
            if (down.compareTo(BigInteger.valueOf(limitCents)) > 0) {
                // Someone else's exact amount stays private (it includes their settle-ups with others): only
                // the whole-point floor.
                throw new TooLow(actor.equals(targetId)
                        ? "You're " + points(down) + " points down here counting open bets, so your limit can't go "
                                + "below " + floor(down) + "."
                        : username(targetId) + " has more riding than that here counting open bets, so their limit "
                                + "can't go below " + floor(down) + ".");
            }
        }
        if (jdbc.update("""
                UPDATE table_members SET host_points_limit_cents = ?
                WHERE table_id = ? AND user_id = ? AND host_points_limit_cents IS DISTINCT FROM ?
                """, limitCents, tableId, targetId, limitCents) != 0) {
            outbox.append(OutboxEvent.TABLE_MEMBER_POINTS_LIMIT_CHANGED, tableId,
                    Map.of("tableId", tableId, "userId", targetId, "own", false));
        }
        return WriteOutcome.DONE;
    }

    /** A member sets their own limit at the table. Only they see it. */
    @Transactional
    public WriteOutcome setOwn(Jwt jwt, UUID tableId, Integer limitCents, String key) {
        UUID actor = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        lockTable(tableId);
        if (!roles(tableId, List.of(actor)).containsKey(actor)) throw Refusal.notFound("Table not found.");
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "table.points_limit.own.v1",
                tableId + "|" + value(limitCents));
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (limitCents != null) {
            BigInteger down = limits.committed(actor, tableId);
            if (down.compareTo(BigInteger.valueOf(limitCents)) > 0) {
                throw new TooLow("You're " + points(down) + " points down here counting open bets, so your limit "
                        + "can't go below " + floor(down) + ".");
            }
        }
        if (jdbc.update("""
                UPDATE table_members SET own_points_limit_cents = ?
                WHERE table_id = ? AND user_id = ? AND own_points_limit_cents IS DISTINCT FROM ?
                """, limitCents, tableId, actor, limitCents) != 0) {
            outbox.append(OutboxEvent.TABLE_MEMBER_POINTS_LIMIT_CHANGED, tableId,
                    Map.of("tableId", tableId, "userId", actor, "own", true));
        }
        return WriteOutcome.DONE;
    }

    private void lockTable(UUID tableId) {
        if (jdbc.queryForList("SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE", UUID.class,
                tableId).isEmpty()) {
            throw Refusal.notFound(NOT_FOUND);
        }
    }

    /** Roles of those of {@code users} who are members, locking their rows. */
    private Map<UUID, String> roles(UUID tableId, List<UUID> users) {
        Map<UUID, String> roles = new java.util.HashMap<>();
        jdbc.query("""
                SELECT user_id, role FROM table_members WHERE table_id = ? AND user_id IN (?, ?)
                ORDER BY user_id FOR UPDATE
                """, rs -> {
                    roles.put(rs.getObject("user_id", UUID.class), rs.getString("role"));
                }, tableId, users.getFirst(), users.getLast());
        return roles;
    }

    private static void requireHost(String role, String message) {
        if (role == null) throw Refusal.notFound(NOT_FOUND);
        if (!role.equals("HOST")) throw Refusal.forbidden(message);
    }

    private String username(UUID userId) {
        return jdbc.queryForObject("SELECT username FROM users WHERE id = ?", String.class, userId);
    }

    private static String value(Integer cents) {
        return cents == null ? "none" : cents.toString();
    }

    /** "40.50" for 4050 cents. */
    private static String points(BigInteger cents) {
        return new BigDecimal(cents).movePointLeft(2).setScale(2).toPlainString();
    }

    /** The lowest whole-point limit that covers {@code cents}. */
    private static String floor(BigInteger cents) {
        BigInteger[] parts = cents.divideAndRemainder(BigInteger.valueOf(100));
        return parts[0].add(parts[1].signum() > 0 ? BigInteger.ONE : BigInteger.ZERO).toString();
    }
}
