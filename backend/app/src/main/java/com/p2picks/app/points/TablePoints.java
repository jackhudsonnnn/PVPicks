package com.p2picks.app.points;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each member's points at a table (domain rules, "Starting points"): the table's starting points, plus the host's
 * top-ups and their results since their last standing, minus what they have in play. Results come from the ledger:
 * a member's unrecorded result is every ledger entry of theirs at the table minus the net of their standings, so a
 * standing never has to mark the ledger. A result in a standing is final ({@link #RESULT_FINAL}): the host can't
 * override it any more.
 *
 * <p>In play counts locked (Pending) picks and card games' worst case. For a new risk, Active bets count too: you
 * can't hold more than your points across everything still open. An Active pick bet counts its wager for everyone
 * in it (who's in is public), not by pick rows, so free points, and the refusals and deals that use them, never show
 * who cleared to No guess or left in the exit window (fairness audit, 2026-12-22). 4fun bets never count.
 *
 * <p>Every writer that adds risk locks the user and then the table row ({@code FOR UPDATE}) before it asks; top-ups,
 * standings and starting-points changes lock the same table row, so a check never runs against points that are
 * changing under it.
 */
@Component
public class TablePoints {
    /**
     * A member's points, in cents. {@code openCents} is what they hold in Active bets, which isn't in play yet (the
     * shown points leave it out: picks are hidden until lock) but does count against a new risk.
     */
    public record Points(long startCents, BigInteger topUpsCents, BigInteger resultsCents, BigInteger inPlayCents,
                         BigInteger openCents) {
        /** What everyone at the table sees for this member. */
        public BigInteger pointsCents() {
            return BigInteger.valueOf(startCents).add(topUpsCents).add(resultsCents).subtract(inPlayCents);
        }

        /** What they can still put at risk: their points less what they hold in Active bets. */
        public BigInteger freeCents() {
            return pointsCents().subtract(openCents);
        }

        /**
         * What a top-up would add now: what they're down since their last standing, less the top-ups they've had
         * since. Never what they have in play, so once their bets land they're at most at the start plus what they
         * win, unless the host later overrides a result the top-up covered (until the next Settle table).
         */
        public BigInteger topUpCents() {
            return topUpsCents.add(resultsCents).negate().max(BigInteger.ZERO);
        }
    }

    /** Why a new risk doesn't fit: what they have free and what it needs, in cents. */
    public record Shortfall(BigInteger freeCents, long neededCents) {
        /** "You have 3 points free here; this needs 5." */
        public String message() {
            return "You have " + Amounts.points(freeCents.max(BigInteger.ZERO)) + " free here; this needs "
                    + Amounts.points(BigInteger.valueOf(neededCents)) + ".";
        }
    }

    /**
     * Whether bet {@code b}'s result is final: a standing of one of its players was recorded after it resolved, so the
     * result is in the standings (domain rules, "Starting points"). Until then a host can still correct it.
     */
    public static final String RESULT_FINAL = """
            (b.closed_at IS NOT NULL AND EXISTS (
                SELECT 1 FROM standings fs JOIN bet_participants fp ON fp.bet_id = b.id AND fp.user_id = fs.user_id
                WHERE fs.table_id = b.table_id AND fs.created_at >= b.closed_at))
            """;

    private final JdbcTemplate jdbc;

    TablePoints(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A member's points at a current table, or empty when they aren't a member or the table was deleted. */
    public Optional<Points> of(UUID userId, UUID tableId) {
        return Optional.ofNullable(read(tableId, userId, null).get(userId));
    }

    /** Every current member's points at the table, by member. Empty for a deleted table. */
    public Map<UUID, Points> byMember(UUID tableId) {
        return read(tableId, null, null);
    }

    /**
     * Whether {@code userId} can hold {@code riskCents} on a bet at the table, or the shortfall when they can't.
     * {@code betId} is the bet being picked, joined, dealt or locked: whatever the player already holds on it is
     * replaced by {@code riskCents}, not added to it. Null for a bet that doesn't exist yet. 4fun bets always fit.
     * The caller holds the user's lock and the table's.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Shortfall> shortfall(UUID userId, UUID tableId, UUID betId, long riskCents, boolean forFun) {
        if (riskCents < 0) throw new IllegalArgumentException("Risk must be nonnegative");
        if (forFun) return Optional.empty();
        Points points = read(tableId, userId, betId).get(userId);
        if (points == null) throw new IllegalStateException("Points checked for a non-member");
        BigInteger free = points.freeCents();
        return free.compareTo(BigInteger.valueOf(riskCents)) >= 0
                ? Optional.empty() : Optional.of(new Shortfall(free, riskCents));
    }

    /**
     * The lowest starting points the table can take now, in cents: nobody's free points may go below zero, counting
     * their results and top-ups and what they hold (open bets by who's in, locked picks, card games). At least one
     * point.
     */
    public long lowestStartCents(UUID tableId) {
        BigInteger lowest = BigInteger.valueOf(100);
        for (Points points : byMember(tableId).values()) {
            // start + top-ups + results - in play - open >= 0
            BigInteger needed = points.inPlayCents().add(points.openCents())
                    .subtract(points.topUpsCents()).subtract(points.resultsCents());
            if (needed.compareTo(lowest) > 0) lowest = needed;
        }
        // Whole points only, rounded up.
        BigInteger[] parts = lowest.divideAndRemainder(BigInteger.valueOf(100));
        BigInteger whole = parts[1].signum() > 0 ? parts[0].add(BigInteger.ONE) : parts[0];
        return whole.multiply(BigInteger.valueOf(100)).longValueExact();
    }

    /** {@code onlyUser} null: every member. {@code exceptBet}: leave that bet's holdings out. */
    private Map<UUID, Points> read(UUID tableId, UUID onlyUser, UUID exceptBet) {
        Map<UUID, Points> points = new LinkedHashMap<>();
        jdbc.query("""
                SELECT m.user_id, t.starting_points_cents,
                    COALESCE((SELECT sum(u.amount_cents) FROM top_ups u
                              WHERE u.table_id = m.table_id AND u.user_id = m.user_id), 0)
                    - COALESCE((SELECT sum(s.top_ups_cents) FROM standings s
                                WHERE s.table_id = m.table_id AND s.user_id = m.user_id), 0) AS top_ups,
                    COALESCE((SELECT sum(e.delta_cents) FROM ledger_entries e
                              WHERE e.table_id = m.table_id AND e.user_id = m.user_id), 0)
                    - COALESCE((SELECT sum(s.net_cents) FROM standings s
                                WHERE s.table_id = m.table_id AND s.user_id = m.user_id), 0) AS results,
                    COALESCE((SELECT sum(b.wager_cents) FROM bets b JOIN picks p ON p.bet_id = b.id
                              WHERE b.table_id = m.table_id AND p.user_id = m.user_id AND b.status = 'PENDING'
                                AND NOT b.is_4fun AND b.id IS DISTINCT FROM ?::uuid), 0)
                    -- Card games (Jackblack, Hold'em): each player's worst case over the whole game (domain rules).
                    + COALESCE((SELECT sum(j.risk_cents) FROM bets b JOIN card_players j ON j.bet_id = b.id
                                WHERE b.table_id = m.table_id AND j.user_id = m.user_id AND b.status = 'PENDING'
                                  AND NOT b.is_4fun AND b.id IS DISTINCT FROM ?::uuid), 0) AS in_play,
                    -- Open pick bets count by who's in, which is public (No guess players and leaves in the exit
                    -- window included), never by pick rows: free points must not tell anyone who cleared.
                    COALESCE((SELECT sum(b.wager_cents) FROM bets b JOIN bet_participants p ON p.bet_id = b.id
                              WHERE b.table_id = m.table_id AND p.user_id = m.user_id AND b.status = 'ACTIVE'
                                AND NOT b.is_4fun AND b.id IS DISTINCT FROM ?::uuid
                                AND NOT EXISTS (SELECT 1 FROM card_players c
                                                WHERE c.bet_id = p.bet_id AND c.user_id = p.user_id)), 0)
                    + COALESCE((SELECT sum(j.risk_cents) FROM bets b JOIN card_players j ON j.bet_id = b.id
                                WHERE b.table_id = m.table_id AND j.user_id = m.user_id AND b.status = 'ACTIVE'
                                  AND NOT b.is_4fun AND b.id IS DISTINCT FROM ?::uuid), 0) AS open
                FROM table_members m JOIN tables t ON t.id = m.table_id AND t.archived_at IS NULL
                WHERE m.table_id = ? AND (?::uuid IS NULL OR m.user_id = ?::uuid)
                ORDER BY m.user_id
                """, rs -> {
                    points.put(rs.getObject("user_id", UUID.class), new Points(
                            rs.getLong("starting_points_cents"),
                            rs.getBigDecimal("top_ups").toBigIntegerExact(),
                            rs.getBigDecimal("results").toBigIntegerExact(),
                            rs.getBigDecimal("in_play").toBigIntegerExact(),
                            rs.getBigDecimal("open").toBigIntegerExact()));
                }, exceptBet, exceptBet, exceptBet, exceptBet, tableId, onlyUser, onlyUser);
        return points;
    }
}
