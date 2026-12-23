package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.common.Outbox;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class BetLockWorkerTest {
    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static BetLockWorker worker;
    /** Hears the events the worker publishes (it has no realtime listener of its own here). */
    private static java.sql.Connection listener;

    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load().migrate();
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        transaction = new TransactionTemplate(manager);
        try {
            listener = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword());
            listener.createStatement().execute("LISTEN " + Outbox.CHANNEL);
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException(exception);
        }
        worker = new BetLockWorker(jdbc,
                new BetLockService(jdbc, new Outbox(jdbc, new ObjectMapper()),
                new BetResolutionWriter(jdbc, new Outbox(jdbc, new ObjectMapper()), noLiveStats()), noModeRules(), noLiveStats(), noSuggestions()), manager);
    }

    @Test
    void overdueScanContinuesPastFailuresAcrossPagesAndRetriesOnRecovery() throws Exception {
        UUID host = user("workerhost", "ACTIVE");
        UUID frozen = user("workerfrozen", "FROZEN");
        UUID table = table("W3A3QA");
        UUID brokenTable = table("W3A4QA");
        member(table, host, "HOST");
        member(brokenTable, frozen, "MEMBER");
        // An archived table makes its bet fail to lock until the table is back.
        jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", brokenTable);
        UUID broken = bet(brokenTable, frozen, "u2pick", "3 minutes");
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", broken, frozen);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes')", broken, frozen);
        for (int i = 0; i < 101; i++) bet(table, host, "u2pick", "1 minute");
        // Closed a second ago: still in its exit window, so it waits (BetLockService.EXIT_SECONDS).
        UUID leaving = bet(table, host, "u2pick", "1 second");
        UUID future = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices,
                                  wager_cents, locks_at)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'Future?', '["Yes","No"]', 100,
                        clock_timestamp() + interval '1 hour')
                """, future, table, host);
        worker.poll();
        // They lock; with no picks they wash at once ("Nobody picked").
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM bets WHERE table_id = ? AND status = 'WASHED' AND locked_at IS NOT NULL
                """, Integer.class, table)).isEqualTo(101);
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, broken)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM picks WHERE bet_id = ?", Integer.class, broken)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, future)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, leaving))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM bets WHERE table_id = ? AND status = 'WASHED'
                """, Integer.class, table)).isEqualTo(101);
        jdbc.update("UPDATE tables SET archived_at = NULL WHERE id = ?", brokenTable);
        worker.poll();
        // The frozen player's pick is dropped at lock, leaving nobody: it washes.
        assertThat(jdbc.queryForObject("SELECT status || ':' || wash_reason FROM bets WHERE id = ?", String.class,
                broken)).isEqualTo("WASHED:" + BetLockService.NOBODY_PICKED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM picks WHERE bet_id = ?", Integer.class, broken)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bet_participants WHERE bet_id = ?", Integer.class, broken))
                .isZero();
        UUID race = bet(table, host, "u2pick", "1 minute");
        heard();
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var one = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                worker.poll();
                return null;
            });
            var two = executor.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                worker.poll();
                return null;
            });
            start.countDown();
            one.get(20, TimeUnit.SECONDS);
            two.get(20, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(heard().stream().filter(event -> event.path("aggregateId").asText().equals(race.toString())
                && event.path("eventType").asText().equals("bet.locked.v1"))).hasSize(1);
    }

    /** Every event published since the last call. */
    private static java.util.List<com.fasterxml.jackson.databind.JsonNode> heard() throws Exception {
        var events = new java.util.ArrayList<com.fasterxml.jackson.databind.JsonNode>();
        var mapper = new ObjectMapper();
        while (true) {
            var batch = listener.unwrap(org.postgresql.PGConnection.class).getNotifications(500);
            if (batch == null || batch.length == 0) return events;
            for (var notification : batch) events.add(mapper.readTree(notification.getParameter()));
        }
    }

    @Test
    void participantRaceIsRetriedOnTheNextScan() throws Exception {
        UUID host = user("workerhost2", "ACTIVE");
        UUID picker = user("workerpicker", "ACTIVE");
        UUID table = table("W3B3QA");
        member(table, host, "HOST");
        member(table, picker, "MEMBER");
        UUID bet = bet(table, host, "u2pick", "1 minute");
        var inserted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var writer = executor.submit(() -> transaction.executeWithoutResult(ignored -> {
                jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, picker);
                jdbc.queryForObject("SELECT id FROM tables WHERE id = ? FOR UPDATE", UUID.class, table);
                jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", bet, picker);
                jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Yes')", bet, picker);
                inserted.countDown();
                await(release);
            }));
            assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
            var scan = executor.submit(worker::poll);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < deadline) {
                waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                            AND query LIKE 'SELECT id FROM tables WHERE id = % FOR UPDATE')
                        """, Boolean.class));
                if (!waiting) Thread.sleep(20);
            }
            assertThat(waiting).isTrue();
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            scan.get(10, TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, bet)).isEqualTo("ACTIVE");
            worker.poll();
            // It locked with the late pick counted: a single pick is one option, so it washes at lock.
            assertThat(jdbc.queryForObject("SELECT status || ':' || wash_reason FROM bets WHERE id = ?", String.class,
                    bet)).isEqualTo("WASHED:" + BetLockService.ONE_OPTION);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM picks WHERE bet_id = ?", Integer.class, bet)).isEqualTo(1);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void lockTimeoutLeavesOtherDueBetsProcessableAndRetriesLater() throws Exception {
        UUID host = user("workerhost3", "ACTIVE");
        UUID blockedTable = table("W3C3QA");
        UUID otherTable = table("W3C4QA");
        member(blockedTable, host, "HOST");
        member(otherTable, host, "HOST");
        UUID blocked = bet(blockedTable, host, "u2pick", "2 minutes");
        UUID available = bet(otherTable, host, "u2pick", "1 minute");
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var holder = executor.submit(() -> transaction.executeWithoutResult(ignored -> {
                jdbc.queryForObject("SELECT id FROM tables WHERE id = ? FOR UPDATE", UUID.class, blockedTable);
                held.countDown();
                await(release);
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            worker.poll();
            assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?", String.class, blocked)).isEqualTo("ACTIVE");
            assertThat(jdbc.queryForObject("SELECT locked_at IS NOT NULL FROM bets WHERE id = ?", Boolean.class,
                    available)).isTrue();
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            worker.poll();
            assertThat(jdbc.queryForObject("SELECT locked_at IS NOT NULL FROM bets WHERE id = ?", Boolean.class,
                    blocked)).isTrue();
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void scanErrorsAreNotReportedAsAnEmptyScan() {
        var missing = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/unavailable",
                "test", "test");
        var failingJdbc = new JdbcTemplate(missing);
        var failing = new BetLockWorker(failingJdbc,
                new BetLockService(failingJdbc, new Outbox(failingJdbc, new ObjectMapper()),
                new BetResolutionWriter(failingJdbc, new Outbox(failingJdbc, new ObjectMapper()), noLiveStats()), noModeRules(), noLiveStats(), noSuggestions()),
                new DataSourceTransactionManager(missing));
        assertThatThrownBy(failing::poll).isInstanceOf(DataAccessException.class);
    }

    private UUID user(String name, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, ?, 1, 'PLAYER', ?)
                """, id, name, status);
        return id;
    }

    private UUID table(String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Worker', 'T', 1000000)", id);
        return id;
    }

    private void member(UUID table, UUID user, String role) {
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, ?)", table, user, role);
    }

    private UUID bet(UUID table, UUID proposer, String mode, String overdue) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, game_id, config, question, choices,
                                  wager_cents, locks_at)
                VALUES (?, ?, ?, ?, CASE WHEN ? = 'u2pick' THEN NULL ELSE 'game' END, '{}'::jsonb,
                        'Question?', '["Yes","No"]', 100, clock_timestamp() - ?::interval)
                """, id, table, proposer, mode, mode, overdue);
        return id;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private static org.springframework.beans.factory.ObjectProvider<BetLiveStats> noLiveStats() {
        return new org.springframework.beans.factory.support.StaticListableBeanFactory().getBeanProvider(BetLiveStats.class);
    }

    private static org.springframework.beans.factory.ObjectProvider<com.p2picks.app.common.SuggestionRewards>
            noSuggestions() {
        return new org.springframework.beans.factory.support.StaticListableBeanFactory()
                .getBeanProvider(com.p2picks.app.common.SuggestionRewards.class);
    }

    private static org.springframework.beans.factory.ObjectProvider<LockWashRule> noModeRules() {
        return new org.springframework.beans.factory.support.StaticListableBeanFactory().getBeanProvider(LockWashRule.class);
    }
}
