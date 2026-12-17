package com.p2picks.app.accounts;

import com.p2picks.app.common.PageCursor;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The admin's list of player accounts. Players create their own accounts with Google sign-in; the admin only sees,
 * moderates and deletes them.
 */
@Service
class AdminPlayers {
    /** The admin's player list pages this many at a time. */
    static final int PAGE = 50;

    record Page(List<Player> items, String nextCursor) {}

    record Player(UUID id, String username, Integer hue, String status, OffsetDateTime lastSignInAt,
                  OffsetDateTime createdAt, int strikes, int openReports) {}

    private final JdbcTemplate jdbc;

    AdminPlayers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Players, newest first, {@link #PAGE} at a time, with their last sign-in, their strikes and open reports
     * against them. No emails: a player's email shows only in their audit, which is logged. {@code search} keeps only usernames starting with it. Throws
     * IllegalArgumentException on a bad cursor.
     */
    Page players(String cursor, String search) {
        String prefix = search == null || search.isBlank() ? null
                : search.trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("_", "\\_")
                        .replace("%", "\\%") + "%";
        OffsetDateTime before = null;
        UUID beforeId = null;
        if (cursor != null) {
            List<String> parts = PageCursor.decode(cursor, 2);
            before = OffsetDateTime.parse(parts.get(0));
            beforeId = UUID.fromString(parts.get(1));
        }
        List<Player> rows = jdbc.query("""
                SELECT u.id, u.username::text AS username, u.hue, u.status, u.created_at,
                       (SELECT max(s.created_at) FROM auth_sessions s WHERE s.user_id = u.id) AS last_sign_in,
                       COALESCE((SELECT f.strike_count FROM admin_user_flags f WHERE f.user_id = u.id), 0) AS strikes,
                       (SELECT count(*) FROM reports r WHERE r.target_id = u.id AND r.status = 'OPEN') AS open_reports
                FROM users u WHERE u.role = 'PLAYER' AND u.status <> 'DELETED'
                  AND (?::text IS NULL OR u.username::text LIKE ?)
                  AND (?::timestamptz IS NULL OR (u.created_at, u.id) < (?::timestamptz, ?::uuid))
                ORDER BY u.created_at DESC, u.id DESC
                LIMIT ?
                """, (rs, row) -> new Player(rs.getObject("id", UUID.class), rs.getString("username"),
                (Integer) rs.getObject("hue", Integer.class), rs.getString("status"), rs.getObject("last_sign_in", OffsetDateTime.class),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getInt("strikes"), rs.getInt("open_reports")),
                prefix, prefix, before, before, beforeId, PAGE + 1);
        if (rows.size() <= PAGE) return new Page(rows, null);
        Player last = rows.get(PAGE - 1);
        return new Page(rows.subList(0, PAGE), PageCursor.encode(last.createdAt(), last.id()));
    }
}
