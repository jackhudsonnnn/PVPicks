package com.p2picks.app.settlement;

import com.p2picks.shared.kernel.Money;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Points limits, one table at a time (domain rules, "Points limits"). Each member has up to three: the table's own
 * limit, the one a host set for them and their own. The lowest one applies, measured against what they're down at
 * that table counting everything still riding on it: unsettled results, picks and card games (open or in play) and
 * open settle-ups from the table, sent ones still counting until they're final. 4fun bets are exempt.
 *
 * <p>Every writer that adds risk locks the user and then the table row ({@code FOR UPDATE}) before it asks; every
 * limit change locks the same table row first, so a check never runs against a limit that's being lowered.
 */
@Component
public class PointsLimits {
    /** Which of a member's three limits applies. Ties go to the broadest: the table's, then the host's, then yours. */
    public enum Source {
        TABLE("table", "this table's points limit"),
        HOST("host", "the points limit the host set for you here"),
        OWN("own", "your points limit here");

        private final String value;
        private final String noun;

        Source(String value, String noun) {
            this.value = value;
            this.noun = noun;
        }

        public String value() {
            return value;
        }

        /** "this table's points limit", for the middle of a sentence. */
        public String noun() {
            return noun;
        }

        /** "This table's points limit", to start a sentence. */
        public String sentenceNoun() {
            return Character.toUpperCase(noun.charAt(0)) + noun.substring(1);
        }
    }

    /** A member's three limits (null: none), with the one that applies. */
    public record Limits(Integer tableCents, Integer hostCents, Integer ownCents) {
        public Integer effectiveCents() {
            Source source = source();
            return source == null ? null : switch (source) {
                case TABLE -> tableCents;
                case HOST -> hostCents;
                case OWN -> ownCents;
            };
        }

        public Source source() {
            Source best = null;
            Integer lowest = null;
            Integer[] values = {tableCents, hostCents, ownCents};
            for (int i = 0; i < values.length; i++) {
                if (values[i] != null && (lowest == null || values[i] < lowest)) {
                    lowest = values[i];
                    best = Source.values()[i];
                }
            }
            return best;
        }
    }

    private final JdbcTemplate jdbc;

