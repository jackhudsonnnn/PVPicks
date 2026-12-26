package com.p2picks.app.tables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class TableArchiveStorageTest {
    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static JdbcTemplate jdbc;
    private static DataSourceTransactionManager transactions;
    private static TransactionTemplate transaction;

    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load().migrate();
        DriverManagerDataSource dataSource =
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        transactions = new DataSourceTransactionManager(dataSource);
        transaction = new TransactionTemplate(transactions);
    }

    @Test
    void archiveSnapshotSurvivesMembershipRemovalAndRejectsDuplicateOrMissingReferences() {
        UUID user = user();
        UUID table = table("ABCDEF");
        jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, user);
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", table);
            jdbc.update("""
                    INSERT INTO table_archive_members (table_id, user_id)
                    SELECT table_id, user_id FROM table_members WHERE table_id = ?
                    """, table);
        });
        jdbc.update("DELETE FROM table_members WHERE table_id = ? AND user_id = ?", table, user);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM table_archive_members WHERE table_id = ? AND user_id = ?",
                Integer.class, table, user)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO table_archive_members (table_id, user_id) VALUES (?, ?)", table, user))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO table_archive_members (table_id, user_id) VALUES (?, ?)", table, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO table_archive_members (table_id, user_id) VALUES (?, ?)", UUID.randomUUID(), user))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void failedSnapshotRollsBackArchiveMarker() {
        UUID table = table("BCDEFG");
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE tables SET archived_at = now() WHERE id = ?", table);
            jdbc.update("INSERT INTO table_archive_members (table_id, user_id) VALUES (?, ?)",
                    table, UUID.randomUUID());
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tables WHERE id = ? AND archived_at IS NULL",
                Integer.class, table)).isEqualTo(1);
    }

    @Test
    void chatOfATableArchivedOverAYearAgoIsDeletedAndPointsRecordsStay() {
        UUID user = user();
        UUID old = table("CDEFGH");
        UUID recent = table("DEFGHI");
        for (UUID table : List.of(old, recent)) {
            jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, user);
            jdbc.update("INSERT INTO table_archive_members (table_id, user_id) VALUES (?, ?)", table, user);
            jdbc.update("""
                    INSERT INTO chat_messages (id, table_id, message_order, kind, author_id, text)
                    VALUES (?, ?, 1, 'text', ?, 'gg')
                    """, UUID.randomUUID(), table, user);
            jdbc.update("""
                    INSERT INTO chat_read_positions (table_id, user_id, last_read_order) VALUES (?, ?, 1)
                    """, table, user);
        }
        jdbc.update("UPDATE tables SET archived_at = now() - interval '366 days' WHERE id = ?", old);
        jdbc.update("UPDATE tables SET archived_at = now() - interval '364 days' WHERE id = ?", recent);

        assertThat(new ArchiveRetention(jdbc, transactions).deleteOlderThan(ArchiveRetention.RETENTION)).isEqualTo(1);

        for (String sql : List.of("SELECT count(*) FROM chat_messages WHERE table_id = ?",
                "SELECT count(*) FROM chat_read_positions WHERE table_id = ?",
                "SELECT count(*) FROM table_archive_members WHERE table_id = ?")) {
            assertThat(jdbc.queryForObject(sql, Integer.class, old)).as(sql).isZero();
            assertThat(jdbc.queryForObject(sql, Integer.class, recent)).as("under a year: " + sql).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM table_members WHERE table_id = ?", Integer.class, old))
                .as("membership stays with the points records").isEqualTo(1);
    }

    @Test
    void aCleanupThatFailsPartwayDeletesNothing() {
        UUID user = user();
        UUID table = table("EFGHIJ");
        jdbc.update("INSERT INTO table_archive_members (table_id, user_id) VALUES (?, ?)", table, user);
        jdbc.update("""
                INSERT INTO chat_messages (id, table_id, message_order, kind, author_id, text)
                VALUES (?, ?, 1, 'text', ?, 'gg')
                """, UUID.randomUUID(), table, user);
        jdbc.update("UPDATE tables SET archived_at = now() - interval '366 days' WHERE id = ?", table);
        // The last of its deletes fails.
        jdbc.execute("""
                CREATE FUNCTION refuse_delete() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'refused'; END $$
                """);
        jdbc.execute("""
                CREATE TRIGGER refuse_delete BEFORE DELETE ON table_archive_members
                FOR EACH ROW EXECUTE FUNCTION refuse_delete()
                """);
        try {
            new ArchiveRetention(jdbc, transactions).clean();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE table_id = ?", Integer.class,
                    table)).isEqualTo(1);
        } finally {
            jdbc.execute("DROP FUNCTION refuse_delete() CASCADE");
            jdbc.update("DELETE FROM chat_messages WHERE table_id = ?", table);
        }
    }

    private static UUID user() {
        UUID user = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, user, "u" + user.toString().substring(0, 12).replace("-", ""));
        return user;
    }

    private static UUID table(String code) {
        UUID table = UUID.randomUUID();
        jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, 'Table', 'T', 1000000)", table);
        return table;
    }
}
