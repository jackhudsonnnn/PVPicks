package com.p2picks.app.bets;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.chat.ChatMessageWriter;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.PostgresText;
import com.p2picks.app.security.MutationAuthentication;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A host's final say on a sports bet (domain rules, "Sports outcomes and host overrides"): wash it, or set its result
 * to one of its choices, while it's Active, Pending, or resolved and not yet in a standing. An Active bet locks
 * first. Corrections append compensating ledger entries. The server doesn't ask for a reason. Each override is
 * recorded on the bet and posted in chat, naming the host.
 */
@Service
class HostOverrideService {
    static class ResultFinal extends Refusal {
        ResultFinal() {
            super(409, "result_final", "This result is in the table's standings now, so it's final.");
        }
    }

    /** Owner decision, 2026-12-22: a result that can't move anyone's points isn't the host's to set. */
    static class NothingToChange extends Refusal {
        NothingToChange() {
            super(409, "result_cannot_change_points",
                    "No result can change anyone's points on this bet, so there's nothing to set.");
        }
    }

    static class InvalidChoice extends Refusal {
        InvalidChoice() {
            super(400, "invalid_choice", "That result isn't one of the bet's choices.");
        }
    }

    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final SportsBetLoader loader;
    private final BetLockService locks;
    private final BetResolutionWriter writer;
    private final ChatMessageWriter chat;

    HostOverrideService(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            SportsBetLoader loader, BetLockService locks, BetResolutionWriter writer, ChatMessageWriter chat) {
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.loader = loader;
        this.locks = locks;
        this.writer = writer;
        this.chat = chat;
    }

    @Transactional
    public WriteOutcome override(Jwt jwt, UUID betId, String winningChoice, String key) {
        if (!IdempotencyGuard.validKey(key)) throw new IllegalArgumentException("Invalid idempotency key");
        if (winningChoice != null && !PostgresText.valid(winningChoice)) throw new InvalidChoice();
        UUID actor = UUID.fromString(jwt.getSubject());
        List<UUID> affected = loader.affectedUsers(betId);
        Map<UUID, String> locked = authentication.lockActiveWithTargets(jwt, affected == null ? List.of() : affected);
        if (!"PLAYER".equals(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, actor))) {
            throw BetRefusals.forbidden();
        }
        if (affected == null) throw BetRefusals.notFound();
        SportsBetLoader.Loaded bet = loader.load(betId, new HashSet<>(locked.keySet()));
        if (bet == null) throw BetRefusals.notFound();
        String role = jdbc.query("SELECT role FROM table_members WHERE table_id = ? AND user_id = ?",
                (rs, row) -> rs.getString("role"), bet.bet().tableId(), actor).stream().findFirst().orElse(null);
        if (role == null) throw BetRefusals.notFound();
        if (!role.equals("HOST") || !SportsProposalService.MODES.contains(bet.mode())) throw BetRefusals.forbidden();

        String request = betId + "|" + (winningChoice == null ? "wash" : "choice:" + winningChoice);
        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, "bet.override.v1", request);
        if (claim == IdempotencyGuard.Claim.REPLAY) return WriteOutcome.REPLAYED;
        if (bet.resultFinal()) throw new ResultFinal();
        if (winningChoice != null && !bet.terms().choices().contains(winningChoice)) throw new InvalidChoice();
        // Washing a bet still taking picks stays the host's call (cancelling a mistake); any other result has to be
        // able to move points.
        boolean wasActive = bet.status().equals("ACTIVE");
        boolean cancelling = wasActive && winningChoice == null;
        // 4fun is public, so it can be refused before anything changes.
        if (!cancelling && is4fun(betId)) throw new NothingToChange();
        if (wasActive) {
            locks.lockNow(betId);
            bet = loader.load(betId, new HashSet<>(locked.keySet()));
        }
        if (!cancelling && !couldMovePoints(betId)) {
            // Picks were hidden until this lock: a refusal here would roll the lock back and tell the host how the
            // table picked. The lock stands instead (it has washed the bet, as it would at its own lock).
            if (wasActive) return WriteOutcome.DONE;
            throw new NothingToChange();
        }
        boolean correction = !bet.status().equals("PENDING");
        writer.apply(bet.bet(), winningChoice, winningChoice == null ? "Washed by the host" : null, actor, correction);
        jdbc.update("UPDATE bets SET overridden_by = ?, overridden_at = clock_timestamp() WHERE id = ?", actor, betId);
        String question = jdbc.queryForObject("SELECT question FROM bets WHERE id = ?", String.class, betId);
        chat.attributedSystem(bet.bet().tableId(), "A host " + (winningChoice == null
                ? "washed “" + question + "”" : "set “" + question + "” to " + winningChoice), "bet_override", actor);
        return WriteOutcome.DONE;
    }

    /**
     * Whether any result could move points: not a 4fun bet, and its picks split between at least two choices. One
     * player, or everyone on one side, washes whatever happens (owner decision, 2026-12-22).
     */
    private boolean is4fun(UUID betId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT is_4fun FROM bets WHERE id = ?", Boolean.class, betId));
    }

    private boolean couldMovePoints(UUID betId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT b.is_4fun AND (SELECT count(DISTINCT p.choice) FROM bet_participants bp
                                          JOIN picks p ON p.bet_id = bp.bet_id AND p.user_id = bp.user_id
                                          WHERE bp.bet_id = b.id) >= 2
                FROM bets b WHERE b.id = ?
                """, Boolean.class, betId));
    }
}
