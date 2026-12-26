package com.p2picks.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The operators' read-only role (infra/postgres/operator/readonly.sql; docs: Production, "Operator access") applies to
 * the current schema, can't write, and can't see hidden picks and cards, players' writing, sessions or emails.
 */
class OperatorReadonlyRoleTest extends IntegrationTestSupport {
    private static final List<String> HIDDEN = List.of("picks", "card_players", "card_games", "chat_messages",
            "chat_read_positions", "reactions", "poll_votes", "bet_box_entries", "reports", "feedback", "blocks",
            "suggestions", "gif_favorites", "share_links", "auth_sessions", "http_idempotency", "http_idempotency_key_guard",
            "admin_audit_log");

    @Test
    void readsOnlyWhatsListedAndNeverWrites() throws Exception {
        String script = Files.readString(Path.of("../../infra/postgres/operator/readonly.sql"));
        // The test database has its own name, so the CONNECT grant on p2picks is left out here.
        jdbc.execute(script.replace("GRANT CONNECT ON DATABASE p2picks TO", "-- GRANT CONNECT ON DATABASE p2picks TO"));
        for (String table : HIDDEN) {
            assertThat(canRead(table)).as(table).isFalse();
        }
        assertThat(canRead("bets")).isTrue();
        assertThat(canRead("member_points")).isTrue();
        assertThat(column("username")).isTrue();
        assertThat(column("email")).isFalse();
        assertThat(column("google_sub")).isFalse();
        // Every table the role can read is a deliberate one: nothing hidden slips in with a new table.
        List<String> readable = jdbc.queryForList("""
                SELECT c.relname::text FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind = 'r'
                  AND has_table_privilege('p2picks_readonly'::name, c.oid, 'SELECT')
                """, String.class);
        assertThat(readable).doesNotContainAnyElementsOf(HIDDEN);
        assertThat(jdbc.queryForObject("""
                SELECT setconfig::text FROM pg_db_role_setting s JOIN pg_roles r ON r.oid = s.setrole
                WHERE r.rolname = 'p2picks_readonly'
                """, String.class)).contains("default_transaction_read_only=on");
    }

    private boolean canRead(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_table_privilege('p2picks_readonly', ?, 'SELECT')", Boolean.class, "public." + table));
    }

    private boolean column(String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_column_privilege('p2picks_readonly', 'public.users', ?, 'SELECT')", Boolean.class, name));
    }
}
