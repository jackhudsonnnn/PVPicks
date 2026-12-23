package com.p2picks.app.points;

import static com.p2picks.app.common.ApiErrors.error;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.RetryKey;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Starting points at a table (domain rules, "Starting points"): the host's tools and the standings reads. */
@RestController
class PointsController {
    /** Standings per page. */
    static final int PAGE = 20;

    record StandingLine(UUID userId, long netCents, long topUpsCents) {}

    record Session(UUID id, UUID tableId, UUID hostId, OffsetDateTime createdAt, List<StandingLine> standings) {}

    record Standing(UUID id, UUID userId, UUID hostId, String reason, long netCents, long topUpsCents,
                    OffsetDateTime createdAt, boolean settled) {}

    record Page(List<Standing> items, String nextCursor) {}

    record SettledBody(@JsonProperty(required = true) Boolean settled) {}

    record StartBody(@JsonProperty(required = true) Integer startingPointsCents) {}

    private final PointsHostService host;
    private final JdbcTemplate jdbc;

    PointsController(PointsHostService host, JdbcTemplate jdbc) {
        this.host = host;
        this.jdbc = jdbc;
    }

    @PostMapping("/tables/{tableId}/settle-points")
    ResponseEntity<?> settle(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @RetryKey String key) {
        var result = host.settleTable(jwt, tableId, key);
        Session session = session(result.sessionId());
        if (session == null) return error(404, "not_found", "Table not found.");
        return ResponseEntity.status(201).body(session);
    }

    @PostMapping("/tables/{tableId}/members/{userId}/top-up")
    ResponseEntity<?> topUp(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId, @PathVariable UUID userId,
            @RetryKey String key) {
        var result = host.topUp(jwt, tableId, userId, key);
        return ResponseEntity.ok().body(Map.of("amountCents", result.amountCents()));
    }

    @PutMapping("/standings/{standingId}/settled")
    ResponseEntity<?> settled(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID standingId, @RetryKey String key,
            @RequestBody JsonNode input) {
        SettledBody body = JsonBodies.read(input, SettledBody.class);
        host.setSettled(jwt, standingId, body.settled(), key);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/tables/{tableId}/starting-points")
    ResponseEntity<?> startingPoints(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key, @RequestBody JsonNode input) {
        Integer cents = JsonBodies.read(input, StartBody.class).startingPointsCents();
        if (!StartingPoints.valid(cents)) return error(400, "bad_request", StartingPoints.MESSAGE);
        host.setStartingPoints(jwt, tableId, cents, key);
        return ResponseEntity.noContent().build();
    }

    /**
     * Standings at the table, newest first: your own, and those recorded with you as the host (the hub they're
     * against). {@code open=true}: only those still for you to tick, leaving out even results and your own.
     * {@code mine=true}: only your own. A Settled tick is between that host and that player, so nobody else sees it
     * (fairness audit, 2026-12-22).
     */
    @GetMapping("/tables/{tableId}/standings")
    ResponseEntity<?> standings(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false, defaultValue = "false") boolean open,
            @RequestParam(required = false, defaultValue = "false") boolean mine) {
        UUID viewer = UUID.fromString(jwt.getSubject());
        List<String> roles = jdbc.query("""
                SELECT m.role FROM table_members m JOIN tables t ON t.id = m.table_id AND t.archived_at IS NULL
                WHERE m.table_id = ? AND m.user_id = ?
                """, (rs, row) -> rs.getString("role"), tableId, viewer);
        if (roles.isEmpty()) return error(404, "not_found", "Table not found.");
        OffsetDateTime before = null;
        UUID beforeId = null;
        if (cursor != null) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
                        .split("\\|");
                if (parts.length != 2) throw new IllegalArgumentException("Invalid cursor");
                before = OffsetDateTime.parse(parts[0]);
                beforeId = UUID.fromString(parts[1]);
            } catch (RuntimeException invalid) {
                return error(400, "bad_request", "That page link is out of date. Refresh and try again.");
            }
        }
        List<Standing> rows = jdbc.query("""
                SELECT id, user_id, host_id, reason, net_cents, top_ups_cents, created_at, settled_at IS NOT NULL AS settled
                FROM standings
                WHERE table_id = ?
                  AND (user_id = ? OR host_id = ?)
                  AND (NOT ? OR (host_id = ? AND settled_at IS NULL AND net_cents <> 0 AND user_id <> host_id))
                  AND (NOT ? OR user_id = ?)
                  AND (?::timestamptz IS NULL OR (created_at, id) < (?::timestamptz, ?::uuid))
                ORDER BY created_at DESC, id DESC LIMIT ?
                """, (rs, row) -> new Standing(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getObject("host_id", UUID.class), rs.getString("reason"), rs.getLong("net_cents"),
                        rs.getLong("top_ups_cents"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getBoolean("settled")),
                tableId, viewer, viewer, open, viewer, mine, viewer, before, before, beforeId, PAGE + 1);
        boolean more = rows.size() > PAGE;
        List<Standing> items = more ? List.copyOf(rows.subList(0, PAGE)) : List.copyOf(rows);
        String next = null;
        if (more) {
            Standing last = items.getLast();
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (last.createdAt() + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
        }
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(new Page(items, next));
    }

    private Session session(UUID sessionId) {
        List<StandingLine> lines = new ArrayList<>();
        Object[] head = new Object[3];
        jdbc.query("""
                SELECT ts.table_id, ts.host_id, ts.created_at, s.user_id, s.net_cents, s.top_ups_cents
                FROM table_sessions ts JOIN standings s ON s.session_id = ts.id
                WHERE ts.id = ? ORDER BY s.net_cents DESC, s.user_id
                """, rs -> {
                    head[0] = rs.getObject("table_id", UUID.class);
                    head[1] = rs.getObject("host_id", UUID.class);
                    head[2] = rs.getObject("created_at", OffsetDateTime.class);
                    lines.add(new StandingLine(rs.getObject("user_id", UUID.class), rs.getLong("net_cents"),
                            rs.getLong("top_ups_cents")));
                }, sessionId);
        if (head[0] == null) return null;
        return new Session(sessionId, (UUID) head[0], (UUID) head[1], (OffsetDateTime) head[2], List.copyOf(lines));
    }
}
