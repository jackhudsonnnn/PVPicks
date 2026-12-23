package com.p2picks.app.bets;

import com.p2picks.app.security.MutationAuthentication;

import com.p2picks.app.common.Refusal;

import com.p2picks.app.common.WriteOutcome;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;

class BetPickIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private BetLockService betLocks;

    @Autowired
    private BetPickService betPicks;

    @Test
    void betPickPreservesParticipationAndRetryPrivacy() throws Exception {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'pickhost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'pickplayer', 1, 'PLAYER', 'ACTIVE')
                """, host, player);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Pick', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        UUID bet = insertBet(table, player, host, "ACTIVE", false, false, 100, 0);
        jdbc.update("UPDATE bets SET locks_at = now() + interval '10 minutes' WHERE id = ?", bet);
        Jwt jwt = decoder.decode(loginAs("pickplayer").getValue());
        assertThat(betPicks.change(jwt, bet, null, "pick-clear-before")).isEqualTo(WriteOutcome.DONE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bet_participants WHERE bet_id = ?", Integer.class, bet)).isZero();
        assertThatThrownBy(() -> betPicks.change(jwt, bet, "Other", "pick-invalid"))
                .isInstanceOf(BetPickService.InvalidChoice.class);
        assertThat(betPicks.change(jwt, bet, "Yes", "pick-invalid")).isEqualTo(WriteOutcome.DONE);
        Long order = jdbc.queryForObject("SELECT participation_order FROM bet_participants WHERE bet_id = ? AND user_id = ?",
                Long.class, bet, player);
        assertThat(betPicks.change(jwt, bet, "No", "pick-change")).isEqualTo(WriteOutcome.DONE);
        assertThat(betPicks.change(jwt, bet, "Yes", "pick-invalid")).isEqualTo(WriteOutcome.REPLAYED);
        assertThat(jdbc.queryForObject("SELECT choice FROM picks WHERE bet_id = ? AND user_id = ?",
                String.class, bet, player)).isEqualTo("No");
        assertThatThrownBy(() -> betPicks.change(jwt, bet, "No", "pick-invalid"))
                .isInstanceOfSatisfying(Refusal.class, refusal -> assertThat(refusal.status()).isEqualTo(409));
        assertThat(betPicks.change(jwt, bet, null, "pick-clear")).isEqualTo(WriteOutcome.DONE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM picks WHERE bet_id = ?", Integer.class, bet)).isZero();
        assertThat(betPicks.change(jwt, bet, "Yes", "pick-rejoin")).isEqualTo(WriteOutcome.DONE);
        assertThat(jdbc.queryForObject("SELECT participation_order FROM bet_participants WHERE bet_id = ? AND user_id = ?",
                Long.class, bet, player)).isEqualTo(order);
        List<String> payloads = events("bet.pick_count.changed.v1", bet).stream()
                .map(event -> event.path("payload").toString()).toList();
        assertThat(payloads).hasSize(3);
        for (String payload : payloads) {
            JsonNode event = json.readTree(payload);
            assertThat(event.size()).isEqualTo(2);
            assertThat(event.path("betId").asText()).isEqualTo(bet.toString());
            assertThat(event.path("tableId").asText()).isEqualTo(table.toString());
        }
        jdbc.update("UPDATE bets SET locks_at = now() - interval '1 minute' WHERE id = ?", bet);
        assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
        assertThat(betPicks.change(jwt, bet, "No", "pick-change")).isEqualTo(WriteOutcome.REPLAYED);
        assertThatThrownBy(() -> betPicks.change(jwt, bet, "No", "pick-after-lock"))
                .isInstanceOf(BetPickService.Closed.class);
        jdbc.update("UPDATE table_members SET can_bet = false WHERE table_id = ? AND user_id = ?", table, player);
        assertThatThrownBy(() -> betPicks.change(jwt, bet, "Yes", "pick-rejoin"))
                .isInstanceOfSatisfying(Refusal.class, refusal -> assertThat(refusal.status()).isEqualTo(403));
        jdbc.update("UPDATE auth_sessions SET revoked_at = now() WHERE user_id = ?", player);
        assertThatThrownBy(() -> betPicks.change(jwt, bet, "Yes", "pick-rejoin"))
                .isInstanceOf(MutationAuthentication.ExpiredSession.class);
    }

    @Test
    void anyoneCanPickOrChangeUntilLock() throws Exception {
        UUID host = UUID.randomUUID();
        UUID early = UUID.randomUUID();
        UUID late = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'latehost', 1, 'PLAYER', 'ACTIVE'), (?, 'lateearly', 1, 'PLAYER', 'ACTIVE'),
                (?, 'latelate', 1, 'PLAYER', 'ACTIVE')
                """, host, early, late);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Late', 'T', 1000000)", table);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER'),
                (?, ?, 'MEMBER')
                """, table, host, table, early, table, late);
        UUID bet = insertBet(table, early, host, "ACTIVE", false, false, 100, 0);
        jdbc.update("UPDATE bets SET locks_at = now() + interval '10 minutes' WHERE id = ?", bet);
        Jwt earlyJwt = decoder.decode(loginAs("lateearly").getValue());
        Jwt lateJwt = decoder.decode(loginAs("latelate").getValue());
        assertThat(betPicks.change(earlyJwt, bet, "Yes", "late-1")).isEqualTo(WriteOutcome.DONE);

        jdbc.update("UPDATE bets SET locks_at = clock_timestamp() + interval '5 seconds' WHERE id = ?", bet);
        // No late-entry cutoff: a first pick seconds before lock counts (owner decision, 2026-11-24).
        assertThat(betPicks.change(lateJwt, bet, "Yes", "late-2")).isEqualTo(WriteOutcome.DONE);
        assertThat(betPicks.change(earlyJwt, bet, "No", "late-3")).isEqualTo(WriteOutcome.DONE);
        assertThat(betPicks.change(earlyJwt, bet, null, "late-4")).isEqualTo(WriteOutcome.DONE);
    }

    @Test
    void theExitWindowLetsPlayersLeaveWithPicksHidden() throws Exception {
        UUID host = UUID.randomUUID();
        UUID stayer = UUID.randomUUID();
        UUID leaver = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'exithost', 1, 'PLAYER', 'ACTIVE'), (?, 'exitstayer', 1, 'PLAYER', 'ACTIVE'),
                (?, 'exitleaver', 1, 'PLAYER', 'ACTIVE')
                """, host, stayer, leaver);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Exit', 'T', 1000000)", table);
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER'),
                (?, ?, 'MEMBER')
                """, table, host, table, stayer, table, leaver);
        UUID bet = insertBet(table, stayer, host, "ACTIVE", false, false, 100, 0);
        jdbc.update("UPDATE bets SET locks_at = now() + interval '10 minutes' WHERE id = ?", bet);
        Jwt hostJwt = decoder.decode(loginAs("exithost").getValue());
        Jwt stayerJwt = decoder.decode(loginAs("exitstayer").getValue());
        Jwt leaverJwt = decoder.decode(loginAs("exitleaver").getValue());
        assertThat(betPicks.change(stayerJwt, bet, "Yes", "exit-1")).isEqualTo(WriteOutcome.DONE);
        assertThat(betPicks.change(leaverJwt, bet, "No", "exit-2")).isEqualTo(WriteOutcome.DONE);

        // Picks closed a second ago: nobody joins or changes sides, the bet doesn't lock yet, picks stay hidden.
        jdbc.update("UPDATE bets SET locks_at = clock_timestamp() - interval '1 second' WHERE id = ?", bet);
        assertThatThrownBy(() -> betPicks.change(hostJwt, bet, "Yes", "exit-3"))
                .isInstanceOf(BetPickService.Closed.class);
        assertThatThrownBy(() -> betPicks.change(stayerJwt, bet, "No", "exit-4"))
                .isInstanceOf(BetPickService.Closed.class);
        assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.NOT_DUE);
        JsonNode open = json.readTree(mvc.perform(get("/bets/" + bet).cookie(loginAs("exitstayer")))
                .andReturn().getResponse().getContentAsString());
        assertThat(open.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(open.has("picks")).isFalse();
        assertThat(java.time.Duration.between(java.time.OffsetDateTime.parse(open.path("locksAt").asText()),
                java.time.OffsetDateTime.parse(open.path("leaveUntil").asText())))
                .isEqualTo(java.time.Duration.ofSeconds(BetLockService.EXIT_SECONDS));

        // Leaving still works, and takes the player out of the bet at lock. Until then it stays in the public count,
        // with no count event, so leaves show together at lock.
        int countEvents = events("bet.pick_count.changed.v1", bet).size();
        assertThat(betPicks.change(leaverJwt, bet, null, "exit-5")).isEqualTo(WriteOutcome.DONE);
        assertThat(events("bet.pick_count.changed.v1", bet)).hasSize(countEvents);
        JsonNode left = json.readTree(mvc.perform(get("/bets/" + bet).cookie(loginAs("exitstayer")))
                .andReturn().getResponse().getContentAsString());
        assertThat(left.path("pickCount").asInt()).isEqualTo(2);
        jdbc.update("UPDATE bets SET locks_at = clock_timestamp() - interval '11 seconds' WHERE id = ?", bet);
        assertThatThrownBy(() -> betPicks.change(stayerJwt, bet, null, "exit-6"))
                .isInstanceOf(BetPickService.Closed.class);
        assertThat(betLocks.lock(bet)).isEqualTo(BetLockService.Outcome.LOCKED);
        assertThat(jdbc.queryForList("SELECT user_id FROM bet_participants WHERE bet_id = ?", UUID.class, bet))
                .containsExactly(stayer);
        JsonNode locked = json.readTree(mvc.perform(get("/bets/" + bet).cookie(loginAs("exitstayer")))
                .andReturn().getResponse().getContentAsString());
        assertThat(locked.has("leaveUntil")).isFalse();
        assertThat(locked.path("picks")).hasSize(1);
        assertThat(locked.path("pickCount").asInt()).isEqualTo(1);
    }

    @Test
    void betPicksMustFitFreePointsAndFourFunAlwaysFits() throws Exception {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'pickcaphost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'pickcapuser', 1, 'PLAYER', 'ACTIVE')
                """, host, player);
        // One point each; the player has half of it riding on a Pending bet.
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Pick cap', 'T', 100)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        insertBet(table, player, host, "PENDING", false, true, 50, 0);
        UUID bet = insertBet(table, player, host, "ACTIVE", false, false, 60, 0);
        UUID fun = insertBet(table, player, host, "ACTIVE", true, false, 50, 0);
        jdbc.update("""
                UPDATE bets SET locks_at = now() + interval '10 minutes',
                    mode = 'totals', game_id = 'game-1' WHERE id IN (?, ?)
                """, bet, fun);
        Jwt jwt = decoder.decode(loginAs("pickcapuser").getValue());
        assertThatThrownBy(() -> betPicks.change(jwt, bet, "Yes", "pick-cap"))
                .isInstanceOfSatisfying(BetPickService.NotEnoughPoints.class, refusal -> {
                    assertThat(refusal.code()).isEqualTo("not_enough_points");
                    assertThat(refusal.getMessage()).isEqualTo("You have 0.5 points free here; this needs 0.6 points.");
                });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bet_participants WHERE bet_id = ?", Integer.class, bet)).isZero();
        assertThat(betPicks.change(jwt, fun, "Yes", "pick-fun")).isEqualTo(WriteOutcome.DONE);
        // A top-up isn't possible at the start; a bigger start is: the host raises it, and the pick fits.
        jdbc.update("UPDATE tables SET starting_points_cents = 200 WHERE id = ?", table);
        assertThat(betPicks.change(jwt, bet, "Yes", "pick-cap")).isEqualTo(WriteOutcome.DONE);
    }

    @Test
    void betPickRechecksDeadlineAfterWaitingForTable() throws Exception {
        UUID host = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status) VALUES
                (?, 'pickwaithost', 1, 'PLAYER', 'ACTIVE'),
                (?, 'pickwaituser', 1, 'PLAYER', 'ACTIVE')
                """, host, player);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Pick wait', 'T', 1000000)", table);
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER')",
                table, host, table, player);
        UUID bet = insertBet(table, player, host, "ACTIVE", false, false, 100, 0);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", bet, player);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'No')", bet, player);
        Jwt jwt = decoder.decode(loginAs("pickwaituser").getValue());
        var held = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var holder = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
                jdbc.queryForObject("SELECT id FROM tables WHERE id = ? FOR UPDATE", UUID.class, table);
                held.countDown();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Release timed out");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            jdbc.update("UPDATE bets SET locks_at = clock_timestamp() + interval '4 seconds' WHERE id = ?", bet);
            var pick = executor.submit(() -> betPicks.change(jwt, bet, "Yes", "pick-wait"));
            long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < timeout) {
                waiting = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                            AND query LIKE 'SELECT id FROM tables WHERE id = %' AND query LIKE '%archived_at%')
                        """, Boolean.class));
                if (!waiting) Thread.sleep(25);
            }
            assertThat(waiting).isTrue();
            assertThat(jdbc.queryForObject("SELECT clock_timestamp() < locks_at FROM bets WHERE id = ?",
                    Boolean.class, bet)).isTrue();
            boolean due = false;
            while (!due && System.nanoTime() < timeout) {
                due = Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT clock_timestamp() >= locks_at FROM bets WHERE id = ?", Boolean.class, bet));
                if (!due) Thread.sleep(25);
            }
            assertThat(due).isTrue();
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> pick.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(BetPickService.Closed.class);
            // The refused change left the earlier pick as it was.
            assertThat(jdbc.queryForObject("SELECT choice FROM picks WHERE bet_id = ? AND user_id = ?",
                    String.class, bet, player)).isEqualTo("No");
            jdbc.update("UPDATE bets SET locks_at = clock_timestamp() + interval '1 minute' WHERE id = ?", bet);
            assertThat(betPicks.change(jwt, bet, "Yes", "pick-wait")).isEqualTo(WriteOutcome.DONE);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
