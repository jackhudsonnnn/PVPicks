package com.p2picks.app.suggestions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.SuggestionLinks;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A proposal's claim on the suggested bet it was sent from: the viewer's own, served at this table, for the same mode,
 * and not sent before. Its terms may change (the ticket's Edit button opens the mode's setup filled in from it): a bet
 * whose game, config or overtime differ from what was served marks the suggestion edited, so a later ranking can tell
 * a suggestion sent as served from one reworked first. The wager and window are the ticket's own chips, not edits.
 * Asked inside the proposal's transaction, which holds the table's row, so two sends at one table can't both pass; the
 * unique index on {@code bets.suggestion_id} backs it.
 */
@Component
class SuggestionLinkCheck implements SuggestionLinks {
    static final String GONE = "That suggested bet isn't available anymore. Scroll on for another.";
    static final String SENT = "That suggested bet was already sent to this table.";
    static final String OTHER = "That suggested bet was for a different mode, so back out and set this one up from the mode list.";

    /** Numbers compare by value (a line read back as 220.50 is 220.5); everything else exactly. */
    private static final Comparator<JsonNode> SAME = (a, b) -> {
        if (a.isNumber() && b.isNumber()) return a.decimalValue().compareTo(b.decimalValue());
        return a.equals(b) ? 0 : 1;
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Learner learner;

    SuggestionLinkCheck(JdbcTemplate jdbc, ObjectMapper json, Learner learner) {
        this.jdbc = jdbc;
        this.json = json;
        this.learner = learner;
    }

    private record Row(String mode, String gameId, String config, Boolean includesOvertime, boolean sent) {}

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void claim(UUID suggestionId, UUID tableId, UUID userId, String mode, String gameId, String configJson,
            Boolean includesOvertime) {
        List<Row> rows = jdbc.query("""
                SELECT s.mode, s.game_id, s.terms -> 'config' AS config,
                       (s.terms ->> 'includesOvertime')::boolean AS includes_overtime,
                       EXISTS (SELECT 1 FROM bets b WHERE b.suggestion_id = s.id) AS sent
                FROM suggestions s WHERE s.id = ? AND s.table_id = ? AND s.viewer_id = ?
                """, (rs, row) -> new Row(rs.getString("mode"), rs.getString("game_id"), rs.getString("config"),
                        (Boolean) rs.getObject("includes_overtime"), rs.getBoolean("sent")),
                suggestionId, tableId, userId);
        if (rows.isEmpty()) throw Refusal.notFound(GONE);
        Row row = rows.getFirst();
        if (!row.mode().equals(mode)) throw new Refusal(409, "suggestion_mismatch", OTHER);
        if (row.sent()) throw new Refusal(409, "suggestion_sent", SENT);
        boolean edited = !Objects.equals(row.gameId(), gameId)
                || overtimeDiffers(row.includesOvertime(), includesOvertime) || !sameConfig(row.config(), configJson);
        if (edited) {
            jdbc.update("UPDATE suggestions SET edited = true WHERE id = ? AND table_id = ? AND viewer_id = ?",
                    suggestionId, tableId, userId);
        }
        learner.sent(suggestionId, tableId, userId, edited);
    }

    /** Only a mode with the overtime setting stores it on the bet; the others store null and have nothing to match. */
    private static boolean overtimeDiffers(Boolean served, Boolean sent) {
        return sent != null && !sent.equals(served);
    }

    private boolean sameConfig(String served, String sent) {
        try {
            JsonNode a = json.readTree(served == null ? "{}" : served);
            JsonNode b = json.readTree(sent == null ? "{}" : sent);
            return a.equals(SAME, b);
        } catch (JsonProcessingException unreadable) {
            return false;
        }
    }
}
