package com.p2picks.app.social;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.security.MutationAuthentication;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Links a player copies and sends (owner decision, 2026-12-25; domain rules, "Share links"). A friend link makes its
 * maker and whoever accepts it friends (each follows the other); a table link, which only the host can make, lets one
 * person join that table. Opening one shows what it does; nothing happens until they accept. Each works for one
 * person and for {@link #DAYS} days, and only while its maker could still share it: active, still the host, and no
 * block between the two. Letting in someone who signed up from one starts its days again ({@link SignupShareLinks}).
 * Accepting is the person's own choice, so their invite settings don't apply.
 *
 * <p>The token is a random UUID (122 random bits), stored only as its SHA-256. Accepting again answers the same, so it
 * needs no retry key; making one again just makes another link.
 */
@Service
class ShareLinks {
    static final int DAYS = 7;
    static final String GONE = "This link doesn't work anymore, so ask for a new one.";
    static final String OWN = "This is your own link. Send it to a friend: it works for one person.";
    static final String HOST_ONLY = "Only the host can share a link to this table.";
    /** SQL: link row {@code l} is inside its lifetime. */
    static final String LIVE = "l.created_at > now() - interval '" + DAYS + " days'";

    record Created(UUID token, OffsetDateTime expiresAt) {}

    /** The table a link opens: like a table request's card, never the member list. */
    record LinkedTable(UUID id, String name, String emoji, List<UUID> memberPreview, int memberCount) {}

    /** What a link does, for the person who opened it. {@code done}: they're already friends, or at the table. */
    record Opened(UUID fromId, LinkedTable table, boolean done) {}

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final SocialRelationshipQueries relationships;
    private final TableJoin tableJoin;

    ShareLinks(JdbcTemplate jdbc, MutationAuthentication authentication, SocialRelationshipQueries relationships,
            TableJoin tableJoin) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.relationships = relationships;
        this.tableJoin = tableJoin;
    }

    @Transactional
    Created friendLink(Jwt jwt) {
        authentication.lockActive(jwt);
        return create(jwt, null);
    }

    @Transactional
    Created tableLink(Jwt jwt, UUID tableId) {
        authentication.lockActive(jwt);
        List<String> roles = jdbc.query("""
                SELECT m.role FROM table_members m JOIN tables t ON t.id = m.table_id AND t.archived_at IS NULL
                WHERE m.table_id = ? AND m.user_id = ?
                """, (rs, row) -> rs.getString("role"), tableId, UUID.fromString(jwt.getSubject()));
        if (roles.isEmpty()) throw Refusal.notFound("Table not found.");
        if (!roles.getFirst().equals("HOST")) throw Refusal.forbidden(HOST_ONLY);
        return create(jwt, tableId);
    }

    private Created create(Jwt jwt, UUID tableId) {
        UUID token = UUID.randomUUID();
        OffsetDateTime expires = jdbc.queryForObject("""
                INSERT INTO share_links (id, token_digest, from_id, table_id) VALUES (?, ?, ?, ?)
                RETURNING created_at + make_interval(days => ?)
                """, OffsetDateTime.class, UUID.randomUUID(), digest(token), UUID.fromString(jwt.getSubject()), tableId,
                DAYS);
        return new Created(token, Objects.requireNonNull(expires));
    }

    @Transactional(readOnly = true)
    Opened open(Jwt jwt, UUID token) {
        return read(UUID.fromString(jwt.getSubject()), token);
    }

    @Transactional
    void accept(Jwt jwt, UUID token) {
        UUID userId = UUID.fromString(jwt.getSubject());
        byte[] digest = digest(token);
        List<Link> found = jdbc.query("SELECT id, from_id, table_id FROM share_links WHERE token_digest = ?",
                (rs, row) -> new Link(rs.getObject("id", UUID.class), rs.getObject("from_id", UUID.class),
                        rs.getObject("table_id", UUID.class)), digest);
        if (found.isEmpty()) {
            authentication.lockActive(jwt);
            throw gone();
        }
        Link link = found.getFirst();
        // Users, then the table, then the link: the documented lock order. What the link does is read after them all.
        authentication.lockActivePair(jwt, link.from());
        if (link.table() != null) {
            jdbc.query("SELECT id FROM tables WHERE id = ? FOR UPDATE", rs -> { }, link.table());
        }
        jdbc.query("SELECT id FROM share_links WHERE id = ? FOR UPDATE", rs -> { }, link.id());
        if (read(userId, token).done()) return;
        if (link.table() == null) {
            jdbc.update("""
                    INSERT INTO follows (follower_id, followee_id) VALUES (?, ?), (?, ?)
                    ON CONFLICT (follower_id, followee_id) DO NOTHING
                    """, userId, link.from(), link.from(), userId);
            relationships.cancelIneligibleForPair(userId, link.from());
            relationships.cancelIneligibleForPair(link.from(), userId);
        } else {
            tableJoin.join(link.table(), userId);
            // A request to the same table is answered by joining.
            jdbc.update("""
                    UPDATE table_invites SET status = 'CANCELLED'
                    WHERE table_id = ? AND user_id = ? AND status IN ('PENDING', 'DECLINED')
                    """, link.table(), userId);
        }
        jdbc.update("UPDATE share_links SET used_by = ? WHERE id = ?", userId, link.id());
    }

    /**
     * The link as {@code viewer} sees it, or the refusal: one answer for every reason it doesn't work (used, expired,
     * a block, a frozen maker), so it tells nobody which.
     */
    private Opened read(UUID viewer, UUID token) {
        List<Row> rows = jdbc.query("""
                SELECT l.from_id, l.table_id, l.used_by IS NOT NULL AS used, t.name, t.emoji,
                       CASE WHEN l.table_id IS NULL
                           THEN EXISTS (SELECT 1 FROM follows WHERE follower_id = v.id AND followee_id = l.from_id)
                               AND EXISTS (SELECT 1 FROM follows WHERE follower_id = l.from_id AND followee_id = v.id)
                           ELSE EXISTS (SELECT 1 FROM table_members m WHERE m.table_id = l.table_id AND m.user_id = v.id)
                       END AS done,
                       -- The same few members a table request shows: profiles the viewer can read.
                       ARRAY(SELECT m.user_id::text FROM table_members m JOIN users u ON u.id = m.user_id
                             WHERE m.table_id = l.table_id AND u.status <> 'DELETED'
                               AND NOT EXISTS (SELECT 1 FROM blocks b
                                   WHERE b.blocker_id = m.user_id AND b.blocked_id = v.id)
                             ORDER BY m.joined_at, m.user_id LIMIT 4) AS member_preview,
                       (SELECT count(*) FROM table_members c WHERE c.table_id = l.table_id) AS member_count
                FROM share_links l
                JOIN users v ON v.id = ?
                JOIN users maker ON maker.id = l.from_id AND maker.status = 'ACTIVE'
                LEFT JOIN tables t ON t.id = l.table_id AND t.archived_at IS NULL
                WHERE l.token_digest = ? AND %s
                  AND (l.table_id IS NULL OR (t.id IS NOT NULL AND EXISTS (SELECT 1 FROM table_members h
                      WHERE h.table_id = l.table_id AND h.user_id = l.from_id AND h.role = 'HOST')))
                  AND NOT EXISTS (SELECT 1 FROM blocks b
                      WHERE (b.blocker_id = v.id AND b.blocked_id = l.from_id)
                         OR (b.blocker_id = l.from_id AND b.blocked_id = v.id))
                """.formatted(LIVE), (rs, row) -> {
                    UUID table = rs.getObject("table_id", UUID.class);
                    return new Row(rs.getBoolean("used"), new Opened(rs.getObject("from_id", UUID.class),
                            table == null ? null : new LinkedTable(table, rs.getString("name"), rs.getString("emoji"),
                                    ids(rs.getArray("member_preview")), rs.getInt("member_count")),
                            rs.getBoolean("done")));
                }, viewer, digest(token));
        if (rows.isEmpty()) throw gone();
        Row row = rows.getFirst();
        if (row.link().fromId().equals(viewer)) throw new Refusal(409, "own_link", OWN);
        if (row.used() && !row.link().done()) throw gone();
        return row.link();
    }

    private static Refusal gone() {
        return Refusal.notFound(GONE);
    }

    private static List<UUID> ids(Array values) throws java.sql.SQLException {
        return Arrays.stream((String[]) values.getArray()).map(UUID::fromString).toList();
    }

    static byte[] digest(UUID token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.toString().getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record Link(UUID id, UUID from, UUID table) {}

    private record Row(boolean used, Opened link) {}
}
