package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.shared.kernel.Money;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** What the viewer may do with each bet they read: flags the client renders instead of re-deriving the rules. */
@Component
class ViewerCapabilities {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CardGameModes cardGames;

    ViewerCapabilities(JdbcTemplate jdbc, ObjectMapper json, CardGameModes cardGames) {
        this.jdbc = jdbc;
        this.json = json;
        this.cardGames = cardGames;
    }

    private record Member(UUID userId, boolean host, boolean eligible, boolean canBet) {}

    /**
     * Adds what the viewer may do with each bet, using the same rules the mutations enforce: `viewerCanCall` (call
     * a Pending U2Pick's result, per its settler rule) and `viewerCanOverride` (a host on a sports bet before points
     * are settled), `viewerCanJoin` (pick or take a seat now) and `viewerCanRematch` (run a finished card game back, or
     * join the rematch running), `viewerCanVote` and `myVote` (thumbs, {@link BetVoteService}). The client only renders these; the writes still check everything.
     */
    List<JsonNode> add(UUID viewer, List<JsonNode> bets) {
        if (bets.isEmpty()) return List.of();
        // Most rules only ask about the viewer, so the page needs their own membership at each table. Only "anyone
        // not in the pot" also asks whether every eligible member is in, so only those tables load everyone (a
        // page of 30 tables of 500 would otherwise read 15,000 rows for two flags).
        Set<String> tableIds = new HashSet<>();
        Set<String> everyone = new HashSet<>();
        for (JsonNode bet : bets) {
            tableIds.add(bet.path("tableId").asText());
            if (callable(bet) && bet.path("settledBy").asText().equalsIgnoreCase("NON_PARTICIPANTS")) {
                everyone.add(bet.path("tableId").asText());
            }
        }
        Map<String, List<Member>> members = new HashMap<>();
        jdbc.query("""
                SELECT m.table_id, m.user_id, m.role, m.can_bet, u.status, u.role AS account_role
                FROM table_members m JOIN users u ON u.id = m.user_id
                WHERE m.table_id = ANY (?::uuid[]) AND (m.user_id = ? OR m.table_id = ANY (?::uuid[]))
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> members
                .computeIfAbsent(rs.getString("table_id"), ignored -> new ArrayList<>())
                .add(new Member(rs.getObject("user_id", UUID.class), rs.getString("role").equals("HOST"),
                        rs.getString("status").equals("ACTIVE") && rs.getString("account_role").equals("PLAYER"),
                        rs.getBoolean("can_bet"))),
                (Object) tableIds.toArray(String[]::new), viewer, (Object) everyone.toArray(String[]::new));
        // Thumbs: the bets on this page the viewer is in, open or ended within the voting days, and their own vote.
        Map<String, Integer> votable = new HashMap<>();
        jdbc.query("""
                SELECT b.id, coalesce(v.vote, 0) AS vote
                FROM bets b JOIN bet_participants p ON p.bet_id = b.id AND p.user_id = ?
                LEFT JOIN bet_votes v ON v.bet_id = b.id AND v.user_id = p.user_id
                WHERE b.id = ANY (?::uuid[])
                  AND (b.closed_at IS NULL OR b.closed_at > now() - make_interval(days => ?))
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> votable.put(rs.getString("id"),
                        rs.getInt("vote")), viewer,
                (Object) bets.stream().map(bet -> bet.path("id").asText()).toArray(String[]::new),
                BetVoteService.VOTE_DAYS);
        OffsetDateTime now = OffsetDateTime.now();
        List<JsonNode> result = new ArrayList<>();
        for (JsonNode bet : bets) {
            ObjectNode withFlags = ((ObjectNode) bet).deepCopy();
            List<Member> atTable = members.getOrDefault(bet.path("tableId").asText(), List.of());
            Member me = atTable.stream().filter(member -> member.userId().equals(viewer)).findFirst().orElse(null);
            boolean host = me != null && me.host();
            boolean canBet = me != null && me.canBet();
            withFlags.put("viewerCanCall", canCall(bet, viewer, atTable));
            withFlags.put("viewerCanOverride", host
                    && SportsProposalService.MODES.contains(bet.path("modeId").asText())
                    && !bet.path("resultFinal").asBoolean() && couldMovePoints(bet));
            withFlags.put("viewerCanJoin", canBet && canJoin(bet, viewer, now));
            withFlags.put("viewerCanRematch", canBet && canRematch(bet));
            Integer vote = votable.get(bet.path("id").asText());
            withFlags.put("viewerCanVote", vote != null);
            if (vote != null && vote != 0) withFlags.put("myVote", vote > 0 ? "up" : "down");
            ObjectNode ifWin = ifWin(bet, viewer);
            if (ifWin != null) withFlags.set("viewerIfWin", ifWin);
            result.add(withFlags);
        }
        return List.copyOf(result);
    }

