package com.p2picks.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

class SchemaIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private Outbox outbox;

    @Test
    void migratesAndEnforcesUserIdentityAndDeletionConstraints() {
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        UUID userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, ?, ?, ?)",
                userId, "sample_user", 1, "PLAYER", "ACTIVE");
        assertThat(jdbc.queryForObject(
                        "SELECT id FROM users WHERE username = ?::citext", UUID.class, "SAMPLE_USER"))
                .isEqualTo(userId);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, ?, ?, ?)",
                        UUID.randomUUID(), "sample_user", 1, "PLAYER", "ACTIVE"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET username = ? WHERE id = ?", "Bad Name", userId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET hue = NULL WHERE id = ?", userId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET status = 'DELETED', deleted_at = now() WHERE id = ?", userId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update(
                        "UPDATE users SET username = NULL, hue = NULL, status = 'DELETED', deleted_at = now() WHERE id = ?",
                        userId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id = ? AND username IS NULL", Integer.class, userId))
                .isEqualTo(1);
    }

    @Test
    void storesSessionsWithValidLifetimeAndExistingUser() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();
        jdbc.update(
                "INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, ?, ?, ?)",
                userId, "session_user", 1, "PLAYER", "ACTIVE");
        jdbc.update(
                "INSERT INTO auth_sessions (id, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
                sessionId, userId, now, now.plusHours(8));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_sessions WHERE id = ? AND revoked_at IS NULL",
                        Integer.class, sessionId))
                .isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO auth_sessions (id, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
                        UUID.randomUUID(), userId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO auth_sessions (id, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
                        UUID.randomUUID(), UUID.randomUUID(), now, now.plusHours(8)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void socialRelationshipsAreDirectedUniqueAndCannotReferenceSelfOrMissingUsers() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'social_first', 1, 'PLAYER', 'ACTIVE'),
                       (?, 'social_second', 2, 'PLAYER', 'ACTIVE')
                """, first, second);

        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", first, second);
        jdbc.update("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", second, first);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", first, second))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", first, first))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO follows (follower_id, followee_id) VALUES (?, ?)", first, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("DELETE FROM follows WHERE follower_id IN (?, ?)", first, second);
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", first, second);
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", second, first);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", first, second))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", first, first))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", first, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void tablesHaveOneHostWithEveryPermission() {
        UUID tableId = UUID.randomUUID();
        UUID firstHost = UUID.randomUUID();
        UUID secondHost = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'table_host1', 1, 'PLAYER', 'ACTIVE'),
                       (?, 'table_host2', 2, 'PLAYER', 'ACTIVE'),
                       (?, 'table_member', 3, 'PLAYER', 'ACTIVE')
                """, firstHost, secondHost, member);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, ?, ?, 1000000)",
                tableId, "Test table", "T");
        jdbc.update("""
                INSERT INTO table_members (table_id, user_id, role)
                VALUES (?, ?, 'HOST'), (?, ?, 'MEMBER'), (?, ?, 'MEMBER')
                """, tableId, firstHost, tableId, secondHost, tableId, member);

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE table_members SET role = 'HOST' WHERE table_id = ? AND user_id = ?", tableId, secondHost))
                .as("one host per table").isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE table_members SET can_bet = false WHERE table_id = ? AND user_id = ?",
                        tableId, firstHost))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')",
                        tableId, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void tableInvitationsAllowOnlyOnePendingInvitePerRecipient() {
        UUID tableId = UUID.randomUUID();
        UUID inviter = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        UUID inviteId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'invite_host', 1, 'PLAYER', 'ACTIVE'),
                       (?, 'invite_target', 2, 'PLAYER', 'ACTIVE')
                """, inviter, recipient);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, ?, ?, 1000000)",
                tableId, "Invite table", "T");
        jdbc.update("INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                inviteId, tableId, inviter, recipient);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                        UUID.randomUUID(), tableId, inviter, recipient))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                        UUID.randomUUID(), tableId, inviter, inviter))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE table_invites SET status = 'DECLINED' WHERE id = ?", inviteId);
        assertThat(jdbc.update(
                        "INSERT INTO table_invites (id, table_id, from_id, user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
                        UUID.randomUUID(), tableId, inviter, recipient))
                .isEqualTo(1);
    }

    @Test
    void eventsAndDomainChangesCommitOrRollBackTogether() {
        UUID table = UUID.randomUUID();
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Event table', 'T', 1000000)", table);
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE tables SET polls_enabled = false WHERE id = ?", table);
            outbox.append(OutboxEvent.TABLE_SETTINGS_CHANGED, table,
                    Map.of("tableId", table.toString(), "version", 0));
            throw new IllegalStateException("rollback test");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(eventCount(null, table)).isZero();
        assertThat(jdbc.queryForObject("SELECT polls_enabled FROM tables WHERE id = ?", Boolean.class, table))
                .isTrue();

        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE tables SET polls_enabled = false WHERE id = ?", table);
            outbox.append(OutboxEvent.TABLE_SETTINGS_CHANGED, table,
                    Map.of("tableId", table.toString(), "version", 1));
        });
        assertThat(events(null, table)).singleElement()
                .satisfies(event -> assertThat(event.path("payload").path("version").asInt()).isEqualTo(1));
        assertThat(jdbc.queryForObject("SELECT polls_enabled FROM tables WHERE id = ?", Boolean.class, table))
                .isFalse();
    }

    @Test
    void betParticipationKeepsNoGuessSeparateAndSnapshotsTheHostAtLock() {
        UUID userId = UUID.randomUUID();
        UUID tableId = UUID.randomUUID();
        UUID betId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'bet_host', 1, 'PLAYER', 'ACTIVE')
                """, userId);
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, ?, ?, 1000000)",
                tableId, "Bets", "T");
        jdbc.update("""
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices,
                                  wager_cents, locks_at)
                VALUES (?, ?, ?, 'u2pick', '{}'::jsonb, 'Next play?', '["Pass","Run"]'::jsonb,
                        100, now())
                """, betId, tableId, userId);
        assertThatThrownBy(() -> jdbc.update("UPDATE bets SET wager_cents = 9 WHERE id = ?", betId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE bets SET wager_cents = 1001 WHERE id = ?", betId))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE bets SET wager_cents = 10 WHERE id = ?", betId);
        jdbc.update("UPDATE bets SET wager_cents = 1000 WHERE id = ?", betId);
        jdbc.update("UPDATE bets SET wager_cents = 0 WHERE id = ?", betId);
        assertThat(jdbc.queryForObject("SELECT is_4fun FROM bets WHERE id = ?", Boolean.class, betId)).isTrue();
        jdbc.update("UPDATE bets SET wager_cents = 100 WHERE id = ?", betId);
        assertThat(jdbc.queryForObject("SELECT is_4fun FROM bets WHERE id = ?", Boolean.class, betId)).isFalse();
        // The flag is derived from the wager: it can't be written, so it never disagrees with it.
        assertThatThrownBy(() -> jdbc.update("UPDATE bets SET is_4fun = true WHERE id = ?", betId))
                .isInstanceOf(org.springframework.jdbc.BadSqlGrammarException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bet_participants WHERE bet_id = ?",
                        Integer.class, betId)).isZero();
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Pass')", betId, userId))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("INSERT INTO bet_participants (bet_id, user_id) VALUES (?, ?)", betId, userId);
        Long order = jdbc.queryForObject("""
                SELECT participation_order FROM bet_participants WHERE bet_id = ? AND user_id = ?
                """, Long.class, betId, userId);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Pass')", betId, userId);
        jdbc.update("DELETE FROM picks WHERE bet_id = ? AND user_id = ?", betId, userId);
        assertThat(jdbc.queryForObject("""
                SELECT participation_order FROM bet_participants WHERE bet_id = ? AND user_id = ?
                """, Long.class, betId, userId)).isEqualTo(order);
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, ' No Guess ')", betId, userId))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("INSERT INTO picks (bet_id, user_id, choice) VALUES (?, ?, 'Run')", betId, userId);
        assertThat(jdbc.queryForObject("""
                SELECT participation_order FROM bet_participants WHERE bet_id = ? AND user_id = ?
                """, Long.class, betId, userId)).isEqualTo(order);

        assertThatThrownBy(() -> jdbc.update("UPDATE bets SET status = 'PENDING' WHERE id = ?", betId))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE bets SET status = 'PENDING', locked_at = now() WHERE id = ?", betId);
    }

    @Test
    void pointsHistoryIsAppendOnlyAndOnlyTheSettledTickChanges() {
        UUID host = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID table = UUID.randomUUID();
        UUID otherTable = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        UUID standing = UUID.randomUUID();
        UUID topUp = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, 'points_host', 1, 'PLAYER', 'ACTIVE'),
                       (?, 'points_member', 2, 'PLAYER', 'ACTIVE')
                """, host, member);
        jdbc.update("""
                INSERT INTO tables (id, name, emoji, starting_points_cents)
                VALUES (?, 'Points', 'T', 10000), (?, 'Other points', 'T', 10000)
                """, table, otherTable);
        // Starting points: whole points from 1 to 100,000, and required.
        for (Integer bad : java.util.Arrays.asList(0, 150, 10_000_100, null)) {
            assertThatThrownBy(() -> jdbc.update("UPDATE tables SET starting_points_cents = ? WHERE id = ?", bad, table))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        jdbc.update("INSERT INTO table_sessions (id, table_id, host_id) VALUES (?, ?, ?)", session, table, host);
        String insertStanding = """
                INSERT INTO standings (id, table_id, user_id, host_id, session_id, reason, net_cents, top_ups_cents)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        jdbc.update(insertStanding, standing, table, member, host, session, "settle", -250, 500);
        jdbc.update(insertStanding, UUID.randomUUID(), table, member, host, null, "left", 0, 0);
        assertThatThrownBy(() -> jdbc.update(insertStanding, UUID.randomUUID(), table, member, host, session,
                "settle", 0, 0)).as("one standing per member per session")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insertStanding, UUID.randomUUID(), table, host, host, null,
                "settle", 0, 0)).as("a Settle table standing belongs to a session")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insertStanding, UUID.randomUUID(), table, host, host, session,
                "left", 0, 0)).as("leaving is no session")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insertStanding, UUID.randomUUID(), otherTable, host, host, session,
                "settle", 0, 0)).as("a session is one table's")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insertStanding, UUID.randomUUID(), table, host, host, null,
                "left", 0, -1)).isInstanceOf(DataIntegrityViolationException.class);

        // Only the Settled tick changes, and it names who ticked.
        jdbc.update("UPDATE standings SET settled_at = now(), settled_by = ? WHERE id = ?", host, standing);
        jdbc.update("UPDATE standings SET settled_at = NULL, settled_by = NULL WHERE id = ?", standing);
        assertThatThrownBy(() -> jdbc.update("UPDATE standings SET settled_at = now() WHERE id = ?", standing))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE standings SET net_cents = 0 WHERE id = ?", standing))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE standings SET host_id = ? WHERE id = ?", member, standing))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM standings WHERE id = ?", standing))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE table_sessions SET host_id = ? WHERE id = ?", member, session))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM table_sessions WHERE id = ?", session))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Top-ups are append-only and always add something.
        jdbc.update("INSERT INTO top_ups (id, table_id, user_id, host_id, amount_cents) VALUES (?, ?, ?, ?, 500)",
                topUp, table, member, host);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO top_ups (id, table_id, user_id, host_id, amount_cents) VALUES (?, ?, ?, ?, 0)
                """, UUID.randomUUID(), table, member, host)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE top_ups SET amount_cents = 1 WHERE id = ?", topUp))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM top_ups WHERE id = ?", topUp))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
