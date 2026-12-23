package com.p2picks.app.suggestions;

import com.p2picks.app.common.ApiErrors;
import com.p2picks.app.common.PageCursor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * How For you is doing, for the admin's Bet log tab (suggested bets, "Measuring it"; owner, 2026-12-22): over the last
 * {@link #DAYS} New York days, overall by day and per table (busiest first, {@link #PAGE} a page). A ticket counts as
 * seen once it was on screen {@link Learner#COUNTS_MS}; scrolls to send is the median position of each feed
 * session's first send, the headline number (lower is better). Counts only, no names but the table's.
 * {@code /admin/**} is admin-only (SessionSecurity).
 */
@RestController
class SuggestionMetricsController {
    static final int DAYS = 14;
    static final int PAGE = 50;

    record Totals(long sessions, long seen, long sends, Double sendRate, Double scrollsToSend,
                  Double sessionsWithSend, long thumbsUp, long thumbsDown, Double votesPerSend) {}

    record Day(String day, Totals totals, Map<String, Long> sendsByMode) {}

    record TableRow(UUID tableId, String name, Totals totals) {}

    private final JdbcTemplate jdbc;

    SuggestionMetricsController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every served ticket in the window with its day, table, session, whether it was seen or sent, and its thumbs. */
    private static final String SERVED = """
            WITH served AS (
                SELECT s.table_id, s.feed_session, s.mode, s."position",
                       (s.served_at AT TIME ZONE 'America/New_York')::date AS day,
                       s.seen_ms >= %d AS seen, b.id AS bet_id,
                       (SELECT count(*) FILTER (WHERE v.vote = 1) FROM bet_votes v WHERE v.bet_id = b.id) AS up,
                       (SELECT count(*) FILTER (WHERE v.vote = -1) FROM bet_votes v WHERE v.bet_id = b.id) AS down
                FROM suggestions s LEFT JOIN bets b ON b.suggestion_id = s.id
                WHERE s.served_at >= (((now() AT TIME ZONE 'America/New_York')::date - %d)::timestamp
                      AT TIME ZONE 'America/New_York')
            ), sessions AS (
                SELECT table_id, feed_session, min(day) AS day,
                       min("position") FILTER (WHERE bet_id IS NOT NULL) AS first_send
                FROM served GROUP BY table_id, feed_session
            )
            """.formatted(Learner.COUNTS_MS, DAYS - 1);

    /** The totals' columns over {@code served} and {@code sessions} rows joined by {@code key}. */
    private static final String TOTALS = """
            (SELECT count(*) FROM sessions x WHERE %1$s) AS sessions,
            count(*) FILTER (WHERE s.seen) AS seen,
            count(s.bet_id) AS sends,
            (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY x.first_send) FROM sessions x
             WHERE %1$s AND x.first_send IS NOT NULL) AS scrolls,
            (SELECT count(*) FILTER (WHERE x.first_send IS NOT NULL) FROM sessions x WHERE %1$s) AS sessions_sent,
            coalesce(sum(s.up), 0) AS up, coalesce(sum(s.down), 0) AS down
            """;

    @GetMapping("/admin/suggestions/metrics")
    ResponseEntity<?> metrics(@RequestParam(required = false) String cursor) {
        Long beforeSessions = null;
        UUID beforeId = null;
        try {
            if (cursor != null) {
                List<String> parts = PageCursor.decode(cursor, 2);
                beforeSessions = Long.parseLong(parts.get(0));
                beforeId = UUID.fromString(parts.get(1));
            }
        } catch (IllegalArgumentException invalid) {
            return ApiErrors.badCursor();
        }
        Map<String, Day> days = new LinkedHashMap<>();
        jdbc.query(SERVED + "SELECT s.day::text AS day, " + TOTALS.formatted("x.day = s.day")
                + " FROM served s GROUP BY s.day ORDER BY s.day DESC", rs -> {
                    String day = rs.getString("day");
                    days.put(day, new Day(day, totals(rs), new LinkedHashMap<>()));
                });
        jdbc.query(SERVED + """
                SELECT day::text AS day, mode, count(*) AS sends FROM served WHERE bet_id IS NOT NULL
                GROUP BY day, mode ORDER BY day DESC, sends DESC, mode
                """, rs -> {
                    Day day = days.get(rs.getString("day"));
                    if (day != null) day.sendsByMode().put(rs.getString("mode"), rs.getLong("sends"));
                });
        Totals overall = jdbc.query(SERVED + "SELECT " + TOTALS.formatted("true") + " FROM served s", rs -> {
            rs.next();
            return totals(rs);
        });
        List<TableRow> tables = new ArrayList<>(jdbc.query(SERVED + """
                , per_table AS (
                    SELECT s.table_id, %s FROM served s GROUP BY s.table_id
                )
                SELECT p.*, t.name FROM per_table p JOIN tables t ON t.id = p.table_id
                WHERE (?::bigint IS NULL OR (p.sessions, p.table_id) < (?::bigint, ?::uuid))
                ORDER BY p.sessions DESC, p.table_id DESC LIMIT ?
                """.formatted(TOTALS.formatted("x.table_id = s.table_id")),
                (rs, row) -> new TableRow(rs.getObject("table_id", UUID.class), rs.getString("name"), totals(rs)),
                beforeSessions, beforeSessions, beforeId, PAGE + 1));
        String next = null;
        if (tables.size() > PAGE) {
            tables = new ArrayList<>(tables.subList(0, PAGE));
            TableRow last = tables.getLast();
            next = PageCursor.encode(Long.toString(last.totals().sessions()), last.tableId());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("days", DAYS);
        body.put("overall", overall);
        body.put("byDay", List.copyOf(days.values()));
        body.put("tables", tables);
        body.put("nextCursor", next);
        return ResponseEntity.ok(body);
    }

    private static Totals totals(java.sql.ResultSet rs) throws java.sql.SQLException {
        long sessions = rs.getLong("sessions");
        long seen = rs.getLong("seen");
        long sends = rs.getLong("sends");
        long up = rs.getLong("up");
        long down = rs.getLong("down");
        Object scrolls = rs.getObject("scrolls");
        return new Totals(sessions, seen, sends, seen == 0 ? null : (double) sends / seen,
                scrolls == null ? null : ((Number) scrolls).doubleValue(),
                sessions == 0 ? null : (double) rs.getLong("sessions_sent") / sessions, up, down,
                sends == 0 ? null : (double) (up + down) / sends);
    }
}
