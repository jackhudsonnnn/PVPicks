package com.p2picks.app.bets;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.settlement.DebtQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The proposal steps every bet mode shares (domain rules, "Propose"): lock and recheck the account, session, table
 * and membership; claim the retry key; check betting settings and the debt cap; insert the Active bet with a
 * database-assigned deadline and its outbox event. Modes supply only the validated bet row.
 */
@Component
public class BetProposalWriter {
    /** {@code betId} is the new bet (or the replayed one) when the write succeeded. */
    public record Result(WriteOutcome outcome, UUID betId) {}

    /**
     * Which table switch, if any, the mode answers to beyond "hosts only bets": U2Pick, a card game's access, or for a
     * sports bet its mode and league (the Bet types setting).
     */
    record Gate(Kind kind, String mode, String league) {
        enum Kind { NONE, U2PICK, JACKBLACK, HOLDEM, SPORTS }

        /** What the proposer is told when their points limit can't cover what the bet holds against it. */
        String debtCapMessage() {
            return switch (kind) {
                case JACKBLACK -> "Your points limit can't cover this game's worst case. Lower the ante or choose safer rules.";
                case HOLDEM -> "Your points limit can't cover losing your 10-big-blind stack every hand. Lower the big blind.";
                default -> "This proposal would put you past your points limit.";
            };
        }

        static final Gate NONE = new Gate(Kind.NONE, null, null);
        static final Gate U2PICK = new Gate(Kind.U2PICK, null, null);
        static final Gate JACKBLACK = new Gate(Kind.JACKBLACK, null, null);
        static final Gate HOLDEM = new Gate(Kind.HOLDEM, null, null);

        /** A sports bet in {@code mode} on a game in {@code league} (NBA, NFL). */
        static Gate sports(String mode, String league) {
            return new Gate(Kind.SPORTS, mode, league);
        }
    }

    /**
     * A validated bet to insert. {@code lockBy} is the latest moment picks may lock (a game's start); the deadline
     * is the pick window's end or {@code lockBy}, whichever is first, ignoring a {@code lockBy} already past.
     */
    record NewBet(String mode, String gameId, String configJson, String question, String choicesJson,
                  long wagerCents, boolean forFun, int durationSec, String settlerRule, Boolean includesOvertime,
                  Instant lockBy, long riskCents) {
        NewBet {
            Objects.requireNonNull(mode, "mode");
            if (wagerCents < 0 || (!forFun && !ProposalLimits.wagerAllowed(wagerCents))) {
                throw new IllegalArgumentException("Invalid wager");
            }
            if (riskCents < 0) throw new IllegalArgumentException("Invalid risk");
            if (!ProposalLimits.windowAllowed(durationSec)) throw new IllegalArgumentException("Invalid pick window");
        }

        /** A bet whose proposer risks its wager (every mode but Jackblack, where each player risks their worst case). */
        NewBet(String mode, String gameId, String configJson, String question, String choicesJson, long wagerCents,
                boolean forFun, int durationSec, String settlerRule, Boolean includesOvertime, Instant lockBy) {
            this(mode, gameId, configJson, question, choicesJson, wagerCents, forFun, durationSec, settlerRule,
                    includesOvertime, lockBy, wagerCents);
        }
    }

    static class DebtCapExceeded extends Refusal {
        DebtCapExceeded(String message) {
            super(409, "debt_cap_exceeded", message);
        }
    }

    private final BetLiveStats liveStats;
    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final DebtQuery debt;
    private final Outbox outbox;

    BetProposalWriter(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            DebtQuery debt, Outbox outbox, BetLiveStats liveStats) {
        this.liveStats = liveStats;
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.debt = debt;
        this.outbox = outbox;
    }

