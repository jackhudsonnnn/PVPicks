package com.p2picks.app.sports;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores each player's current injury report ({@code player_injuries}). A refresh pages through the league's whole
 * list; when it finishes, reports for that league not seen since it began are dropped (the player is off the list:
 * available again). Reports for players we don't store are skipped.
 */
@Service
public class InjurySync {
    private final JdbcTemplate jdbc;

    InjurySync(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void recordPage(League league, List<FeedInjury> injuries, Instant refreshStartedAt, Instant now,
            boolean finished) {
        for (FeedInjury injury : injuries) {
            if (injury.league() != league) throw new IllegalArgumentException("Injury from another league");
            jdbc.update("""
                    INSERT INTO player_injuries (player_id, status, note, return_date, reported_at, updated_at)
                    SELECT p.id, ?, ?, ?, ?, ? FROM players p WHERE p.id = ?
                    ON CONFLICT (player_id) DO UPDATE SET status = EXCLUDED.status, note = EXCLUDED.note,
                        return_date = EXCLUDED.return_date, reported_at = EXCLUDED.reported_at,
                        updated_at = EXCLUDED.updated_at
                    """, injury.status().name(), injury.note(),
                    injury.returnDate() == null ? null : Date.valueOf(injury.returnDate()),
                    injury.reportedAt() == null ? null : Timestamp.from(injury.reportedAt()), Timestamp.from(now),
                    league.name() + "-" + injury.playerProviderId());
        }
        if (!finished) return;
        jdbc.update("""
                DELETE FROM player_injuries i USING players p
                WHERE p.id = i.player_id AND p.league = ? AND i.updated_at < ?
                """, league.name(), Timestamp.from(refreshStartedAt));
    }
}
