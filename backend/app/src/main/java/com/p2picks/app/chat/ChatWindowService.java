package com.p2picks.app.chat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class ChatWindowService {
    public enum Direction { LATEST, BEFORE, AFTER, AROUND }

    public record Query(Direction direction, Long position, UUID anchor) {}
    public record Result(boolean accessible, boolean anchorFound, Window window) {}
    public record Window(List<Message> items, String previousCursor, String nextCursor) {}
    record Reaction(UUID userId, String emoji) {}
    /** One member's standing in a Settle table card: their result against the host and their top-ups. */
    /**
     * One line of a standings card. {@code departed} ("left" or "removed") marks a player's standing recorded as they
     * left or were removed since the previous card: listed so every card adds up to exactly zero by itself (owner
     * decision, 2026-12-22).
     */
    record StandingLine(UUID userId, long netCents, long topUpsCents,
                        @JsonInclude(JsonInclude.Include.NON_NULL) String departed) {}
    public record SessionSummary(UUID hostId, List<StandingLine> standings) {}
    /** What a bet card shows without loading the bet: its question, mode and status now. */
    public record BetSummary(String question, String modeId, String status) {}
    /** One vote; {@code userId} is null when the viewer blocked the voter (it still counts). */
    record Vote(UUID userId, int option) {}
    /** A poll's options and every vote; the question is the message's text. Polls never close. */
    public record Poll(List<String> options, List<Vote> votes) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Message(UUID id, UUID tableId, String kind, OffsetDateTime createdAt, UUID authorId,
            String text, String gifId, UUID betId, UUID sessionId, BetSummary bet,
            SessionSummary sessionSummary, Poll poll, List<Reaction> reactions) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ChatCursor cursors;

    ChatWindowService(JdbcTemplate jdbc, ObjectMapper json, ChatCursor cursors) {
        this.jdbc = jdbc;
        this.json = json;
        this.cursors = cursors;
    }

    public Result read(Jwt jwt, UUID tableId, Query query) {
        UUID userId = UUID.fromString(jwt.getSubject());
        String selection = switch (query.direction()) {
            case LATEST -> "SELECT * FROM visible ORDER BY message_order DESC LIMIT 30";
            case BEFORE -> "SELECT * FROM visible WHERE message_order < ? ORDER BY message_order DESC LIMIT 25";
            case AFTER -> "SELECT * FROM visible WHERE message_order > ? ORDER BY message_order LIMIT 25";
            case AROUND -> """
                    SELECT * FROM (
                        (SELECT * FROM visible WHERE message_order < (SELECT message_order FROM anchor)
                         ORDER BY message_order DESC LIMIT 5)
                        UNION ALL
                        (SELECT * FROM visible WHERE message_order >= (SELECT message_order FROM anchor)
                         ORDER BY message_order LIMIT 25)
                    ) around_window
                    """;
        };
        String sql = ("""
                WITH viewer AS MATERIALIZED (SELECT ?::uuid AS id), access AS MATERIALIZED (
                    SELECT t.id FROM tables t CROSS JOIN viewer WHERE t.id = ? AND (
                        (t.archived_at IS NULL AND EXISTS (
                            SELECT 1 FROM table_members member
                            WHERE member.table_id = t.id AND member.user_id = viewer.id))
                        OR (t.archived_at IS NOT NULL AND t.archived_at + interval '2160 hours' > now()
                            AND EXISTS (SELECT 1 FROM table_archive_members member
                                WHERE member.table_id = t.id AND member.user_id = viewer.id))
                    )
                ), visible AS NOT MATERIALIZED (
                    SELECT m.* FROM chat_messages m JOIN access ON access.id = m.table_id
                    CROSS JOIN viewer LEFT JOIN users author ON author.id = m.author_id
                    WHERE %s
                ), anchor AS MATERIALIZED (
                    SELECT message_order FROM visible WHERE id = ?::uuid
                ), chosen AS MATERIALIZED (
                    %s
                ), bounds AS (
                    SELECT min(message_order) AS first FROM chosen
                )
                SELECT viewer.id AS viewer_id, access.id AS access_id, anchor.message_order AS anchor_order,
                       m.id, m.table_id, m.kind, m.created_at, m.author_id,
                       %s AS text, m.gif_id, m.bet_id,
                       m.session_id, m.message_order, s.host_id, m.poll_options,
                       -- A vote from someone the viewer blocked still counts, without their name.
                       COALESCE((SELECT jsonb_agg(jsonb_build_object(
                                         'userId', CASE WHEN EXISTS (SELECT 1 FROM blocks b WHERE b.blocker_id = viewer.id
                                                                     AND b.blocked_id = v.user_id)
                                                        THEN NULL ELSE v.user_id END,
                                         'option', v.option_index)
                                                  ORDER BY v.voted_at, v.user_id)
                                 FROM poll_votes v JOIN users voter ON voter.id = v.user_id
                                 WHERE v.message_id = m.id AND voter.status <> 'DELETED'), '[]'::jsonb)::text AS votes,
                       bet.question AS bet_question, bet.mode AS bet_mode, bet.status AS bet_status,
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('userId', r.user_id, 'emoji', r.emoji)
                                                  ORDER BY r.user_id)
                                 FROM reactions r JOIN users reactor ON reactor.id = r.user_id
                                 WHERE r.message_id = m.id AND reactor.status <> 'DELETED'
                                   -- Not from someone the viewer blocked, as their texts aren't (block audit, 2026-12-22).
                                   AND NOT EXISTS (SELECT 1 FROM blocks b WHERE b.blocker_id = viewer.id
                                                   AND b.blocked_id = r.user_id)), '[]'::jsonb)::text AS reactions,
                       -- The session's standings, then the Left and Removed ones recorded since the previous
                       -- session (after it, up to this one), so the card adds up to zero by itself.
                       COALESCE((SELECT jsonb_agg(jsonb_build_object('userId', st.user_id,
                                     'netCents', st.net_cents, 'topUpsCents', st.top_ups_cents,
                                     'departed', CASE WHEN st.session_id IS NULL THEN st.reason END)
                                     ORDER BY st.session_id IS NULL, st.net_cents DESC, st.user_id, st.created_at)
                                 FROM standings st
                                 WHERE st.session_id = m.session_id
                                    OR st.session_id IS NULL AND st.table_id = m.table_id
                                       AND st.reason IN ('left', 'removed') AND st.created_at <= s.created_at
                                       AND st.created_at > COALESCE(
                                           (SELECT max(prev.created_at) FROM table_sessions prev
                                            WHERE prev.table_id = m.table_id AND prev.created_at < s.created_at),
                                           '-infinity'::timestamptz)),
                                '[]'::jsonb)::text AS lines,
                       EXISTS (SELECT 1 FROM visible older, bounds b WHERE older.message_order < b.first) AS has_older
                FROM viewer LEFT JOIN access ON true LEFT JOIN anchor ON true
                LEFT JOIN chosen m ON true
                LEFT JOIN users subject ON subject.id = m.system_subject_id
                LEFT JOIN table_sessions s ON s.id = m.session_id AND s.table_id = m.table_id
                LEFT JOIN bets bet ON bet.id = m.bet_id AND bet.table_id = m.table_id
                ORDER BY m.message_order
                """).formatted(ChatVisibility.VISIBLE, selection, ChatVisibility.TEXT);
        List<Object> parameters = new ArrayList<>(List.of(userId, tableId));
        parameters.add(query.anchor());
        if (query.direction() == Direction.BEFORE || query.direction() == Direction.AFTER) {
            parameters.add(query.position());
        }
        return jdbc.query(sql, rs -> {
            return extract(rs, userId, tableId, query);
        }, parameters.toArray());
    }

    private Result extract(ResultSet rs, UUID userId, UUID tableId, Query query) throws SQLException {
        if (!rs.next() || rs.getObject("access_id", UUID.class) == null) return new Result(false, false, null);
        if (query.direction() == Direction.AROUND && rs.getObject("anchor_order") == null) {
            return new Result(true, false, null);
        }
        boolean hasOlder = rs.getBoolean("has_older");
        List<Message> messages = new ArrayList<>();
        long first = 0;
        long last = 0;
        do {
            UUID id = rs.getObject("id", UUID.class);
            if (id == null) continue;
            long order = rs.getLong("message_order");
            if (messages.isEmpty()) first = order;
            last = order;
            UUID host = rs.getObject("host_id", UUID.class);
            SessionSummary summary = host == null ? null : new SessionSummary(host, parseLines(rs.getString("lines")));
            String question = rs.getString("bet_question");
            BetSummary bet = question == null ? null
                    : new BetSummary(question, rs.getString("bet_mode"), rs.getString("bet_status"));
            messages.add(new Message(id, tableId, rs.getString("kind"),
                    rs.getObject("created_at", OffsetDateTime.class), rs.getObject("author_id", UUID.class),
                    rs.getString("text"), rs.getString("gif_id"), rs.getObject("bet_id", UUID.class),
                    rs.getObject("session_id", UUID.class), bet, summary, poll(rs),
                    parseReactions(rs.getString("reactions"))));
        } while (rs.next());
        return new Result(true, true, new Window(List.copyOf(messages),
                hasOlder ? cursors.encode(userId, tableId, first) : null,
                messages.isEmpty() ? null : cursors.encode(userId, tableId, last)));
    }

    private Poll poll(ResultSet rs) throws SQLException {
        java.sql.Array options = rs.getArray("poll_options");
        if (options == null) return null;
        try {
            return new Poll(List.of((String[]) options.getArray()),
                    json.readValue(rs.getString("votes"), new TypeReference<List<Vote>>() {}));
        } catch (JsonProcessingException exception) {
            throw new SQLException("Invalid poll projection", exception);
        }
    }

    private List<Reaction> parseReactions(String value) throws SQLException {
        try {
            return json.readValue(value, new TypeReference<List<Reaction>>() {});
        } catch (JsonProcessingException exception) {
            throw new SQLException("Invalid reaction projection", exception);
        }
    }

    private List<StandingLine> parseLines(String value) throws SQLException {
        try {
            return json.readValue(value, new TypeReference<List<StandingLine>>() {});
        } catch (JsonProcessingException exception) {
            throw new SQLException("Invalid standings projection", exception);
        }
    }
}
