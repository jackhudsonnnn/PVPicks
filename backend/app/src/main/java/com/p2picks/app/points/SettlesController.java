package com.p2picks.app.points;

import static com.p2picks.app.common.ApiErrors.error;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Past settles at a table (owner decision, 2026-12-23): every Settle table, newest first, as the standings card showed
 * it, and the tickets each one covered. Everyone at the table sees them, as everyone saw the card. Also whether the
 * viewer can settle now, so the host's button is off with the reason when nothing has moved.
 */
@RestController
class SettlesController {
    static final int PAGE = 20;

    record Line(UUID userId, long netCents, long topUpsCents,
                @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                String departed) {}

    record Settle(UUID id, UUID hostId, OffsetDateTime createdAt, List<Line> standings) {}

    record SettlePage(List<Settle> items, String nextCursor, boolean viewerCanSettle, String settleNote) {}

    record Result(UUID userId, long deltaCents) {}

    record Ticket(UUID betId, String mode, String question, String status, String winningChoice,
                  OffsetDateTime recordedAt, List<Result> results) {}

    record TicketPage(List<Ticket> items, String nextCursor) {}

    private record Cursor(OffsetDateTime at, UUID id) {}

    private static final TypeReference<List<Line>> LINES = new TypeReference<>() {};
    private static final TypeReference<List<Result>> RESULTS = new TypeReference<>() {};
    private static final String STALE = "That page link is out of date. Refresh and try again.";

    private final JdbcTemplate jdbc;
    private final Standings standings;
    private final ObjectMapper json;

    SettlesController(JdbcTemplate jdbc, Standings standings, ObjectMapper json) {
        this.jdbc = jdbc;
        this.standings = standings;
        this.json = json;
    }

