package com.p2picks.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the reads Home and the table page make cost stays flat as a player's world grows (docs/site/performance.md):
 * counted, not timed, so it fails the same way on every machine. {@code scripts/load/measure.mjs} times the same
 * reads at the caps by hand.
 *
 * <ul>
 *   <li>Each read sends the same SQL statements for a player at 2 small tables as at 12 bigger ones, so no read
 *       queries once per table, member or bet.
 *   <li>With bet history at the caps (100 tables of 300 bets), none of the statements those reads send scans the
 *       whole bets table: each finds its rows by index, whatever the history holds.
 * </ul>
 */
class ReadCostIntegrationTest extends IntegrationTestSupport {
    /** Tables whose size grows with history; a scan of one would grow with it. */
    private static final Set<String> HISTORY_TABLES = Set.of("bets");

    private record World(UUID viewer, String username, List<UUID> tables, List<UUID> firstTableMembers) {}

    @Test
    void readsSendTheSameStatementsHoweverBigThePlayersWorld() throws Exception {
        Map<String, List<String>> small = statementsPerRead(world(2, 3, 2, 3));
        Map<String, List<String>> big = statementsPerRead(world(12, 8, 40, 30));

        for (String read : small.keySet()) {
            assertThat(small.get(read)).as("%s was recorded", read).isNotEmpty();
            assertThat(big.get(read).size())
                    .as("%s sends as many statements for a bigger world.%nSmall:%n%s%nBig:%n%s", read,
                            listing(small.get(read)), listing(big.get(read)))
                    .isEqualTo(small.get(read).size());
        }
    }