    public PointsLimits(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A member's limits at a table, or empty when they aren't a member or the table was deleted. */
    public Optional<Limits> limits(UUID userId, UUID tableId) {
        return jdbc.query("""
                SELECT t.points_limit_cents, m.host_points_limit_cents, m.own_points_limit_cents
                FROM table_members m JOIN tables t ON t.id = m.table_id AND t.archived_at IS NULL
                WHERE m.table_id = ? AND m.user_id = ?
                """, (rs, row) -> new Limits(rs.getObject("points_limit_cents", Integer.class),
                        rs.getObject("host_points_limit_cents", Integer.class),
                        rs.getObject("own_points_limit_cents", Integer.class)), tableId, userId).stream().findFirst();
    }

    /**
     * Which limit stops {@code userId} holding {@code riskCents} on a bet at the table, or empty when it fits (or the
     * bet is 4fun). {@code betId} is the bet being picked, joined, dealt or locked: whatever the player already holds
     * on it is replaced by {@code riskCents}, not added to it. Null for a bet that doesn't exist yet. The caller holds
     * the user's lock and the table's.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Source> blocked(UUID userId, UUID tableId, UUID betId, long riskCents, boolean forFun) {
        if (riskCents < 0) throw new IllegalArgumentException("Risk must be nonnegative");
        if (forFun) return Optional.empty();
        Limits limits = limits(userId, tableId)
                .orElseThrow(() -> new IllegalStateException("Points limit checked for a non-member"));
        Integer effective = limits.effectiveCents();
        if (effective == null) return Optional.empty();
        BigInteger held = committed(tableId, userId, betId).getOrDefault(userId, BigInteger.ZERO);
        return held.add(BigInteger.valueOf(riskCents)).compareTo(BigInteger.valueOf(effective)) <= 0
                ? Optional.empty() : Optional.of(limits.source());
    }

    /** What {@code userId} is down at the table, counting everything still riding on it. */
    public BigInteger committed(UUID userId, UUID tableId) {
        return committed(tableId, userId, null).getOrDefault(userId, BigInteger.ZERO);
    }

    /** What every member is down at the table, counting everything still riding on it, by member. */
    public Map<UUID, BigInteger> committedByMember(UUID tableId) {
        return committed(tableId, null, null);
    }

    /** {@code onlyUser} null: every member. {@code exceptBet}: leave that bet's holdings out. */
    private Map<UUID, BigInteger> committed(UUID tableId, UUID onlyUser, UUID exceptBet) {
        Map<UUID, DebtCalculator.TableBalance> balances = new LinkedHashMap<>();
        jdbc.query("""
                SELECT m.user_id,
                    COALESCE((
                        SELECT SUM(e.delta_cents)
                        FROM ledger_entries e JOIN bets b ON b.id = e.bet_id
                        WHERE e.user_id = m.user_id AND e.table_id = m.table_id
                          AND b.status = 'SETTLED' AND b.points_settled_at IS NULL AND NOT b.is_4fun
                    ), 0)::numeric AS results,
                    COALESCE((
                        SELECT SUM(b.wager_cents)
                        FROM bets b JOIN picks p ON p.bet_id = b.id AND p.user_id = m.user_id
                        WHERE b.table_id = m.table_id AND b.status IN ('ACTIVE', 'PENDING') AND NOT b.is_4fun
                          AND b.id IS DISTINCT FROM ?::uuid
                    ), 0)::numeric
                    -- Card games (Jackblack, Hold'em): each player's worst case over the whole game (domain rules).
                    + COALESCE((
                        SELECT SUM(j.risk_cents)
                        FROM bets b JOIN card_players j ON j.bet_id = b.id AND j.user_id = m.user_id
                        WHERE b.table_id = m.table_id AND b.status IN ('ACTIVE', 'PENDING') AND NOT b.is_4fun
                          AND b.id IS DISTINCT FROM ?::uuid
                    ), 0)::numeric AS pending
                FROM table_members m
                WHERE m.table_id = ? AND (?::uuid IS NULL OR m.user_id = ?::uuid)
                """, rs -> {
                    UUID user = rs.getObject("user_id", UUID.class);
                    balances.put(user, new DebtCalculator.TableBalance(tableId,
                            rs.getBigDecimal("results").toBigIntegerExact(),
                            rs.getBigDecimal("pending").toBigIntegerExact()));
                }, exceptBet, exceptBet, tableId, onlyUser, onlyUser);
        Map<UUID, List<DebtCalculator.OpenReceipt>> receipts = new HashMap<>();
        // Open, or settled by a send the receiver can still reject: a claimed settle frees no room until it's final
        // (domain rules, "Settle-ups"). Each receipt has two sides; a member sees it from theirs.
        jdbc.query("""
                SELECT side.user_id, l.id, side.other_id, side.amount
                FROM settlement_lines l
                CROSS JOIN LATERAL (VALUES (l.payer_id, l.payee_id, -l.amount_cents),
                                           (l.payee_id, l.payer_id, l.amount_cents)) AS side(user_id, other_id, amount)
                WHERE l.table_id = ? AND (?::uuid IS NULL OR side.user_id = ?::uuid)
                  AND (l.status = 'unpaid' OR EXISTS (
                      SELECT 1 FROM settles s WHERE s.id = l.settle_id AND s.kind = 'sent'
                        AND s.rejected_at IS NULL AND s.accepted_at IS NULL AND s.reject_by > clock_timestamp()))
                """, rs -> {
                    receipts.computeIfAbsent(rs.getObject("user_id", UUID.class), ignored -> new ArrayList<>())
                            .add(new DebtCalculator.OpenReceipt(rs.getObject("id", UUID.class),
                                    rs.getObject("other_id", UUID.class), new Money(rs.getLong("amount"))));
                }, tableId, onlyUser, onlyUser);
        Map<UUID, BigInteger> committed = new LinkedHashMap<>();
        balances.forEach((user, balance) -> committed.put(user,
                DebtCalculator.calculateExact(user, List.of(balance), receipts.getOrDefault(user, List.of()))));
        return committed;
    }
}
