package com.p2picks.app.bets;

import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BetLockService {
    public enum Outcome { LOCKED, NOT_DUE, ALREADY_LOCKED, NOT_FOUND }

    static class ParticipantsChanged extends RuntimeException {
        ParticipantsChanged() {
            super("Pick participants changed while acquiring locks; retry the transaction");
        }
    }

    private final ObjectProvider<BetLiveStats> liveStats;
    private final JdbcTemplate jdbc;
    private final Outbox outbox;
    private final BetResolutionWriter writer;
    private final ObjectProvider<LockWashRule> modeRules;
    private final ObjectProvider<com.p2picks.app.common.SuggestionRewards> suggestions;

    BetLockService(JdbcTemplate jdbc, Outbox outbox, BetResolutionWriter writer,
            ObjectProvider<LockWashRule> modeRules, ObjectProvider<BetLiveStats> liveStats,
            ObjectProvider<com.p2picks.app.common.SuggestionRewards> suggestions) {
        this.suggestions = suggestions;
        this.liveStats = liveStats;
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.writer = writer;
        this.modeRules = modeRules;
    }

    /**
     * The exit window (owner decision, 2026-12-19): when a pick bet's window closes ({@code locks_at}), picks stay
     * hidden and nobody can join or change sides, but for this long anyone in can still leave. Then the bet locks and
     * picks show. It gives everyone a last look at who's in before their points are committed. Card games lock on
     * their own clock.
     */
    static final int EXIT_SECONDS = 10;
    /** {@link #EXIT_SECONDS} as SQL. */
    static final String EXIT_INTERVAL = "interval '" + EXIT_SECONDS + " seconds'";

    /** General lock washes, for every mode. */
    static final String NOBODY_PICKED = "Nobody picked";
    static final String ONE_OPTION = "Everyone picked the same option";

    @Transactional
    public Outcome lock(UUID betId) {
        return lockInternal(betId, false);
    }

    /** Locks before the deadline and the exit window, for a host override or a wash on a bet still open. */
    @Transactional
    public Outcome lockNow(UUID betId) {
        return lockInternal(betId, true);
    }

    private Outcome lockInternal(UUID betId, boolean early) {
        List<UUID> tableIds = jdbc.query("SELECT table_id FROM bets WHERE id = ?",
                (rs, row) -> rs.getObject("table_id", UUID.class), betId);
        if (tableIds.isEmpty()) return Outcome.NOT_FOUND;
        UUID tableId = tableIds.getFirst();
        List<UUID> initialPickers = jdbc.query("SELECT user_id FROM picks WHERE bet_id = ?",
                (rs, row) -> rs.getObject("user_id", UUID.class), betId);
        if (!initialPickers.isEmpty()) {
            String ids = "{" + String.join(",", initialPickers.stream().map(UUID::toString).toList()) + "}";
            List<UUID> locked = jdbc.query("""
                    SELECT id FROM users WHERE id = ANY (?::uuid[]) ORDER BY id FOR UPDATE
                    """, (rs, row) -> rs.getObject("id", UUID.class), ids);
            if (locked.size() != initialPickers.size()) throw new IllegalStateException("Pick user missing");
        }
        if (jdbc.queryForList("SELECT id FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE", UUID.class,
                tableId).isEmpty()) {
            throw new IllegalStateException("Bet table is missing or archived");
        }
        List<Bet> bets = jdbc.query("""
                SELECT status, mode, locks_at + %s <= clock_timestamp() AS due, wager_cents, is_4fun
                FROM bets WHERE id = ? AND table_id = ? FOR UPDATE
                """.formatted(EXIT_INTERVAL), (rs, row) -> new Bet(rs.getString("status"), rs.getString("mode"), rs.getBoolean("due"),
                        rs.getLong("wager_cents"), rs.getBoolean("is_4fun")), betId, tableId);
        if (bets.isEmpty()) throw new IllegalStateException("Bet disappeared during locking");
        Bet bet = bets.getFirst();
        if (!bet.status().equals("ACTIVE")) return Outcome.ALREADY_LOCKED;
        if (!bet.due() && !early) return Outcome.NOT_DUE;

        List<Picker> pickers = jdbc.query("""
                SELECT p.user_id, u.status, u.role, m.can_bet
                FROM picks p JOIN users u ON u.id = p.user_id
                LEFT JOIN table_members m ON m.table_id = ? AND m.user_id = p.user_id
                WHERE p.bet_id = ?
                """, (rs, row) -> new Picker(rs.getObject("user_id", UUID.class),
                        rs.getString("status"), rs.getString("role"),
                        rs.getObject("can_bet", Boolean.class)),
                tableId, betId);
        Set<UUID> lockedUsers = new HashSet<>(initialPickers);
        if (pickers.stream().anyMatch(picker -> !lockedUsers.contains(picker.id()))) {
            throw new ParticipantsChanged();
        }
        for (Picker picker : pickers) {
            boolean eligible = picker.status().equals("ACTIVE") && picker.role().equals("PLAYER")
                    && Boolean.TRUE.equals(picker.canBet());
            // No free-points check here: every pick was checked when it went in, so a check now could only drop picks
            // because of something else (a host's Settle table putting someone back at the start, another bet's
            // result). Fairness audit, 2026-12-12.
            if (!eligible && jdbc.update("DELETE FROM picks WHERE bet_id = ? AND user_id = ?", betId, picker.id()) != 1) {
                throw new IllegalStateException("Locked pick disappeared");
            }
        }
        // No guess only exists while a bet is open: whoever has no pick at lock (they cleared it, or it was dropped
        // above) is out of the bet, its counts and their tickets (owner decision, 2026-11-24).
        jdbc.update("""
                DELETE FROM bet_participants bp WHERE bp.bet_id = ?
                  AND NOT EXISTS (SELECT 1 FROM picks p WHERE p.bet_id = bp.bet_id AND p.user_id = bp.user_id)
                """, betId);
        if (jdbc.update("""
                UPDATE bets SET status = 'PENDING', locked_at = clock_timestamp(), version = version + 1
                WHERE id = ? AND status = 'ACTIVE'
                """, betId) != 1) {
            throw new IllegalStateException("Locked bet changed");
        }
        outbox.append(OutboxEvent.BET_LOCKED, betId, Map.of("tableId", tableId, "betId", betId));
        // The numbers a sports bet follows, as they were when picks locked (ticket Details, "Live stats").
        liveStats.ifAvailable(stats -> stats.capture(betId, "locked"));
        // How much of the table joined a bet sent from For you teaches the table's suggestions.
        suggestions.ifAvailable(rewards -> rewards.locked(betId));
        // A bet nobody can win or lose washes right away rather than waiting on a result (domain rules, "Wash
        // triggers"): no picks, or every pick on one option. Then any mode-specific lock rule.
        String wash = generalLockWash(betId);
        if (wash == null) {
            wash = modeRules.orderedStream().map(modeRule -> modeRule.washAtLock(betId, bet.mode()))
                    .flatMap(java.util.Optional::stream).findFirst().orElse(null);
        }
        if (wash != null) {
            writer.apply(new BetResolutionWriter.LockedBet(betId, tableId, bet.wager(), bet.forFun(), List.of(),
                    List.of()), null, wash, null, false);
        }
        return Outcome.LOCKED;
    }

    private String generalLockWash(UUID betId) {
        List<String> choices = jdbc.queryForList("SELECT DISTINCT choice FROM picks WHERE bet_id = ?", String.class,
                betId);
        if (choices.isEmpty()) return NOBODY_PICKED;
        return choices.size() == 1 ? ONE_OPTION : null;
    }

    private record Bet(String status, String mode, boolean due, long wager, boolean forFun) {}

    private record Picker(UUID id, String status, String role, Boolean canBet) {}
}
