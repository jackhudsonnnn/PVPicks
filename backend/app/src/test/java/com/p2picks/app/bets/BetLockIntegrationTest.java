package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.p2picks.app.IntegrationTestSupport;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class BetLockIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private BetLockService betLocks;

    @Test
    void picksThatCantProduceAWinnerOrLoserWashAtLock() {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'lockwashhost', 1, 'PLAYER', 'ACTIVE'), (?, 'lockwashuser', 1, 'PLAYER', 'ACTIVE')
                """, host, player);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Washes', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        UUID nobody = insertBet(table, player, host, "ACTIVE", false, false, 100, 0);
        UUID oneSide = insertBet(table, player, host, "ACTIVE", false, true, 100, 0);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", oneSide, host);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes')", oneSide, host);
        UUID contested = insertBet(table, player, host, "ACTIVE", false, true, 100, 0);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", contested, host);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'No')", contested, host);
        for (UUID bet : List.of(nobody, oneSide, contested)) {
            assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
        }
        assertThat(state(nobody)).isEqualTo("WASHED:" + BetLockService.NOBODY_PICKED);
        assertThat(state(oneSide)).isEqualTo("WASHED:" + BetLockService.ONE_OPTION);
        assertThat(state(contested)).isEqualTo("PENDING:");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_entries WHERE bet_id IN (?, ?)", Integer.class,
                nobody, oneSide)).as("a wash moves no points").isZero();
        assertThat(eventCount("bet.resolved.v1", nobody) + eventCount("bet.resolved.v1", oneSide))
                .as("announced like any wash").isEqualTo(2);
    }

    private String state(UUID bet) {
        return jdbc.queryForObject("SELECT status || ':' || coalesce(wash_reason, '') FROM bets WHERE id = ?",
                String.class, bet);
    }

    @Test
    void betLockRechecksEligibilityAndDropsEveryoneLeftWithoutAPick() {
        UUID host = UUID.randomUUID();
        UUID exact = UUID.randomUUID();
        UUID over = UUID.randomUUID();
        UUID frozen = UUID.randomUUID();
        UUID limited = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'lockhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'lockexact', 1, 'PLAYER', 'ACTIVE'),
                (?, 'lockover', 1, 'PLAYER', 'ACTIVE'),
                (?, 'lockfrozen', 1, 'PLAYER', 'FROZEN'),
                (?, 'locklimited', 1, 'PLAYER', 'ACTIVE')
                """, host, exact, over, frozen, limited);
        // One point each.
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Lock', 'T', 100)", table);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role, can_bet) VALUES
                (?, ?, 'HOST', true), (?, ?, 'MEMBER', true), (?, ?, 'MEMBER', true),
                (?, ?, 'MEMBER', true), (?, ?, 'MEMBER', false)
                """, table, host, table, exact, table, over, table, frozen, table, limited);
        // "over" lost 0.10 since, so a 1-point pick no longer fits their points.
        UUID earlier = insertBet(table, over, host, "SETTLED", false, true, 10, 0);
        appendDelta(earlier, table, over, host, -10);
        UUID bet = insertBet(table, exact, host, "ACTIVE", false, true, 100, 0);
        jdbc.update("""
                INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?), (?, ?), (?, ?), (?, ?)
                """, bet, over, bet, frozen, bet, limited, bet, host);
        jdbc.update("""
                INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'No'), (?, ?, 'No'), (?, ?, 'No')
                """, bet, over, bet, frozen, bet, limited);
        assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
        // Free points aren't checked again at lock (every pick was checked when it went in): the pick that no longer
        // fits stays. A frozen player's and a no-betting member's picks drop.
        assertThat(jdbc.queryForList("SELECT user_id FROM picks WHERE bet_id = ?", UUID.class, bet))
                .containsExactlyInAnyOrder(exact, over);
        // The host's No guess and the dropped picks are out of the bet once it locks (owner decision, 2026-11-24):
        // they don't count, and it isn't one of their pending tickets.
        assertThat(jdbc.queryForList("SELECT user_id FROM bet_participants WHERE bet_id = ?", UUID.class, bet))
                .containsExactlyInAnyOrder(exact, over);
        assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.ALREADY_LOCKED);
        assertThat(eventCount("bet.locked.v1", bet)).isEqualTo(1);

        UUID fun = insertBet(table, over, host, "ACTIVE", true, true, 100, 0);
        assertThat(betLocks.lock(fun)).isEqualTo(BetLockService.Outcome.LOCKED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM picks WHERE bet_id = ?", Integer.class, fun)).isEqualTo(1);
        UUID future = insertBet(table, exact, host, "ACTIVE", false, true, 100, 0);
        jdbc.update("UPDATE bets SET locks_at = now() + interval '1 minute' WHERE id = ?", future);
        assertThat(betLocks.lock(future)).isEqualTo(BetLockService.Outcome.NOT_DUE);
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, future)).isEqualTo("ACTIVE");
    }

    @Test
    void betLockRetriesWhenPickAppearsWhileWaitingForTable() throws Exception {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'locknewhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'locknewuser', 1, 'PLAYER', 'ACTIVE')
                """, host, player);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Race', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        UUID bet = insertBet(table, player, host, "ACTIVE", false, false, 100, 0);
        var inserted = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var writer = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
                jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, player);
                jdbc.queryForObject("SELECT id FROM tables WHERE id = ? FOR UPDATE", UUID.class, table);
                jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", bet, player);
                jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes')", bet, player);
                inserted.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
            var lock = executor.submit(() -> betLocks.lock(bet));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                            AND query LIKE 'SELECT id FROM tables WHERE id = % FOR UPDATE')
                        """, Boolean.class));
                if (!waiting) Thread.sleep(25);
            }
            assertThat(waiting).isTrue();
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> lock.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(BetLockService.ParticipantsChanged.class);
            assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet)).isEqualTo("ACTIVE");
            assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM picks WHERE bet_id = ?", Integer.class, bet)).isEqualTo(1);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
