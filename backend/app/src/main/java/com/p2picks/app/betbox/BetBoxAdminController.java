package com.p2picks.app.betbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.common.AdminAuditLog;
import com.p2picks.app.common.ApiErrors;
import com.p2picks.app.common.PageCursor;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The bet entry log for admins: every typed bet with its result and what the player did next, 50 a page, newest
 * first, with no names. Admins mark rows good or wrong and export them to the eval format. Every page read and every
 * export is recorded in the admin audit log, like reads of a player's chat.
 */
@RestController
class BetBoxAdminController {
    static final int PAGE = 50;
    /** The most rows one export holds: the newest marked ones. */
    static final int EXPORT_MAX = 1000;

    record Entry(UUID id, String message, JsonNode hints, String landing, String mode, JsonNode result,
                 String nextStep, String verdict, Instant at) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AdminAuditLog auditLog;

    BetBoxAdminController(JdbcTemplate jdbc, ObjectMapper json, AdminAuditLog auditLog) {
        this.jdbc = jdbc;
        this.json = json;
        this.auditLog = auditLog;
    }

    @GetMapping("/admin/bet-box")
    ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String cursor,
            @RequestParam(required = false) String verdict) {
        if (verdict != null && !Set.of("good", "wrong", "unmarked").contains(verdict)) {
            return ApiErrors.error(400, "bad_request", "verdict is good, wrong or unmarked.");
        }
        Timestamp before = null;
        UUID beforeId = null;
        try {
            if (cursor != null) {
                List<String> parts = PageCursor.decode(cursor, 2);
                before = Timestamp.from(OffsetDateTime.parse(parts.get(0)).toInstant());
                beforeId = UUID.fromString(parts.get(1));
            }
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            return ApiErrors.badCursor();
        }
        List<Entry> items = new ArrayList<>(jdbc.query("""
                SELECT id, message, hints::text, landing, mode, result::text, next_step, verdict, created_at
                FROM bet_box_entries
                WHERE (?::text IS NULL OR (? = 'unmarked' AND verdict IS NULL) OR verdict = ?)
                  AND (?::timestamptz IS NULL OR (created_at, id) < (?::timestamptz, ?::uuid))
                ORDER BY created_at DESC, id DESC LIMIT ?
                """, (rs, row) -> new Entry(rs.getObject("id", UUID.class), rs.getString("message"),
                        tree(rs.getString("hints")), rs.getString("landing"), rs.getString("mode"),
                        tree(rs.getString("result")), rs.getString("next_step"), rs.getString("verdict"),
                        rs.getTimestamp("created_at").toInstant()),
                verdict, verdict, verdict, before, before, beforeId, PAGE + 1));
        String next = null;
        if (items.size() > PAGE) {
            items = new ArrayList<>(items.subList(0, PAGE));
            Entry last = items.getLast();
            next = PageCursor.encode(last.at().toString(), last.id());
        }
        auditLog.record(jwt, AdminAuditLog.Action.VIEW_BET_BOX, null, verdict);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("nextCursor", next);
        return ResponseEntity.ok(body);
    }

    @PutMapping("/admin/bet-box/{entryId}/verdict")
    ResponseEntity<?> mark(@PathVariable UUID entryId, @RequestBody JsonNode input) {
        JsonNode verdict = input.path("verdict");
        if (!(verdict.isNull() || (verdict.isTextual() && Set.of("good", "wrong").contains(verdict.textValue())))) {
            return ApiErrors.error(400, "bad_request", "verdict is good, wrong or null.");
        }
        int updated = jdbc.update("UPDATE bet_box_entries SET verdict = ? WHERE id = ?",
                verdict.isNull() ? null : verdict.textValue(), entryId);
        if (updated == 0) return ApiErrors.error(404, "not_found", "That typed bet isn't in the log anymore.");
        return ResponseEntity.noContent().build();
    }

    /**
     * Marked rows in the prototype's eval format ({@code prototypes/nl-mode-config/evals}): a good row expects what it
     * got; a wrong row carries what it got and an empty {@code expect} to fill in by hand.
     */
    @GetMapping("/admin/bet-box/export")
    ResponseEntity<?> export(@AuthenticationPrincipal Jwt jwt) {
        ArrayNode cases = json.createArrayNode();
        jdbc.query("""
                SELECT id, message, hints::text, landing, result::text, verdict FROM bet_box_entries
                WHERE verdict IS NOT NULL ORDER BY created_at DESC, id DESC LIMIT ?
                """, rs -> {
                    ObjectNode row = cases.addObject();
                    row.put("id", "log-" + rs.getString("id").substring(0, 8));
                    row.put("message", rs.getString("message"));
                    JsonNode hints = tree(rs.getString("hints"));
                    if (hints.size() > 0) row.set("hints", hints);
                    ObjectNode got = json.createObjectNode();
                    got.put("landing", rs.getString("landing"));
                    JsonNode fill = tree(rs.getString("result")).path("fill");
                    if (fill.hasNonNull("seed")) got.set("proposal", fill.get("seed"));
                    if ("good".equals(rs.getString("verdict"))) {
                        row.set("expect", got);
                    } else {
                        row.putObject("expect");
                        row.set("got", got);
                    }
                }, EXPORT_MAX);
        auditLog.record(jwt, AdminAuditLog.Action.EXPORT_BET_BOX, null, cases.size() + " rows");
        return ResponseEntity.ok(cases);
    }

    private JsonNode tree(String text) {
        try {
            return text == null ? json.createObjectNode() : json.readTree(text);
        } catch (com.fasterxml.jackson.core.JsonProcessingException unreadable) {
            return json.createObjectNode();
        }
    }
}