    /**
     * Creates the bet. {@code bet} is built only after the retry key is claimed as new, so mode checks that depend on
     * live data (a game's status) see the state at creation; it may throw {@link IllegalArgumentException} or
     * {@link ModeUnavailable} to refuse.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result create(Jwt jwt, UUID tableId, String key, String operation, String fingerprint, Gate gate,
            Supplier<NewBet> bet) {
        if (!IdempotencyGuard.validKey(key)) throw new IllegalArgumentException("Invalid idempotency key");
        Objects.requireNonNull(tableId, "tableId");
        UUID actor = UUID.fromString(jwt.getSubject());
        if (!authentication.lockActive(jwt)) return failure(WriteOutcome.UNAUTHORIZED);
        if (!"PLAYER".equals(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, actor))) {
            return failure(WriteOutcome.FORBIDDEN);
        }
        List<Settings> tables = jdbc.query("""
                SELECT hosts_only_bets, u2pick_enabled, jackblack_access, holdem_access, sports_modes_off, leagues_off
                FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> new Settings(rs.getBoolean("hosts_only_bets"),
                        rs.getBoolean("u2pick_enabled"), rs.getString("jackblack_access"),
                        rs.getString("holdem_access"), List.of((String[]) rs.getArray("sports_modes_off").getArray()),
                        List.of((String[]) rs.getArray("leagues_off").getArray())), tableId);
        if (tables.isEmpty()) return failure(WriteOutcome.NOT_FOUND);
        List<Member> members = jdbc.query("""
                SELECT role, can_bet FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> new Member(rs.getString("role"), rs.getBoolean("can_bet")), tableId, actor);
        if (members.isEmpty()) return failure(WriteOutcome.NOT_FOUND);
        Member member = members.getFirst();
        if (!member.canBet()) return failure(WriteOutcome.FORBIDDEN);

        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, operation, fingerprint,
                IdempotencyGuard.SuccessStatus.CREATED);
        if (claim == IdempotencyGuard.Claim.CONFLICT) return failure(WriteOutcome.CONFLICT);
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            UUID betId = idempotency.responseReference(actor, key, operation);
            return new Result(WriteOutcome.REPLAYED, betId);
        }
        Settings settings = tables.getFirst();
        boolean host = member.role().equals("HOST");
        boolean gated = switch (gate.kind()) {
            case NONE -> false;
            case SPORTS -> settings.sportsModesOff().contains(gate.mode())
                    || settings.leaguesOff().contains(gate.league());
            case U2PICK -> !settings.u2pickEnabled();
            case JACKBLACK -> settings.jackblackAccess().equals("off")
                    || (settings.jackblackAccess().equals("hosts") && !host);
            case HOLDEM -> settings.holdemAccess().equals("off")
                    || (settings.holdemAccess().equals("hosts") && !host);
        };
        if (gated || (settings.hostsOnlyBets() && !host)) {
            idempotency.discardNewClaim(actor, key);
            return failure(WriteOutcome.FORBIDDEN);
        }
        NewBet row = bet.get();
        if (!debt.canRiskForLockedUser(actor, row.riskCents(), row.forFun())) throw new DebtCapExceeded(gate.debtCapMessage());
        UUID betId = UUID.randomUUID();
        jdbc.update("""
                WITH stamp AS MATERIALIZED (SELECT clock_timestamp() AS at)
                INSERT INTO bets (id, table_id, proposer_id, mode, game_id, config, question, choices,
                                  wager_cents, is_4fun, locks_at, created_at, settler_rule, includes_overtime)
                SELECT ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?, ?,
                       CASE WHEN ?::timestamptz > stamp.at
                            THEN LEAST(stamp.at + (? * interval '1 second'), ?::timestamptz)
                            ELSE stamp.at + (? * interval '1 second') END,
                       stamp.at, ?, ? FROM stamp
                """, betId, tableId, actor, row.mode(), row.gameId(), row.configJson(), row.question(),
                row.choicesJson(), row.wagerCents(), row.forFun(),
                row.lockBy() == null ? null : Timestamp.from(row.lockBy()), row.durationSec(),
                row.lockBy() == null ? null : Timestamp.from(row.lockBy()), row.durationSec(),
                row.settlerRule(), row.includesOvertime());
        // The numbers a sports bet follows, as they were when it was proposed (ticket Details, "Live stats").
        if (row.gameId() != null) liveStats.capture(betId, "proposed");
        outbox.append(OutboxEvent.BET_CREATED, betId, Map.of("tableId", tableId, "betId", betId));
        idempotency.saveResponseReference(actor, key, operation, betId);
        return new Result(WriteOutcome.DONE, betId);
    }

    /** A mode can't be proposed right now (its game is over or unknown); rolls the proposal back. */
    static class ModeUnavailable extends Refusal {
        ModeUnavailable() {
            super(409, "game_unavailable", "That game is over, so it can't take new bets.");
        }
    }

    private static Result failure(WriteOutcome outcome) {
        return new Result(outcome, null);
    }

    private record Settings(boolean hostsOnlyBets, boolean u2pickEnabled, String jackblackAccess,
            String holdemAccess, List<String> sportsModesOff, List<String> leaguesOff) {}

    private record Member(String role, boolean canBet) {}
}