    /**
     * What the viewer's side winning would do for them on a locked bet they picked in (owner decision, 2026-12-09):
     * `upCents`, exactly what settling would pay them (the same calculator, leftover cents included), or `washes` when
     * it would wash (everyone on one side). Null for 4fun bets, card games, before lock and without a pick.
     */
    private ObjectNode ifWin(JsonNode bet, UUID viewer) {
        JsonNode mine = bet.path("myPick");
        if (!bet.path("status").asText().equals("PENDING") || !mine.isTextual() || bet.path("forFun").asBoolean()
                || !bet.path("picks").isArray()) {
            return null;
        }
        List<String> choices = new ArrayList<>();
        bet.path("choices").forEach(choice -> choices.add(choice.asText()));
        List<PayoutCalculator.Participant> players = new ArrayList<>();
        bet.path("picks").forEach(pick -> players.add(new PayoutCalculator.Participant(
                UUID.fromString(pick.path("userId").asText()), pick.path("choice").asText())));
        PayoutCalculator.Result result;
        try {
            result = PayoutCalculator.settle(UUID.fromString(bet.path("id").asText()), players,
                    new Money(bet.path("wagerCents").asLong()), false, choices, mine.asText());
        } catch (IllegalArgumentException notAPickBet) {
            return null;
        }
        ObjectNode ifWin = json.createObjectNode();
        if (result instanceof PayoutCalculator.Result.Resolved resolved) {
            Money up = resolved.deltas().get(viewer);
            ifWin.put("upCents", up == null ? 0 : up.cents());
        } else {
            ifWin.put("washes", true);
        }
        return ifWin;
    }

    /** A Pending U2Pick with a settler rule: the only bets someone can call. */
    private static boolean callable(JsonNode bet) {
        return bet.path("modeId").asText().equals("u2pick")
                && bet.path("status").asText().equals("PENDING") && bet.path("settledBy").isTextual();
    }

    /** `atTable` holds at least the viewer's own membership, and every member for the non-participants rule. */
    private static boolean canCall(JsonNode bet, UUID viewer, List<Member> atTable) {
        if (!callable(bet)) return false;
        Set<UUID> eligible = new HashSet<>();
        Set<UUID> hosts = new HashSet<>();
        for (Member member : atTable) {
            if (!member.eligible()) continue;
            eligible.add(member.userId());
            if (member.host()) hosts.add(member.userId());
        }
        Set<UUID> inPot = new HashSet<>();
        bet.path("picks").forEach(pick -> inPot.add(UUID.fromString(pick.path("userId").asText())));
        U2PickSettler.Rule rule = U2PickSettler.Rule.valueOf(bet.path("settledBy").asText().toUpperCase(Locale.ROOT));
        return U2PickSettler.canSettle(rule, viewer, UUID.fromString(bet.path("proposerId").asText()), eligible,
                hosts, inPot);
    }

    /**
     * Whether the viewer can get into this bet now: it's open and its window hasn't closed, and they haven't picked
     * yet (a pick bet) or aren't seated and there's a free seat (a card game). The viewer may bet at the table.
     */
    private boolean canJoin(JsonNode bet, UUID viewer, OffsetDateTime now) {
        if (!bet.path("status").asText().equals("ACTIVE")
                || !OffsetDateTime.parse(bet.path("locksAt").asText()).isAfter(now)) {
            return false;
        }
        if (!cardGames.isCardGame(bet.path("modeId").asText())) {
            return bet.path("myParticipation").asText().equals("not_joined");
        }
        JsonNode seated = bet.path("participantIds");
        for (JsonNode id : seated) if (id.asText().equals(viewer.toString())) return false;
        return seated.size() < bet.path("config").path("maxPlayers").asInt();
    }

    /** A finished card game with no rematch yet, or one still taking players that the viewer isn't in. */
    private boolean canRematch(JsonNode bet) {
        if (!cardGames.isCardGame(bet.path("modeId").asText())) return false;
        String status = bet.path("status").asText();
        if (!status.equals("SETTLED") && !status.equals("WASHED")) return false;
        JsonNode rematch = bet.path("rematch");
        return rematch.isMissingNode()
                || rematch.path("status").asText().equals("ACTIVE") && !rematch.path("joined").asBoolean();
    }

    /**
     * Whether a result could still move points, as {@link HostOverrideService} checks: not 4fun, and once picks are
     * known (from lock), split between at least two choices. Open, the picks are hidden, so it's offered and the write
     * decides (owner decision, 2026-12-22).
     */
    private static boolean couldMovePoints(JsonNode bet) {
        if (bet.path("forFun").asBoolean()) return false;
        JsonNode picks = bet.path("picks");
        if (!picks.isArray()) return bet.path("status").asText().equals("ACTIVE");
        Set<String> sides = new HashSet<>();
        picks.forEach(pick -> sides.add(pick.path("choice").asText()));
        return sides.size() >= 2;
    }
}
