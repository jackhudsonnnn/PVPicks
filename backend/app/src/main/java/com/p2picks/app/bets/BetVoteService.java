package com.p2picks.app.bets;

import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.SuggestionRewards;
import com.p2picks.app.security.MutationAuthentication;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Thumbs on a bet (suggested bets, "Thumbs on the ticket"; owner, 2026-12-22): each participant's own up or down, from
 * joining until {@link #VOTE_DAYS} days after the bet ends. Only you see your vote; totals are only on the admin Bet
 * log. A vote on a bet sent from For you teaches the table's suggestions.
 */
@Service
class BetVoteService {
    static final int VOTE_DAYS = 7;
    static final String CLOSED = "Voting on this bet has closed.";
    static final String NOT_IN = "Join this bet to vote on it.";

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final ObjectProvider<SuggestionRewards> suggestions;

    BetVoteService(JdbcTemplate jdbc, MutationAuthentication authentication,
            ObjectProvider<SuggestionRewards> suggestions) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.suggestions = suggestions;
    }

    /** Sets your vote (-1 or 1) or clears it (0). Repeating it changes nothing. */
    @Transactional
    public void vote(org.springframework.security.oauth2.jwt.Jwt jwt, UUID betId, int vote) {
        authentication.lockActive(jwt);
        UUID viewer = UUID.fromString(jwt.getSubject());
        record Row(boolean member, boolean participant, boolean open) {}
        List<Row> rows = jdbc.query("""
                SELECT EXISTS (SELECT 1 FROM table_members m WHERE m.table_id = b.table_id AND m.user_id = ?) AS member,
                       EXISTS (SELECT 1 FROM bet_participants p WHERE p.bet_id = b.id AND p.user_id = ?) AS participant,
                       (b.closed_at IS NULL OR b.closed_at > now() - interval '""" + VOTE_DAYS + """
                 days') AS open
                FROM bets b WHERE b.id = ? FOR UPDATE OF b
                """, (rs, row) -> new Row(rs.getBoolean("member"), rs.getBoolean("participant"),
                        rs.getBoolean("open")), viewer, viewer, betId);
        if (rows.isEmpty() || !rows.getFirst().member()) throw Refusal.notFound("Bet not found.");
        Row row = rows.getFirst();
        if (!row.participant()) throw new Refusal(403, "not_a_participant", NOT_IN);
        if (!row.open()) throw new Refusal(409, "voting_closed", CLOSED);
        List<int[]> before = jdbc.query("SELECT vote, taught FROM bet_votes WHERE bet_id = ? AND user_id = ?",
                (rs, n) -> new int[] {rs.getInt("vote"), rs.getInt("taught")}, betId, viewer);
        int was = before.isEmpty() ? 0 : before.getFirst()[0];
        int taughtBefore = before.isEmpty() ? 0 : before.getFirst()[1];
        if (was == vote) return;
        SuggestionRewards rewards = suggestions.getIfAvailable();
        int taught = rewards == null ? 0 : rewards.voted(betId, viewer, taughtBefore, vote);
        if (vote == 0) {
            jdbc.update("DELETE FROM bet_votes WHERE bet_id = ? AND user_id = ?", betId, viewer);
        } else {
            jdbc.update("""
                    INSERT INTO bet_votes (bet_id, user_id, vote, taught) VALUES (?, ?, ?, ?)
                    ON CONFLICT (bet_id, user_id) DO UPDATE SET vote = excluded.vote, taught = excluded.taught,
                                                                updated_at = now()
                    """, betId, viewer, vote, taught);
        }
    }
}
