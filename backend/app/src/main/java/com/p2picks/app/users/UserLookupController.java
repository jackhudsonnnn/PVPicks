package com.p2picks.app.users;

import static com.p2picks.app.common.ApiErrors.error;
import static com.p2picks.app.common.ApiErrors.unauthorized;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UserLookupController {
    private final JdbcTemplate jdbc;

    UserLookupController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Most profiles one {@code GET /profiles} resolves: about a screen's worth of people (Home shows about 50). With
     * its 120-a-minute limit (RateLimits) an account can resolve at most 6,000 a minute, however it batches.
     */
    static final int MAX_IDS = 50;

    @GetMapping("/users/{userId}")
    ResponseEntity<?> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
        List<Object> found = lookup(jwt, List.of(userId));
        if (found == null) return unauthorized();
        if (found.isEmpty()) return error(404, "not_found", "User not found.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(found.getFirst());
    }

    /**
     * Several profiles in one request, by the same rule as {@code GET /users/{id}}: ids the caller may not see, or
     * that don't exist, are left out, exactly as they'd be a 404 one at a time. Lets a screen of people load in one
     * round trip instead of one per person (docs/site/performance.md).
     */
    @GetMapping("/profiles")
    ResponseEntity<?> getMany(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String ids) {
        if (ids == null || ids.isBlank()) return error(400, "bad_request", "ids is required.");
        Set<UUID> wanted = new LinkedHashSet<>();
        try {
            for (String id : ids.split(",", -1)) wanted.add(UUID.fromString(id.strip()));
        } catch (IllegalArgumentException invalid) {
            return error(400, "bad_request", "ids must be user ids separated by commas.");
        }
        if (wanted.size() > MAX_IDS) return error(400, "bad_request", "At most " + MAX_IDS + " ids at a time.");
        List<Object> found = lookup(jwt, List.copyOf(wanted));
        if (found == null) return unauthorized();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("items", found));
    }

    /**
     * The visible identities among {@code ids} (a User, or a DeletedUser placeholder), or null when the caller's
     * session isn't valid. The one place the visibility rule lives; see the API spec for {@code getVisibleUser}.
     * Each check is inline so the expensive ones (historical chat) only run for deleted accounts.
     */
    private List<Object> lookup(Jwt jwt, List<UUID> ids) {
        List<Lookup> rows = jdbc.query("""
                WITH viewer AS MATERIALIZED (
                    SELECT u.id FROM auth_sessions session JOIN users u ON u.id = session.user_id
                    WHERE session.id = ? AND u.id = ? AND session.revoked_at IS NULL
                      AND session.expires_at > now() AND u.status = 'ACTIVE'
                ), accessible_tables AS MATERIALIZED (
                    SELECT t.id, t.archived_at
                    FROM viewer JOIN table_members m ON m.user_id = viewer.id
                    JOIN tables t ON t.id = m.table_id AND t.archived_at IS NULL
                    UNION ALL
                    SELECT t.id, t.archived_at
                    FROM viewer JOIN table_archive_members m ON m.user_id = viewer.id
                    JOIN tables t ON t.id = m.table_id AND t.archived_at IS NOT NULL
                        AND t.archived_at + interval '2160 hours' > now()
                )
                SELECT found.id, found.username, found.hue, found.status
                FROM viewer
                LEFT JOIN LATERAL (
                    -- Players only: an admin's id answers like an unknown one.
                    SELECT u.id, u.username::text AS username, u.hue, u.status
                    FROM users u
                    CROSS JOIN LATERAL (
                        SELECT
                          EXISTS (SELECT 1 FROM accessible_tables t JOIN table_members m ON m.table_id = t.id
                                  WHERE m.user_id = u.id AND t.archived_at IS NULL) AS shared_current,
                          EXISTS (SELECT 1 FROM settlement_lines line
                                  WHERE (line.payer_id = viewer.id AND line.payee_id = u.id)
                                     OR (line.payee_id = viewer.id AND line.payer_id = u.id)) AS receipt
                    ) context
                    WHERE u.id = ANY (?::uuid[]) AND u.role = 'PLAYER' AND (
                        (u.status = 'DELETED' AND (context.shared_current OR context.receipt
                            OR EXISTS (SELECT 1 FROM accessible_tables t
                                       JOIN table_archive_members m ON m.table_id = t.id
                                       WHERE m.user_id = u.id AND t.archived_at IS NOT NULL)
                            -- Chat at an accessible table that names them. Each check starts from the person
                            -- (by index), so its cost is their own history, not every message at the viewer's
                            -- tables: a batch of 50 can't turn into 50 scans of a hundred tables' chat.
                            OR EXISTS (SELECT 1 FROM chat_messages m JOIN accessible_tables t ON t.id = m.table_id
                                       WHERE m.author_id = u.id AND m.kind = 'bet')
                            OR EXISTS (SELECT 1 FROM chat_messages m JOIN accessible_tables t ON t.id = m.table_id
                                       WHERE m.system_subject_id = u.id AND m.kind = 'system')
                            OR EXISTS (SELECT 1 FROM settlements s
                                       JOIN chat_messages m ON m.settlement_id = s.id AND m.kind = 'settlement'
                                       JOIN accessible_tables t ON t.id = m.table_id
                                       WHERE s.host_id = u.id)
                            OR EXISTS (SELECT 1 FROM settlement_lines line
                                       JOIN chat_messages m ON m.settlement_id = line.settlement_id
                                           AND m.kind = 'settlement'
                                       JOIN accessible_tables t ON t.id = m.table_id
                                       WHERE line.payer_id = u.id OR line.payee_id = u.id)))
                        OR (u.status <> 'DELETED' AND (
                            u.id = viewer.id OR context.shared_current OR context.receipt
                            OR EXISTS (SELECT 1 FROM blocks b WHERE b.blocker_id = viewer.id AND b.blocked_id = u.id)
                            OR NOT EXISTS (SELECT 1 FROM blocks b
                                           WHERE b.blocker_id = u.id AND b.blocked_id = viewer.id)))
                    )
                ) found ON true
                """, (rs, row) -> new Lookup(rs.getObject("id", UUID.class),
                        rs.getString("username"), rs.getObject("hue", Integer.class), rs.getString("status")),
                UUID.fromString(jwt.getId()), UUID.fromString(jwt.getSubject()), ids.toArray(UUID[]::new));
        if (rows.isEmpty()) return null;
        List<Object> found = new ArrayList<>();
        for (Lookup row : rows) {
            if (row.id() == null) continue;
            found.add("DELETED".equals(row.status())
                    ? new DeletedUser(row.id(), "Deleted user", true)
                    : new User(row.id(), row.username(), row.hue()));
        }
        return found;
    }

    private record Lookup(UUID id, String username, Integer hue, String status) {}
    private record User(UUID id, String username, int hue) {}
    private record DeletedUser(UUID id, String displayName, boolean deleted) {}
}
