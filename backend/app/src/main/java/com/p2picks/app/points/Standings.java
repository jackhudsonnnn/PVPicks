package com.p2picks.app.points;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records standings (domain rules, "Starting points"): a member's result against the host since their last standing,
 * and the top-ups they had since then. Settle table and a table's deletion record one for every member at once (a
 * session); leaving and removal record the one member's. Each is computed in one statement from the ledger, the
 * top-ups and the earlier standings, so a result committed meanwhile is never lost: it lands in the next standing.
 *
 * <p>The caller holds the table row's lock ({@code FOR UPDATE}): every writer of standings and top-ups takes it, so two
 * standings for the same member can't both count the same results.
 */
@Component
public class Standings {
    /** Why a standing was recorded. */
    public enum Reason {
        SETTLE("settle"), LEFT("left"), REMOVED("removed"), CLOSED("closed");

        final String value;

        Reason(String value) {
            this.value = value;
        }
    }

    /** A member's unrecorded result and top-ups; reads {@code m} (table_members). */
    private static final String UNRECORDED = """
            COALESCE((SELECT sum(e.delta_cents) FROM ledger_entries e
                      WHERE e.table_id = m.table_id AND e.user_id = m.user_id), 0)
            - COALESCE((SELECT sum(s.net_cents) FROM standings s
                        WHERE s.table_id = m.table_id AND s.user_id = m.user_id), 0) AS net,
            COALESCE((SELECT sum(u.amount_cents) FROM top_ups u
                      WHERE u.table_id = m.table_id AND u.user_id = m.user_id), 0)
            - COALESCE((SELECT sum(s.top_ups_cents) FROM standings s
                        WHERE s.table_id = m.table_id AND s.user_id = m.user_id), 0) AS top_ups
            """;

    private final JdbcTemplate jdbc;

    Standings(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Records every current member's standing as one session (Settle table, or the table's deletion), which also
     * puts everyone back at the starting points. Returns the session's id.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID recordSession(UUID tableId, UUID hostId, Reason reason) {
        if (reason != Reason.SETTLE && reason != Reason.CLOSED) throw new IllegalArgumentException("Not a session");
        UUID sessionId = UUID.randomUUID();
        jdbc.update("INSERT INTO table_sessions (id, table_id, host_id) VALUES (?, ?, ?)", sessionId, tableId, hostId);
        jdbc.update("""
                INSERT INTO standings (id, table_id, user_id, host_id, session_id, reason, net_cents, top_ups_cents)
                SELECT gen_random_uuid(), ?, unrecorded.user_id, ?, ?, ?, unrecorded.net, unrecorded.top_ups
                FROM (SELECT m.user_id,
                """ + UNRECORDED + """
                      FROM table_members m WHERE m.table_id = ?) unrecorded
                """, tableId, hostId, sessionId, reason.value, tableId);
        return sessionId;
    }

    /**
     * Records one member's standing as they leave or are removed, while they're still a member. It's recorded even
     * when they're all even: it makes every result they were in final ({@link TablePoints#RESULT_FINAL}), so no
     * override can change a result of someone no longer here to have it recorded (fairness audit, 2026-12-22).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordMember(UUID tableId, UUID userId, Reason reason) {
        if (reason != Reason.LEFT && reason != Reason.REMOVED) throw new IllegalArgumentException("Not one member");
        jdbc.update("""
                INSERT INTO standings (id, table_id, user_id, host_id, reason, net_cents, top_ups_cents)
                SELECT gen_random_uuid(), ?, unrecorded.user_id,
                       (SELECT h.user_id FROM table_members h WHERE h.table_id = ? AND h.role = 'HOST'), ?,
                       unrecorded.net, unrecorded.top_ups
                FROM (SELECT m.user_id,
                """ + UNRECORDED + """
                      FROM table_members m WHERE m.table_id = ? AND m.user_id = ?) unrecorded
                """, tableId, tableId, reason.value, tableId, userId);
    }
}
