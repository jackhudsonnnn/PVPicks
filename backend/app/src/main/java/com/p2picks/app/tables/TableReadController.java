package com.p2picks.app.tables;

import com.p2picks.app.common.ProposeRules;
import com.p2picks.app.common.Usernames;
import static com.p2picks.app.common.ApiErrors.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TableReadController {
    private final JdbcTemplate jdbc;
    private final HostSuccession succession;

    TableReadController(JdbcTemplate jdbc, HostSuccession succession) {
        this.jdbc = jdbc;
        this.succession = succession;
    }

    /** How many member ids a summary carries, for its avatars; {@code memberCount} has the rest. */
    static final int MEMBER_PREVIEW = 4;

    /**
     * Your tables as summaries, by most recent activity (the later of the last bet and when you joined), newest
     * first. Summaries carry what lists need (name, a few members, your own role and permissions, whether only hosts
     * start bets), never whole member lists: someone at 100 tables of 500 would otherwise download 50,000 member ids.
     * GET /tables/{id} has the full table.
     */
    @GetMapping("/tables")
    ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt) {
        UUID userId = UUID.fromString(jwt.getSubject());
        List<TableSummary> tables = new ArrayList<>();
        jdbc.query("""
                SELECT t.id, t.name, t.emoji, t.hosts_only_bets, t.sports_modes_off, t.leagues_off, t.u2pick_enabled,
                       t.jackblack_enabled, t.holdem_enabled, me.role, me.joined_at,
                       me.can_bet,
                       (SELECT max(b.created_at) FROM bets b WHERE b.table_id = t.id) AS last_bet_at,
                       (SELECT count(*) FROM table_members c WHERE c.table_id = t.id) AS member_count,
                       ARRAY(SELECT p.user_id::text FROM table_members p WHERE p.table_id = t.id
                             ORDER BY p.joined_at, p.user_id LIMIT ?) AS member_preview
                FROM table_members me
                JOIN tables t ON t.id = me.table_id AND t.archived_at IS NULL
                WHERE me.user_id = ?
                ORDER BY greatest((SELECT max(b.created_at) FROM bets b WHERE b.table_id = t.id), me.joined_at)
                         DESC NULLS LAST, t.id
                """, rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    Timestamp lastBet = rs.getTimestamp("last_bet_at");
                    boolean host = rs.getString("role").equals("HOST");
                    tables.add(new TableSummary(id, rs.getString("name"), rs.getString("emoji"), host,
                            rs.getInt("member_count"),
                            Arrays.stream((String[]) rs.getArray("member_preview").getArray())
                                    .map(UUID::fromString).toList(),
                            lastBet == null ? null : lastBet.toInstant(),
                            rs.getTimestamp("joined_at").toInstant(),
                            ProposeRules.betting(settings(rs), new ProposeRules.Viewer(host, rs.getBoolean("can_bet")))));
                }, MEMBER_PREVIEW, userId);
        return ResponseEntity.ok().body(tables);
    }

    static final int MEMBER_SEARCH_PAGE = 50;

    /**
     * Members of one of your tables whose username contains {@code q} (1 to 15 of a–z, 0–9 and _), by username, 50
     * at a time; {@code cursor} is the last username of the previous page. Lets a 500-person table be searched
     * without loading every member's profile. Same access as the table.
     */
    @GetMapping("/tables/{tableId}/members")
    ResponseEntity<?> searchMembers(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RequestParam(name = "q") String query, @RequestParam(name = "cursor", required = false) String cursor) {
        String term = Usernames.normalize(query);
        if (!Usernames.searchTerm(term) || (cursor != null && !Usernames.searchTerm(cursor))) {
            return error(400, "bad_request", "Search with 1 to 15 letters, numbers or underscores.");
        }
        UUID userId = UUID.fromString(jwt.getSubject());
        Boolean member = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM table_members me JOIN tables t ON t.id = me.table_id
                               WHERE me.table_id = ? AND me.user_id = ? AND t.archived_at IS NULL)
                """, Boolean.class, tableId, userId);
        if (!Boolean.TRUE.equals(member)) return error(404, "not_found", "Table not found.");
        record Match(UUID id, String username) {}
        List<Match> matches = jdbc.query("""
                SELECT u.id, u.username::text AS username FROM table_members m JOIN users u ON u.id = m.user_id
                WHERE m.table_id = ? AND u.username IS NOT NULL
                  AND position(? IN lower(u.username::text)) > 0
                  AND (?::text IS NULL OR u.username::text > ?::text)
                ORDER BY u.username::text LIMIT ?
                """, (rs, row) -> new Match(rs.getObject("id", UUID.class), rs.getString("username")),
                tableId, term, cursor, cursor, MEMBER_SEARCH_PAGE + 1);
        boolean more = matches.size() > MEMBER_SEARCH_PAGE;
        List<Match> page = more ? matches.subList(0, MEMBER_SEARCH_PAGE) : matches;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", page.stream().map(Match::id).toList());
        body.put("nextCursor", more ? page.getLast().username() : null);
        return ResponseEntity.ok().body(body);
    }

    /** A text[] column as a list. */
    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        return List.of((String[]) rs.getArray(column).getArray());
    }

    /** One of your tables in a list. */
    record TableSummary(UUID id, String name, String emoji, boolean host, int memberCount, List<UUID> memberPreview,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant lastBetAt, Instant joinedAt,
            ProposeRules.Betting betting) {}

    /** A table row's Bet types and access settings. */
    private static ProposeRules.Settings settings(ResultSet rs) throws SQLException {
        return new ProposeRules.Settings(rs.getBoolean("hosts_only_bets"), rs.getBoolean("u2pick_enabled"),
                rs.getBoolean("jackblack_enabled"), rs.getBoolean("holdem_enabled"), strings(rs, "sports_modes_off"),
                strings(rs, "leagues_off"));
    }

    @GetMapping("/tables/{tableId}")
    ResponseEntity<?> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId) {
        List<TableView> tables = read(jwt, tableId);
        if (tables.isEmpty()) return error(404, "not_found", "Table not found.");
        TableView table = tables.getFirst();
        UUID viewer = UUID.fromString(jwt.getSubject());
        // The host's Leave table confirm names who takes over (the server's seniority rule, never the client's).
        if (table.hostId().equals(viewer)) table = table.withNextHost(succession.next(tableId, viewer).orElse(null));
        return ResponseEntity.ok().body(table);
    }

    private List<TableView> read(Jwt jwt, UUID tableId) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return jdbc.query("""
                SELECT t.id, t.name, t.emoji, t.hosts_only_bets,
                       t.u2pick_enabled, t.polls_enabled, t.jackblack_enabled, t.holdem_enabled,
                       t.sports_modes_off, t.leagues_off, t.quickpick_code, t.quickpicks_enabled, t.quickpick_sharing,
                       t.points_limit_cents, member.host_points_limit_cents,
                       me.role AS viewer_role, member.user_id AS member_id, member.role AS member_role,
                       member.can_bet, member.can_text, member.can_react, member.can_send_gifs, member.can_poll,
                       ARRAY(SELECT q.source_table_id::text FROM quickpick_subscriptions q
                             WHERE q.subscriber_table_id = t.id ORDER BY q.source_table_id) AS subscriptions
                FROM table_members me
                JOIN tables t ON t.id = me.table_id AND t.archived_at IS NULL
                JOIN table_members member ON member.table_id = t.id
                WHERE me.user_id = ? AND (?::uuid IS NULL OR me.table_id = ?::uuid)
                ORDER BY t.created_at, t.id, member.joined_at, member.user_id
                """, rs -> {
                    return extract(rs, userId);
                }, userId, tableId, tableId);
    }

    private static List<TableView> extract(ResultSet rs, UUID userId) throws SQLException {
        Map<UUID, TableBuilder> tables = new LinkedHashMap<>();
        while (rs.next()) {
            UUID tableId = rs.getObject("id", UUID.class);
            TableBuilder table = tables.get(tableId);
            if (table == null) {
                table = new TableBuilder(rs);
                tables.put(tableId, table);
            }
            table.addMember(rs, userId);
        }
        return tables.values().stream().map(TableBuilder::build).toList();
    }

    private record TableView(
            UUID id, String name, String emoji, List<UUID> memberIds, UUID hostId,
            boolean hostsOnlyBets, boolean u2pickEnabled, boolean pollsEnabled,
            boolean jackblackEnabled, boolean holdemEnabled,
            // Sports modes and leagues a host turned off (the Bet types setting).
            List<String> sportsModesOff, List<String> leaguesOff,
            @JsonInclude(JsonInclude.Include.NON_NULL) String quickPickCode,
            boolean quickPicksEnabled, boolean quickPickSharing,
            // Other tables' ids: hosts only, like the Quick Pick code.
            @JsonInclude(JsonInclude.Include.NON_NULL) List<UUID> subscribedTo,
            Map<String, List<String>> disabledPermissions,
            // The table's points limit; null: none (domain rules, "Points limits").
            @JsonInclude(JsonInclude.Include.ALWAYS) Integer pointsLimitCents,
            // Hosts only: the limit a host set for each member who has one. Never anyone's own limit.
            @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Integer> memberPointsLimits,
            ProposeRules.Betting betting,
            // The host only: who would host if they left (the most senior active player); absent when nobody could.
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID nextHostId) {
        TableView withNextHost(UUID next) {
            return new TableView(id, name, emoji, memberIds, hostId, hostsOnlyBets, u2pickEnabled, pollsEnabled,
                    jackblackEnabled, holdemEnabled, sportsModesOff, leaguesOff, quickPickCode, quickPicksEnabled,
                    quickPickSharing, subscribedTo, disabledPermissions, pointsLimitCents, memberPointsLimits, betting,
                    next);
        }
    }

    private static final class TableBuilder {
        private final UUID id;
        private final String name;
        private final String emoji;
        private final boolean hostsOnlyBets;
        private final boolean u2pickEnabled;
        private final boolean pollsEnabled;
        private final boolean jackblackEnabled;
        private final boolean holdemEnabled;
        private final List<String> sportsModesOff;
        private final List<String> leaguesOff;
        private final String quickPickCode;
        private final boolean quickPicksEnabled;
        private final boolean quickPickSharing;
        private final boolean viewerIsHost;
        private final ProposeRules.Settings settings;
        private boolean viewerCanBet = true;
        private final List<UUID> subscribedTo;
        private final List<UUID> memberIds = new ArrayList<>();
        private UUID hostId;
        private final Map<String, List<String>> disabledPermissions = new LinkedHashMap<>();
        private final Integer pointsLimitCents;
        private final Map<String, Integer> memberPointsLimits = new LinkedHashMap<>();

        private TableBuilder(ResultSet rs) throws SQLException {
            id = rs.getObject("id", UUID.class);
            name = rs.getString("name");
            emoji = rs.getString("emoji");
            hostsOnlyBets = rs.getBoolean("hosts_only_bets");
            u2pickEnabled = rs.getBoolean("u2pick_enabled");
            pollsEnabled = rs.getBoolean("polls_enabled");
            jackblackEnabled = rs.getBoolean("jackblack_enabled");
            holdemEnabled = rs.getBoolean("holdem_enabled");
            sportsModesOff = strings(rs, "sports_modes_off");
            leaguesOff = strings(rs, "leagues_off");
            viewerIsHost = rs.getString("viewer_role").equals("HOST");
            settings = settings(rs);
            quickPickCode = viewerIsHost ? rs.getString("quickpick_code") : null;
            quickPicksEnabled = rs.getBoolean("quickpicks_enabled");
            quickPickSharing = rs.getBoolean("quickpick_sharing");
            pointsLimitCents = rs.getObject("points_limit_cents", Integer.class);
            subscribedTo = viewerIsHost
                    ? Arrays.stream((String[]) rs.getArray("subscriptions").getArray()).map(UUID::fromString).toList()
                    : null;
        }

        private void addMember(ResultSet rs, UUID viewerId) throws SQLException {
            UUID memberId = rs.getObject("member_id", UUID.class);
            memberIds.add(memberId);
            if (rs.getString("member_role").equals("HOST")) hostId = memberId;
            if (memberId.equals(viewerId)) viewerCanBet = rs.getBoolean("can_bet");
            Integer hostLimit = rs.getObject("host_points_limit_cents", Integer.class);
            if (viewerIsHost && hostLimit != null) memberPointsLimits.put(memberId.toString(), hostLimit);
            if (viewerIsHost || memberId.equals(viewerId)) {
                List<String> disabled = new ArrayList<>();
                if (!rs.getBoolean("can_bet")) disabled.add("bets");
                if (!rs.getBoolean("can_text")) disabled.add("text");
                if (!rs.getBoolean("can_react")) disabled.add("react");
                if (!rs.getBoolean("can_send_gifs")) disabled.add("gifs");
                if (!rs.getBoolean("can_poll")) disabled.add("polls");
                if (!disabled.isEmpty()) disabledPermissions.put(memberId.toString(), List.copyOf(disabled));
            }
        }

        private TableView build() {
            if (hostId == null) {
                throw new IllegalStateException("Table has no host: " + id);
            }
            return new TableView(id, name, emoji, List.copyOf(memberIds), hostId,
                    hostsOnlyBets, u2pickEnabled, pollsEnabled, jackblackEnabled, holdemEnabled, sportsModesOff,
                    leaguesOff, quickPickCode,
                    quickPicksEnabled,
                    quickPickSharing, subscribedTo, Map.copyOf(disabledPermissions), pointsLimitCents,
                    viewerIsHost ? Map.copyOf(memberPointsLimits) : null,
                    ProposeRules.betting(settings, new ProposeRules.Viewer(viewerIsHost, viewerCanBet)), null);
        }
    }
}