    @Test
    void noReadScansTheWholeBetHistory() throws Exception {
        World world = world(3, 4, 5, 5);
        Set<String> statements = new LinkedHashSet<>();
        statementsPerRead(world).values().forEach(statements::addAll);

        List<String> scans = new ArrayList<>();
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        try {
            transaction.executeWithoutResult(status -> {
                seedCapHistory(world.viewer());
                jdbc.execute("ANALYZE bets");
                // The plan any parameters get: what a pooled prepared statement settles on after a few runs.
                jdbc.execute("SET LOCAL plan_cache_mode = force_generic_plan");
                for (String sql : statements) {
                    if (!isRead(sql)) continue;
                    String plan = genericPlan(sql);
                    try {
                        seqScans(json.readTree(plan), sql, scans);
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }
                status.setRollbackOnly();
            });
        } finally {
            // The rolled-back history leaves the planner's row estimate for bets behind; put it back.
            jdbc.execute("ANALYZE bets");
        }
        assertThat(statements).as("the reads were recorded").isNotEmpty();
        assertThat(scans).as("statements that scan a whole history table").isEmpty();
    }

    /** Runs each read twice (the first warms caches and per-session bookkeeping) and records the second. */
    private Map<String, List<String>> statementsPerRead(World world) throws Exception {
        Cookie session = loginAs(world.username());
        UUID table = world.tables().getFirst();
        String people = world.firstTableMembers().stream().map(UUID::toString).collect(Collectors.joining(","));
        List<String> reads = List.of(
                "/me/bets?status=ACTIVE",
                "/me/bets?status=PENDING",
                "/me/bets?status=SETTLED",
                "/me/bets?status=SETTLED&q=lebron",
                "/tables",
                "/me/chat/latest",
                "/me/invites",
                "/me/relationships",
                "/tables/" + table,
                "/tables/" + table + "/bets",
                "/chat/" + table + "/messages",
                "/tables/" + table + "/balances",
                "/tables/" + table + "/standings",
                "/profiles?ids=" + people);
        Map<String, List<String>> recorded = new LinkedHashMap<>();
        for (String read : reads) {
            String key = read.replace(table.toString(), "{table}").replaceAll("ids=.*", "ids={people}");
            mvc.perform(get(read).cookie(session)).andExpect(status().isOk());
            recorded.put(key, StatementLog.record(
                    () -> mvc.perform(get(read).cookie(session)).andExpect(status().isOk())));
        }
        return recorded;
    }

    /**
     * A player hosting {@code tables} tables, each with {@code others} members of its own, {@code history} settled
     * bets, 2 Active and 3 Pending bets the player is in, and {@code messages} chat messages.
     */
    private World world(int tables, int others, int history, int messages) {
        String run = Long.toString(ThreadLocalRandom.current().nextLong(36L * 36 * 36 * 36 * 36), 36)
                .toLowerCase(Locale.ROOT);
        UUID viewer = UUID.randomUUID();
        String username = "rc" + run + "_v";
        jdbc.update("""
                INSERT INTO users (id, username, hue, role, status)
                VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')
                """, viewer, username);
        List<UUID> tableIds = new ArrayList<>();
        List<UUID> firstMembers = new ArrayList<>();
        for (int t = 0; t < tables; t++) {
            UUID table = UUID.randomUUID();
            tableIds.add(table);
            jdbc.update("INSERT INTO tables (id, name, emoji, starting_points_cents) VALUES (?, ?, 'T', 1000000)",
                    table, "Cost " + t);
            jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'HOST')", table, viewer);
            for (int m = 0; m < others; m++) {
                UUID member = UUID.randomUUID();
                if (t == 0) firstMembers.add(member);
                jdbc.update("""
                        INSERT INTO users (id, username, hue, role, status)
                        VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')
                        """, member, "rc" + run + "_" + t + "_" + m);
                jdbc.update("INSERT INTO table_members (table_id, user_id, role) VALUES (?, ?, 'MEMBER')",
                        table, member);
            }
            jdbc.update("""
                    INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents,
                                      status, locks_at, created_at, locked_at, closed_at,
                                      settler_rule, winning_choice)
                    SELECT gen_random_uuid(), ?, ?, 'u2pick', '{}'::jsonb, 'History ' || n, '["Yes", "No"]'::jsonb, 100,
                           'SETTLED', now() - make_interval(days => n), now() - make_interval(days => n, hours => 1),
                           now() - make_interval(days => n), now() - make_interval(days => n) + interval '1 hour',
                           'anyone', 'Yes'
                    FROM generate_series(1, ?) n
                    """, table, viewer, history);
            // The host settled the table after that history, as hosts do: each member has a standing.
            UUID session = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO table_sessions (id, table_id, host_id, created_at)
                    VALUES (?, ?, ?, now() - interval '1 minute')
                    """, session, table, viewer);
            jdbc.update("""
                    INSERT INTO standings (id, table_id, user_id, host_id, session_id, reason, net_cents,
                                           top_ups_cents, created_at)
                    SELECT gen_random_uuid(), ?, m.user_id, ?, ?, 'settle', 0, 0, now() - interval '1 minute'
                    FROM table_members m WHERE m.table_id = ?
                    """, table, viewer, session, table);
            jdbc.update("""
                    WITH live AS (
                        INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents,
                                          status, locks_at, created_at, locked_at, settler_rule)
                        SELECT gen_random_uuid(), ?, ?, 'u2pick', '{}'::jsonb, 'Live ' || n, '["Yes", "No"]'::jsonb, 100,
                               CASE WHEN n <= 2 THEN 'ACTIVE' ELSE 'PENDING' END,
                               CASE WHEN n <= 2 THEN now() + interval '7 days' ELSE now() - interval '1 hour' END,
                               now() - make_interval(mins => n),
                               CASE WHEN n <= 2 THEN NULL ELSE now() - interval '1 hour' END, 'anyone'
                        FROM generate_series(1, 5) n
                        RETURNING id)
                    INSERT INTO bet_participants (bet_id, user_id) SELECT id, ? FROM live
                    """, table, viewer, viewer);
            jdbc.update("""
                    INSERT INTO chat_messages (id, table_id, kind, author_id, text)
                    SELECT gen_random_uuid(), ?, 'text', ?, 'Message ' || n FROM generate_series(1, ?) n
                    """, table, viewer, messages);
        }
        return new World(viewer, username, tableIds, firstMembers);
    }

    /** History at the caps: 100 tables of 300 settled bets, about 30,000. Only ever inside a rolled-back transaction. */
    private void seedCapHistory(UUID proposer) {
        jdbc.update("""
                WITH cap AS (
                    INSERT INTO tables (id, name, emoji, starting_points_cents)
                    SELECT gen_random_uuid(), 'Cap ' || t, 'T', 1000000
                    FROM generate_series(1, 100) t
                    RETURNING id)
                INSERT INTO bets (id, table_id, proposer_id, mode, config, question, choices, wager_cents,
                                  status, locks_at, created_at, locked_at, closed_at, settler_rule,
                                  winning_choice)
                SELECT gen_random_uuid(), cap.id, ?, 'u2pick', '{}'::jsonb, 'Cap ' || n, '["Yes", "No"]'::jsonb, 100,
                       'SETTLED', now() - make_interval(days => n), now() - make_interval(days => n, hours => 1),
                       now() - make_interval(days => n), now() - make_interval(days => n) + interval '1 hour',
                       'anyone', 'Yes'
                FROM cap, generate_series(1, 300) n
                """, proposer);
    }

    private static boolean isRead(String sql) {
        String start = sql.stripLeading().toUpperCase(Locale.ROOT);
        return (start.startsWith("SELECT") || start.startsWith("WITH")) && !start.contains(" FOR UPDATE")
                && !start.contains(" FOR SHARE");
    }

    /**
     * The statement's generic plan, as JSON. It's prepared server-side (JDBC would otherwise send its {@code $n} as
     * parameters of the EXPLAIN itself), then explained with every parameter null.
     */
    private String genericPlan(String sql) {
        int parameters = parameterCount(sql);
        jdbc.execute("PREPARE read_cost AS " + numbered(sql));
        try {
            String nulls = parameters == 0 ? "" : "(" + String.join(", ", java.util.Collections.nCopies(parameters,
                    "NULL")) + ")";
            return jdbc.queryForObject("EXPLAIN (FORMAT JSON) EXECUTE read_cost" + nulls, String.class);
        } finally {
            jdbc.execute("DEALLOCATE read_cost");
        }
    }

    private static int parameterCount(String sql) {
        return (int) java.util.regex.Pattern.compile("\\$\\d+").matcher(numbered(sql)).results()
                .map(match -> match.group()).distinct().count();
    }

    /** JDBC's {@code ?} placeholders as PostgreSQL's {@code $1, $2, …}, skipping quoted text and comments. */
    static String numbered(String sql) {
        StringBuilder out = new StringBuilder();
        int next = 1;
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            int end;
            if (c == '\'') {
                end = sql.indexOf('\'', i + 1) + 1;
            } else if (sql.startsWith("--", i)) {
                end = sql.indexOf('\n', i);
            } else if (sql.startsWith("/*", i)) {
                end = sql.indexOf("*/", i) + 2;
            } else if (sql.startsWith("??", i)) {
                out.append('?');
                i += 2;
                continue;
            } else if (c == '?') {
                out.append('$').append(next++);
                i++;
                continue;
            } else {
                out.append(c);
                i++;
                continue;
            }
            if (end <= i) end = sql.length();
            out.append(sql, i, end);
            i = end;
        }
        return out.toString();
    }

    private static void seqScans(JsonNode node, String sql, List<String> scans) {
        if (node.isArray()) {
            node.forEach(child -> seqScans(child, sql, scans));
            return;
        }
        if (node.has("Plan")) seqScans(node.get("Plan"), sql, scans);
        if ("Seq Scan".equals(node.path("Node Type").asText())
                && HISTORY_TABLES.contains(node.path("Relation Name").asText())) {
            scans.add(node.path("Relation Name").asText() + ": " + sql.strip().replaceAll("\\s+", " "));
        }
        node.path("Plans").forEach(child -> seqScans(child, sql, scans));
    }

    private static String listing(List<String> statements) {
        return statements.stream().map(sql -> "  " + sql.strip().replaceAll("\\s+", " "))
                .collect(Collectors.joining("\n"));
    }

}
