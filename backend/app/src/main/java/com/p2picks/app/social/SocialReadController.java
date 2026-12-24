package com.p2picks.app.social;


import com.p2picks.app.common.MembershipLimits;
import java.sql.Array;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SocialReadController {
    private final JdbcTemplate jdbc;

    SocialReadController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/me/relationships")
    ResponseEntity<?> relationships(@AuthenticationPrincipal Jwt jwt) {
        List<Relationships> result = jdbc.query("""
                SELECT ARRAY(
                    SELECT f.followee_id::text FROM follows f
                    JOIN users other_user ON other_user.id = f.followee_id
                    WHERE f.follower_id = viewer.id AND other_user.status <> 'DELETED'
                      AND NOT EXISTS (
                          SELECT 1 FROM blocks b
                          WHERE (b.blocker_id = viewer.id AND b.blocked_id = other_user.id)
                             OR (b.blocker_id = other_user.id AND b.blocked_id = viewer.id))
                    ORDER BY f.created_at DESC, f.followee_id
                ) AS following_ids,
                ARRAY(
                    SELECT f.follower_id::text FROM follows f
                    JOIN users other_user ON other_user.id = f.follower_id
                    WHERE f.followee_id = viewer.id AND other_user.status <> 'DELETED'
                      AND NOT EXISTS (
                          SELECT 1 FROM blocks b
                          WHERE (b.blocker_id = viewer.id AND b.blocked_id = other_user.id)
                             OR (b.blocker_id = other_user.id AND b.blocked_id = viewer.id))
                    ORDER BY f.created_at DESC, f.follower_id
                ) AS follower_ids,
                -- Mutual follows, newest friendship first (when the second of the two follows happened).
                ARRAY(
                    SELECT mine.followee_id::text FROM follows mine
                    JOIN follows theirs ON theirs.follower_id = mine.followee_id
                        AND theirs.followee_id = mine.follower_id
                    JOIN users other_user ON other_user.id = mine.followee_id
                    WHERE mine.follower_id = viewer.id AND other_user.status <> 'DELETED'
                      AND NOT EXISTS (
                          SELECT 1 FROM blocks b
                          WHERE (b.blocker_id = viewer.id AND b.blocked_id = other_user.id)
                             OR (b.blocker_id = other_user.id AND b.blocked_id = viewer.id))
                    ORDER BY greatest(mine.created_at, theirs.created_at) DESC, mine.followee_id
                ) AS friend_ids,
                -- People the viewer follows who don't follow back and set "Hosts who follow you" to request: the
                -- viewer, as a host, can ask them to join (owner decision, 2026-12-23).
                ARRAY(
                    SELECT f.followee_id::text FROM follows f
                    JOIN users other_user ON other_user.id = f.followee_id
                    WHERE f.follower_id = viewer.id AND other_user.status <> 'DELETED'
                      AND NOT EXISTS (SELECT 1 FROM follows back
                          WHERE back.follower_id = f.followee_id AND back.followee_id = viewer.id)
                      AND COALESCE((SELECT p.followers FROM invite_preferences p WHERE p.user_id = f.followee_id),
                          'closed') <> 'closed'
                      AND NOT EXISTS (
                          SELECT 1 FROM blocks b
                          WHERE (b.blocker_id = viewer.id AND b.blocked_id = other_user.id)
                             OR (b.blocker_id = other_user.id AND b.blocked_id = viewer.id))
                    ORDER BY f.created_at DESC, f.followee_id
                ) AS open_following_ids,
                ARRAY(
                    SELECT b.blocked_id::text FROM blocks b
                    JOIN users other_user ON other_user.id = b.blocked_id
                    WHERE b.blocker_id = viewer.id AND other_user.status <> 'DELETED'
                    ORDER BY b.created_at DESC, b.blocked_id
                ) AS blocked_ids
                FROM users viewer
                WHERE viewer.id = ?
                """, (rs, row) -> new Relationships(
                        ids(rs.getArray("following_ids")), ids(rs.getArray("follower_ids")),
                        ids(rs.getArray("friend_ids")), ids(rs.getArray("blocked_ids")),
                        ids(rs.getArray("open_following_ids"))),
                UUID.fromString(jwt.getSubject()));
        return ResponseEntity.ok().body(result.getFirst());
    }

    /**
     * How many current (not deleted) tables the caller shares with someone, for the block confirm: their chat is
     * hidden there, while bets and points go on (block audit, 2026-12-22). It counts only tables the caller is at,
     * whose members they already see, so it reveals nothing; an unknown or unrelated id is 0.
     */
    @GetMapping("/me/shared-tables/{userId}")
    ResponseEntity<?> sharedTables(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM table_members mine
                JOIN table_members theirs ON theirs.table_id = mine.table_id AND theirs.user_id = ?
                JOIN tables t ON t.id = mine.table_id AND t.archived_at IS NULL
                WHERE mine.user_id = ? AND mine.user_id <> theirs.user_id
                """, Integer.class, userId, UUID.fromString(jwt.getSubject()));
        return ResponseEntity.ok().body(new SharedTables(count == null ? 0 : count));
    }

    record SharedTables(int count) {}

    @GetMapping("/me/invites")
    ResponseEntity<?> invitations(@AuthenticationPrincipal Jwt jwt) {
        List<InvitationRow> rows = jdbc.query("""
                SELECT invitation.id, invitation.table_id, invitation.table_name, invitation.table_emoji,
                       invitation.from_id, invitation.user_id, invitation.created_at, invitation.member_preview,
                       invitation.member_count
                FROM users viewer
                LEFT JOIN LATERAL (
                    SELECT i.id, i.table_id, t.name AS table_name, t.emoji AS table_emoji,
                           i.from_id, i.user_id, i.created_at,
                           -- A few of who's at the table, for the request's avatars: members whose profiles the
                           -- invitee can read (not deleted, and not blocking the invitee). Not the whole list: a
                           -- full request list of full tables would be 50,000 ids.
                           ARRAY(SELECT m.user_id::text FROM table_members m JOIN users u ON u.id = m.user_id
                                 WHERE m.table_id = i.table_id AND u.status <> 'DELETED'
                                   AND NOT EXISTS (SELECT 1 FROM blocks b
                                       WHERE b.blocker_id = m.user_id AND b.blocked_id = viewer.id)
                                 ORDER BY m.joined_at, m.user_id LIMIT 4) AS member_preview,
                           (SELECT count(*) FROM table_members c WHERE c.table_id = i.table_id) AS member_count
                    FROM table_invites i
                    JOIN tables t ON t.id = i.table_id AND t.archived_at IS NULL
                    JOIN users sender ON sender.id = i.from_id AND sender.status <> 'DELETED'
                    WHERE i.user_id = viewer.id AND %s
                      AND EXISTS (SELECT 1 FROM table_members host
                          WHERE host.table_id = i.table_id AND host.user_id = i.from_id AND host.role = 'HOST')
                      AND table_invite_mode(viewer.id, i.from_id) NOT IN ('none', 'closed')
                      AND NOT EXISTS (
                          SELECT 1 FROM blocks b
                          WHERE (b.blocker_id = viewer.id AND b.blocked_id = i.from_id)
                             OR (b.blocker_id = i.from_id AND b.blocked_id = viewer.id))
                      AND NOT EXISTS (
                          SELECT 1 FROM table_members m
                          WHERE m.table_id = i.table_id AND m.user_id = viewer.id)
                ) invitation ON true
                WHERE viewer.id = ?
                ORDER BY invitation.created_at DESC NULLS LAST, invitation.id
                """.formatted(MembershipLimits.WAITING), (rs, row) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new InvitationRow(id == null ? null : new TableInvite(
                            id, rs.getObject("table_id", UUID.class), rs.getString("table_name"),
                            rs.getString("table_emoji"), rs.getObject("from_id", UUID.class),
                            rs.getObject("user_id", UUID.class), rs.getObject("created_at", OffsetDateTime.class),
                            ids(rs.getArray("member_preview")), rs.getInt("member_count")));
                }, UUID.fromString(jwt.getSubject()));
        List<TableInvite> invitations = new ArrayList<>();
        for (InvitationRow row : rows) {
            if (row.invite() != null) {
                invitations.add(row.invite());
            }
        }
        return ResponseEntity.ok().body(invitations);
    }

    private static List<UUID> ids(Array values) throws SQLException {
        return Arrays.stream((String[]) values.getArray()).map(UUID::fromString).toList();
    }

    /** Each list newest first: following and followers by follow time, friends by when both followed. */
    private record Relationships(List<UUID> followingIds, List<UUID> followerIds, List<UUID> friendIds,
            List<UUID> blockedIds, List<UUID> openFollowingIds) {}

    private record InvitationRow(TableInvite invite) {}

    private record TableInvite(
            UUID id, UUID tableId, String tableName, String tableEmoji, UUID fromId, UUID userId,
            OffsetDateTime createdAt, List<UUID> memberPreview, int memberCount) {}
}
