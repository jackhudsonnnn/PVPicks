package com.p2picks.app.bets;

import com.p2picks.app.points.TablePoints;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BetReadController {
    private final BetLiveStats liveStats;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ViewerCapabilities capabilities;

    BetReadController(JdbcTemplate jdbc, ObjectMapper json, BetLiveStats liveStats, ViewerCapabilities capabilities) {
        this.jdbc = jdbc;
        this.json = json;
        this.liveStats = liveStats;
        this.capabilities = capabilities;
    }

    /**
     * Most resolved bets from this session (since the last Settle table) the live list carries: the newest ones. A
     * table that never settles would otherwise grow this list without end; older ones are read paged
     * ({@code /me/bets?tableId=}) or one at a time.
     */
    static final int LIVE_RESOLVED = 30;

    /**
     * The table's live bets, oldest first: Active, Pending, and the newest {@link #LIVE_RESOLVED} resolved non-4fun
     * bets since the table was last settled. Older bets are read one at a time, per member or paged.
     */
    @GetMapping("/tables/{tableId}/bets")
    ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId) {
        ReadResult result = read(jwt, new Filter(tableId, null, null, null, true, null, null, null, null));
        if (!result.tableAccessible()) return notFound();
        return ResponseEntity.ok().body(result.bets());
    }

    /**
     * Bets at a table that involve a member, newest first and paged: ones they proposed, and ones they joined once
     * picks are public (after lock). The viewer's own Active participation counts too.
     */
    @GetMapping("/tables/{tableId}/members/{userId}/bets")
    ResponseEntity<?> memberBets(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
                                 @PathVariable UUID userId,
                                 @RequestParam(required = false) String cursor,
                                 @RequestParam(required = false) Integer limit) {
        int size = limit == null ? DEFAULT_PAGE : limit;
        if (size < 1 || size > MAX_PAGE) return badRequest("limit must be between 1 and " + MAX_PAGE + ".");
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException invalid) {
            return ApiErrors.badCursor();
        }
        ReadResult result = read(jwt, new Filter(tableId, null, null, null, false, userId,
                after == null ? null : after.createdAt(), after == null ? null : after.id(), size + 1));
        if (!result.tableAccessible()) return notFound();
        return ResponseEntity.ok().body(page(result.bets(), size));
    }

    /** A member's record at a table: resolved, non-4fun bets they picked in, how many they won or lost, and the net. */
    @GetMapping("/tables/{tableId}/members/{userId}/record")
    ResponseEntity<?> record(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
                             @PathVariable UUID userId) {
        List<Map<String, Object>> rows = jdbc.query("""
                WITH viewer AS (SELECT ?::uuid AS id), results AS (
                    SELECT COALESCE((SELECT sum(le.delta_cents) FROM ledger_entries le
                                     WHERE le.bet_id = b.id AND le.user_id = ?), 0) AS delta
                    FROM bets b JOIN picks p ON p.bet_id = b.id AND p.user_id = ?
                    WHERE b.table_id = ? AND b.status = 'SETTLED' AND NOT b.is_4fun
                )
                SELECT EXISTS (SELECT 1 FROM table_members m JOIN tables t ON t.id = m.table_id
                               WHERE m.user_id = viewer.id AND t.id = ? AND t.archived_at IS NULL) AS accessible,
                       (SELECT count(*) FROM results) AS played,
                       (SELECT count(*) FROM results WHERE delta > 0) AS won,
                       (SELECT count(*) FROM results WHERE delta < 0) AS lost,
                       (SELECT COALESCE(sum(delta), 0) FROM results) AS net
                FROM viewer
                """, (rs, row) -> {
                    Map<String, Object> record = new LinkedHashMap<>();
                    record.put("accessible", rs.getBoolean("accessible"));
                    record.put("played", rs.getLong("played"));
                    record.put("won", rs.getLong("won"));
                    record.put("lost", rs.getLong("lost"));
                    record.put("netCents", rs.getLong("net"));
                    return record;
                }, UUID.fromString(jwt.getSubject()), userId, userId, tableId,
                tableId);
        Map<String, Object> record = rows.getFirst();
        if (!(Boolean) record.remove("accessible")) return notFound();
        return ResponseEntity.ok().body(record);
    }

    @GetMapping("/bets/{betId}")
    ResponseEntity<?> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId) {
        ReadResult result = read(jwt, null, betId);
        if (result.bets().isEmpty()) return notFound();
        return ResponseEntity.ok().body(result.bets().getFirst());
    }

    /**
     * A sports bet's live stats for its ticket Details: what its mode follows when proposed, at lock and now, with
     * the game's score. Same access as the bet itself; 404 for a bet without a game (U2Pick).
     */
    @GetMapping("/bets/{betId}/live")
    ResponseEntity<?> live(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID betId) {
        ReadResult result = read(jwt, null, betId);
        if (result.bets().isEmpty()) return notFound();
        return liveStats.read(betId)
                .<ResponseEntity<?>>map(live -> ResponseEntity.ok().body(live))
                .orElseGet(BetReadController::notFound);
    }

    private static final int DEFAULT_PAGE = 30;
    private static final int MAX_PAGE = 100;
    private static final Set<String> STATUSES = Set.of("ACTIVE", "PENDING", "SETTLED", "WASHED");

    /** The longest search the Tickets page sends: more than any question or username needs. */
    private static final int MAX_SEARCH = 100;

    /**
     * The caller's bets across their current tables (or one of them), newest first. Uses the same projection as the
     * table list, so active picks stay private. {@code q} keeps the bets whose question or one of whose players'
     * usernames contains it (ignoring case), paged like the rest.
     */
    @GetMapping("/me/bets")
    ResponseEntity<?> mine(@AuthenticationPrincipal Jwt jwt,
                           @RequestParam(required = false) String status,
                           @RequestParam(required = false) UUID tableId,
                           @RequestParam(required = false) String q,
                           @RequestParam(required = false) String cursor,
                           @RequestParam(required = false) Integer limit) {
        if (status != null && !STATUSES.contains(status)) return badRequest("Unknown bet status.");
        int size = limit == null ? DEFAULT_PAGE : limit;
        if (size < 1 || size > MAX_PAGE) return badRequest("limit must be between 1 and " + MAX_PAGE + ".");
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException invalid) {
            return ApiErrors.badCursor();
        }
        String search = q == null ? "" : q.strip();
        if (search.length() > MAX_SEARCH) return badRequest("Search with " + MAX_SEARCH + " characters or fewer.");
        ReadResult result = read(jwt, new Filter(tableId, null, status, search.isEmpty() ? null : likePattern(search),
                false, null,
                after == null ? null : after.createdAt(), after == null ? null : after.id(), size + 1));
        if (tableId != null && !result.tableAccessible()) return notFound();
        return ResponseEntity.ok().body(page(result.bets(), size));
    }

    /** {@code q} as a case-insensitive "contains" pattern, with its own %, _ and backslash matched literally. */
    static String likePattern(String q) {
        return "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** A BetPage from `size + 1` rows: the extra row only says there's more. */
    private static Map<String, Object> page(List<JsonNode> rows, int size) {
        List<JsonNode> items = rows.size() > size ? rows.subList(0, size) : rows;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("nextCursor", rows.size() > size ? Cursor.of(items.getLast()).encode() : null);
        return body;
    }

    /** Opaque page position: the last bet's creation time and id, base64url-encoded. */
    private record Cursor(OffsetDateTime createdAt, UUID id) {
        static Cursor of(JsonNode bet) {
            return new Cursor(OffsetDateTime.parse(bet.path("createdAt").asText()),
                    UUID.fromString(bet.path("id").asText()));
        }

        static Cursor decode(String value) {
            String[] parts = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8).split("\\|", 2);
            if (parts.length != 2) throw new IllegalArgumentException("cursor");
            try {
                return new Cursor(OffsetDateTime.parse(parts[0]), UUID.fromString(parts[1]));
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("cursor", invalid);
            }
        }

        String encode() {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString((createdAt + "|" + id).getBytes(StandardCharsets.UTF_8));
        }
    }

    private ReadResult read(Jwt jwt, UUID tableId, UUID betId) {
        return read(jwt, new Filter(tableId, betId, null, null, false, null, null, null, null));
    }

    /**
     * One projection for every bet read, so privacy rules (other picks hidden while Active) live in one place.
     * Without a page limit, bets come oldest first; with one, newest first after the cursor.
     */
    private ReadResult read(Jwt jwt, Filter filter) {
        UUID userId = UUID.fromString(jwt.getSubject());
        String order = filter.limit() == null ? "bet.created_at, bet.id" : "bet.created_at DESC, bet.id DESC";
        // Only present when asked for: as "? IS NULL OR status = ?" a cached generic plan can't use the status index
        // and reads every bet at each table to find a page of Active ones.
        String status = filter.status() == null ? "" : "AND bet.status = ?::text";
        // The same: only present for a search. It filters the per-table page reads above, so a search stays bounded by
        // your tables' bets in that status, read through their index (never a scan of every bet).
        String search = filter.search() == null ? "" : """
                AND (bet.question ILIKE ?::text ESCAPE '\\' OR EXISTS (
                     SELECT 1 FROM bet_participants searched JOIN users player ON player.id = searched.user_id
                     WHERE searched.bet_id = bet.id AND player.username::text ILIKE ?::text ESCAPE '\\'))""";
        ReadResult read = jdbc.query("""
                WITH viewer AS (SELECT ?::uuid AS id)
                SELECT EXISTS (
                    SELECT 1 FROM table_members m JOIN tables t ON t.id = m.table_id
                    WHERE m.user_id = viewer.id AND t.id = ?::uuid AND t.archived_at IS NULL
                ) AS table_accessible,
                CASE WHEN b.id IS NULL THEN NULL ELSE
                    jsonb_build_object(
                        'id', b.id, 'tableId', b.table_id, 'proposerId', b.proposer_id,
                        'modeId', b.mode, 'config', b.config, 'question', b.question,
                        'choices', b.choices, 'wagerCents', b.wager_cents, 'forFun', b.is_4fun,
                        'status', b.status, 'locksAt', b.locks_at, 'createdAt', b.created_at,
                        'resultFinal', %7$s,
                        -- Leaves in the exit window stay counted until lock, so nobody sees them one by one.
                        'pickCount', (SELECT count(*) FROM picks p WHERE p.bet_id = b.id)
                            + (SELECT count(*) FROM bet_participants bp
                               WHERE bp.bet_id = b.id AND bp.left_in_exit),
                        'myPick', own.choice,
                        'myParticipation', CASE WHEN own.choice IS NOT NULL THEN 'picked'
                            WHEN EXISTS (SELECT 1 FROM bet_participants bp
                                         WHERE bp.bet_id = b.id AND bp.user_id = viewer.id) THEN 'no_guess'
                            ELSE 'not_joined' END,
                        -- Who's in is public from the start; which side each picked stays private until lock
                        -- (owner decision, 2026-11-24).
                        'participantIds', (SELECT COALESCE(jsonb_agg(bp.user_id ORDER BY bp.participation_order),
                                                           '[]'::jsonb)
                            FROM bet_participants bp WHERE bp.bet_id = b.id)
                    ) || jsonb_strip_nulls(jsonb_build_object(
                        -- A finished card game's "Run it back": its rematch, if someone started one.
                        'rematch', (SELECT jsonb_build_object('id', r.id, 'status', r.status, 'locksAt', r.locks_at,
                                        'joined', EXISTS (SELECT 1 FROM card_players cp
                                                          WHERE cp.bet_id = r.id AND cp.user_id = viewer.id))
                            FROM bets r WHERE r.rematch_of = b.id),
                        -- An open pick bet: when its exit window ends (BetLockService.EXIT_SECONDS).
                        'leaveUntil', CASE WHEN b.status = 'ACTIVE' AND b.mode NOT IN ('jackblack', 'holdem')
                            THEN b.locks_at + %6$s END,
                        'gameId', b.game_id, 'baseline', b.baseline,
                        'includesOvertime', b.includes_overtime, 'settledBy', b.settler_rule,
                        'overriddenBy', b.overridden_by, 'overriddenAt', b.overridden_at
                    )) ||
                    CASE WHEN b.status = 'ACTIVE' THEN '{}'::jsonb ELSE
                        jsonb_build_object(
                            -- One wager per person with a pick, none in a 4fun bet: known from lock, like the picks.
                            'potCents', CASE WHEN b.is_4fun THEN 0 ELSE b.wager_cents * (
                                SELECT count(*) FROM bet_participants bp JOIN picks p
                                  ON p.bet_id = bp.bet_id AND p.user_id = bp.user_id WHERE bp.bet_id = b.id) END,
                            'picks', (SELECT COALESCE(jsonb_agg(
                                jsonb_build_object('userId', bp.user_id, 'choice', p.choice)
                                ORDER BY bp.participation_order), '[]'::jsonb)
                                FROM bet_participants bp JOIN picks p
                                  ON p.bet_id = bp.bet_id AND p.user_id = bp.user_id WHERE bp.bet_id = b.id)
                        ) || jsonb_strip_nulls(jsonb_build_object(
                            'lockedAt', b.locked_at))
                    END ||
                    CASE WHEN b.status IN ('SETTLED', 'WASHED') THEN
                        jsonb_strip_nulls(jsonb_build_object(
                            'closedAt', b.closed_at,
                            'calledBy', b.called_by, 'winningChoice', b.winning_choice,
                            'washReason', b.wash_reason
                        )) || jsonb_build_object('deltasCents', (
                            SELECT COALESCE(jsonb_object_agg(d.user_id::text, d.amount), '{}'::jsonb)
                            FROM (SELECT user_id, sum(delta_cents) AS amount FROM ledger_entries
                                  WHERE bet_id = b.id GROUP BY user_id HAVING sum(delta_cents) <> 0) d
                        ))
                    ELSE '{}'::jsonb END
                END AS bet
                FROM viewer
                LEFT JOIN LATERAL (
                    -- A page per table, then the page across them (docs/site/adr/0007-home-feed-reads.md): each
                    -- table reads at most `limit` rows from (table_id, [status,] created_at, id), so the cost grows
                    -- with how many tables you're at, never with how much history they hold.
                    SELECT bet.* FROM table_members m
                    JOIN tables t ON t.id = m.table_id AND t.archived_at IS NULL
                    CROSS JOIN LATERAL (
                        SELECT bet.* FROM bets bet
                        WHERE bet.table_id = m.table_id
                          AND (?::uuid IS NULL OR bet.id = ?::uuid)
                          %2$s
                          %5$s
                          AND (NOT ?::boolean OR bet.status IN ('ACTIVE', 'PENDING')
                               OR bet.id IN (SELECT waiting.id FROM bets waiting
                                             WHERE waiting.table_id = m.table_id AND waiting.status = 'SETTLED'
                                               AND NOT waiting.is_4fun
                                               AND waiting.closed_at > COALESCE((
                                                   SELECT max(ts.created_at) FROM table_sessions ts
                                                   WHERE ts.table_id = m.table_id), '-infinity')
                                             ORDER BY waiting.closed_at DESC, waiting.id DESC
                                             LIMIT %3$d))
                          AND (?::uuid IS NULL OR bet.proposer_id = ?::uuid OR EXISTS (
                               SELECT 1 FROM bet_participants involved
                               WHERE involved.bet_id = bet.id AND involved.user_id = ?::uuid
                                 AND (bet.status <> 'ACTIVE' OR involved.user_id = viewer.id)))
                          AND (?::timestamptz IS NULL OR (bet.created_at, bet.id) < (?::timestamptz, ?::uuid))
                        ORDER BY %1$s
                        LIMIT ?::int
                    ) bet
                    WHERE m.user_id = viewer.id AND (?::uuid IS NULL OR m.table_id = ?::uuid)
                    ORDER BY %1$s
                    LIMIT ?::int
                ) b ON true
                LEFT JOIN picks own ON own.bet_id = b.id AND own.user_id = viewer.id
                -- Stated again: the joins above may return rows in any order.
                ORDER BY %4$s
                """.formatted(order, status, LIVE_RESOLVED, order.replace("bet.", "b."), search,
                        BetLockService.EXIT_INTERVAL, TablePoints.RESULT_FINAL), rs -> {
                    if (!rs.next()) return new ReadResult(false, List.of());
                    boolean accessible = rs.getBoolean("table_accessible");
                    List<JsonNode> bets = new ArrayList<>();
                    do {
                        String value = rs.getString("bet");
                        if (value != null) bets.add(parseBet(value));
                    } while (rs.next());
                    return new ReadResult(accessible, bets);
                }, Stream.of(Stream.of(userId, filter.tableId(), filter.betId(), filter.betId()),
                        Stream.ofNullable(filter.status()),
                        Stream.ofNullable(filter.search()), Stream.ofNullable(filter.search()),
                        Stream.of(filter.live(), filter.involving(), filter.involving(), filter.involving(),
                                filter.afterCreatedAt(), filter.afterCreatedAt(), filter.afterId(), filter.limit(),
                                filter.tableId(), filter.tableId(), filter.limit()))
                .flatMap(args -> args).toArray());
        // After the query has given its connection back: capabilities run queries of their own, and taking a second
        // connection while holding the first deadlocks the pool under load (every request holding one, waiting for
        // another).
        return new ReadResult(read.tableAccessible(), capabilities.add(userId, read.bets()));
    }

    private JsonNode parseBet(String value) {
        try {
            JsonNode bet = json.readTree(value);
            JsonNode deltas = bet.path("deltasCents");
            if (deltas.isObject()) {
                deltas.elements().forEachRemaining(delta -> {
                    if (!delta.canConvertToLong()) throw new IllegalStateException("Bet delta exceeds long range");
                });
            }
            return bet;
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot read bet projection", exception);
        }
    }

    private static ResponseEntity<Map<String, String>> badRequest(String message) {
        return error(400, "bad_request", message);
    }

    private static ResponseEntity<Map<String, String>> notFound() {
        return error(404, "not_found", "Bet or table not found.");
    }

    private record ReadResult(boolean tableAccessible, List<JsonNode> bets) {}

    private record Filter(UUID tableId, UUID betId, String status, String search, boolean live, UUID involving,
                          OffsetDateTime afterCreatedAt, UUID afterId, Integer limit) {}
}