    /**
     * Settles newest first, 20 a page: each with the session's standings, then the Left and Removed ones recorded
     * since the previous settle, so each adds up to zero like its card. {@code viewerCanSettle}: the viewer hosts and
     * there's something to record; {@code settleNote} says why not when they host.
     */
    @GetMapping("/tables/{tableId}/settles")
    ResponseEntity<?> settles(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestParam(required = false) String cursor) {
        String role = role(tableId, UUID.fromString(jwt.getSubject()));
        if (role == null) return error(404, "not_found", "Table not found.");
        Cursor after = parse(cursor);
        if (cursor != null && after == null) return error(400, "bad_request", STALE);
        List<Settle> rows = jdbc.query("""
                SELECT ts.id, ts.host_id, ts.created_at,
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('userId', st.user_id,
                                     'netCents', st.net_cents, 'topUpsCents', st.top_ups_cents,
                                     'departed', CASE WHEN st.session_id IS NULL THEN st.reason END)
                                     ORDER BY st.session_id IS NULL, st.net_cents DESC, st.user_id, st.created_at)
                                 FROM standings st
                                 WHERE st.session_id = ts.id
                                    OR st.session_id IS NULL AND st.table_id = ts.table_id
                                       AND st.reason IN ('left', 'removed') AND st.created_at <= ts.created_at
                                       AND st.created_at > COALESCE(
                                           (SELECT max(prev.created_at) FROM table_sessions prev
                                            WHERE prev.table_id = ts.table_id AND prev.created_at < ts.created_at),
                                           '-infinity'::timestamptz)),
                                '[]'::jsonb)::text AS lines
                FROM table_sessions ts
                WHERE ts.table_id = ?
                  AND (?::timestamptz IS NULL OR (ts.created_at, ts.id) < (?::timestamptz, ?::uuid))
                ORDER BY ts.created_at DESC, ts.id DESC LIMIT ?
                """, (rs, row) -> new Settle(rs.getObject("id", UUID.class), rs.getObject("host_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class), read(rs.getString("lines"), LINES)),
                tableId, at(after), at(after), id(after), PAGE + 1);
        boolean more = rows.size() > PAGE;
        List<Settle> items = more ? List.copyOf(rows.subList(0, PAGE)) : List.copyOf(rows);
        String next = more ? encode(items.getLast().createdAt(), items.getLast().id()) : null;
        boolean hosts = "HOST".equals(role);
        boolean canSettle = hosts && standings.anythingToSettle(tableId);
        String note = hosts && !canSettle ? Standings.NOTHING_TO_SETTLE : null;
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(new SettlePage(items, next, canSettle, note));
    }

    /**
     * The tickets a settle covered, newest first, 20 a page: each bet whose points were recorded after the previous
     * settle and up to this one, with each player's result in that period (4fun bets and washes record none). A
     * result the host changed later lands in the next settle, as it does in the standings.
     */
    @GetMapping("/tables/{tableId}/settles/{settleId}/tickets")
    ResponseEntity<?> tickets(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @PathVariable UUID settleId, @RequestParam(required = false) String cursor) {
        if (role(tableId, UUID.fromString(jwt.getSubject())) == null) {
            return error(404, "not_found", "Table not found.");
        }
        Integer found = jdbc.queryForObject("SELECT count(*) FROM table_sessions WHERE id = ? AND table_id = ?",
                Integer.class, settleId, tableId);
        if (found == null || found == 0) return error(404, "not_found", "Settle not found.");
        Cursor after = parse(cursor);
        if (cursor != null && after == null) return error(400, "bad_request", STALE);
        List<Ticket> rows = jdbc.query("""
                WITH period AS (
                    SELECT ts.table_id, ts.created_at AS until,
                           COALESCE((SELECT max(prev.created_at) FROM table_sessions prev
                                     WHERE prev.table_id = ts.table_id AND prev.created_at < ts.created_at),
                                    '-infinity'::timestamptz) AS since
                    FROM table_sessions ts WHERE ts.id = ?
                ), each AS (
                    SELECT e.bet_id, e.user_id, sum(e.delta_cents) AS delta, max(e.created_at) AS at
                    FROM ledger_entries e JOIN period p ON e.table_id = p.table_id
                    WHERE e.created_at > p.since AND e.created_at <= p.until
                    GROUP BY e.bet_id, e.user_id
                ), tickets AS (
                    SELECT bet_id, max(at) AS at,
                           jsonb_agg(jsonb_build_object('userId', user_id, 'deltaCents', delta)
                                     ORDER BY delta DESC, user_id) FILTER (WHERE delta <> 0) AS results
                    FROM each GROUP BY bet_id
                )
                SELECT b.id, b.mode, b.question, b.status, b.winning_choice, t.at,
                       COALESCE(t.results, '[]'::jsonb)::text AS results
                FROM tickets t JOIN bets b ON b.id = t.bet_id
                WHERE (?::timestamptz IS NULL OR (t.at, b.id) < (?::timestamptz, ?::uuid))
                ORDER BY t.at DESC, b.id DESC LIMIT ?
                """, (rs, row) -> new Ticket(rs.getObject("id", UUID.class), rs.getString("mode"),
                        rs.getString("question"), rs.getString("status"), rs.getString("winning_choice"),
                        rs.getObject("at", OffsetDateTime.class), read(rs.getString("results"), RESULTS)),
                settleId, at(after), at(after), id(after), PAGE + 1);
        boolean more = rows.size() > PAGE;
        List<Ticket> items = more ? List.copyOf(rows.subList(0, PAGE)) : List.copyOf(rows);
        String next = more ? encode(items.getLast().recordedAt(), items.getLast().betId()) : null;
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(new TicketPage(items, next));
    }

    /** The viewer's role at a current, non-archived table, or null. */
    private String role(UUID tableId, UUID viewer) {
        List<String> roles = jdbc.query("""
                SELECT m.role FROM table_members m JOIN tables t ON t.id = m.table_id AND t.archived_at IS NULL
                WHERE m.table_id = ? AND m.user_id = ?
                """, (rs, row) -> rs.getString("role"), tableId, viewer);
        return roles.isEmpty() ? null : roles.getFirst();
    }

    private <T> T read(String text, TypeReference<T> type) {
        try {
            return json.readValue(text, type);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("Unreadable settle row", exception);
        }
    }

    private static Cursor parse(String cursor) {
        if (cursor == null) return null;
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
            if (parts.length != 2) return null;
            return new Cursor(OffsetDateTime.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static String encode(OffsetDateTime at, UUID id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((at + "|" + id).getBytes(StandardCharsets.UTF_8));
    }

    private static OffsetDateTime at(Cursor cursor) {
        return cursor == null ? null : cursor.at();
    }

    private static UUID id(Cursor cursor) {
        return cursor == null ? null : cursor.id();
    }
}
