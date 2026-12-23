package com.p2picks.app.bets;

import com.p2picks.app.common.ProposeRules;
import com.p2picks.app.common.BetTypes;
import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.Refusal;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.Outbox;
import com.p2picks.app.common.OutboxEvent;
import com.p2picks.app.common.SuggestionLinks;
import com.p2picks.app.security.MutationAuthentication;
import com.p2picks.app.points.Amounts;
import com.p2picks.app.points.TablePoints;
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
 * and membership; claim the retry key; check betting settings and the points limit; insert the Active bet with a
 * database-assigned deadline and its outbox event. Modes supply only the validated bet row.
 */
@Component
public class BetProposalWriter {
    /** {@code betId} is the new bet (or the replayed one) when the write succeeded. */
    public record Result(WriteOutcome outcome, UUID betId) {}

    /**
     * The mode being proposed and, for a sports bet, its game's league: what {@link ProposeRules} checks beyond "hosts
     * only bets" (U2Pick, a card game's access, the Bet types setting).
     */
    record Gate(String mode, String league) {
        /** What the proposer is told when their points can't cover what the bet holds against them. */
        String shortfallMessage(TablePoints.Shortfall shortfall) {
            String free = "You have " + Amounts.points(shortfall.freeCents().max(java.math.BigInteger.ZERO))
                    + " free here";
            String needs = Amounts.points(shortfall.neededCents());
            return switch (mode) {
                case BetTypes.JACKBLACK -> free + "; this game's worst case needs " + needs
                        + ". Lower the ante or choose safer rules.";
                case BetTypes.HOLDEM -> free + "; losing your 10-big-blind stack every hand needs " + needs
                        + ". Lower the big blind.";
                default -> shortfall.message();
            };
        }

        static final Gate U2PICK = new Gate(BetTypes.U2PICK, null);
        static final Gate JACKBLACK = new Gate(BetTypes.JACKBLACK, null);
        static final Gate HOLDEM = new Gate(BetTypes.HOLDEM, null);

        /** A sports bet in {@code mode} on a game in {@code league} (NBA, NFL). */
        static Gate sports(String mode, String league) {
            return new Gate(mode, league);
        }
    }

    /**
     * A validated bet to insert. {@code lockBy} is the latest moment picks may lock (a game's start); the deadline
     * is the pick window's end or {@code lockBy} less the exit window, whichever is first, so a bet on a game that
     * hasn't started locks before it does. A {@code lockBy} that close or already past is ignored.
     */
    record NewBet(String mode, String gameId, String configJson, String question, String choicesJson,
                  long wagerCents, int durationSec, String settlerRule, Boolean includesOvertime,
                  Instant lockBy, long riskCents) {
        NewBet {
            Objects.requireNonNull(mode, "mode");
            if (!ProposalLimits.wagerAllowed(wagerCents)) {
                throw new IllegalArgumentException("Invalid wager");
            }
            if (riskCents < 0) throw new IllegalArgumentException("Invalid risk");
            if (!ProposalLimits.windowAllowed(durationSec)) throw new IllegalArgumentException("Invalid pick window");
        }

        /** A bet whose proposer risks its wager (every mode but Jackblack, where each player risks their worst case). */
        NewBet(String mode, String gameId, String configJson, String question, String choicesJson, long wagerCents,
                int durationSec, String settlerRule, Boolean includesOvertime, Instant lockBy) {
            this(mode, gameId, configJson, question, choicesJson, wagerCents, durationSec, settlerRule,
                    includesOvertime, lockBy, wagerCents);
        }

        boolean forFun() {
            return ProposalLimits.forFun(wagerCents);
        }
    }

    static class NotEnoughPoints extends Refusal {
        NotEnoughPoints(String message) {
            super(409, "not_enough_points", message);
        }
    }

    private final BetLiveStats liveStats;
    private final JdbcTemplate jdbc;
    private final MutationAuthentication authentication;
    private final IdempotencyGuard idempotency;
    private final TablePoints points;
    private final Outbox outbox;
    private final SuggestionLinks suggestions;

    BetProposalWriter(JdbcTemplate jdbc, MutationAuthentication authentication, IdempotencyGuard idempotency,
            TablePoints points, Outbox outbox, BetLiveStats liveStats, SuggestionLinks suggestions) {
        this.suggestions = suggestions;
        this.liveStats = liveStats;
        this.jdbc = jdbc;
        this.authentication = authentication;
        this.idempotency = idempotency;
        this.points = points;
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
        return create(jwt, tableId, key, operation, fingerprint, gate, null, bet);
    }

    /**
     * Creates a bet sent from a suggested bet ({@code suggestionId}, or null when it wasn't): the suggestion is claimed
     * ({@link SuggestionLinks}: checked, and marked edited when the terms changed) once the retry key is claimed as new
     * and the terms are built, and stored on the bet.
     * The fingerprint must include the suggestion id.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result create(Jwt jwt, UUID tableId, String key, String operation, String fingerprint, Gate gate,
            UUID suggestionId, Supplier<NewBet> bet) {
        if (!IdempotencyGuard.validKey(key)) throw new IllegalArgumentException("Invalid idempotency key");
        Objects.requireNonNull(tableId, "tableId");
        UUID actor = UUID.fromString(jwt.getSubject());
        authentication.lockActive(jwt);
        if (!"PLAYER".equals(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, actor))) {
            throw BetRefusals.forbidden();
        }
        List<ProposeRules.Settings> tables = jdbc.query("""
                SELECT hosts_only_bets, u2pick_enabled, jackblack_enabled, holdem_enabled, sports_modes_off, leagues_off
                FROM tables WHERE id = ? AND archived_at IS NULL FOR UPDATE
                """, (rs, row) -> new ProposeRules.Settings(rs.getBoolean("hosts_only_bets"),
                        rs.getBoolean("u2pick_enabled"), rs.getBoolean("jackblack_enabled"),
                        rs.getBoolean("holdem_enabled"), List.of((String[]) rs.getArray("sports_modes_off").getArray()),
                        List.of((String[]) rs.getArray("leagues_off").getArray())), tableId);
        if (tables.isEmpty()) throw BetRefusals.notFound();
        List<Member> members = jdbc.query("""
                SELECT role, can_bet FROM table_members WHERE table_id = ? AND user_id = ? FOR UPDATE
                """, (rs, row) -> new Member(rs.getString("role"), rs.getBoolean("can_bet")), tableId, actor);
        if (members.isEmpty()) throw BetRefusals.notFound();
        Member member = members.getFirst();
        ProposeRules.Viewer viewer = new ProposeRules.Viewer(member.role().equals("HOST"), member.canBet());
        ProposeRules.pickBlock(viewer).ifPresent(reason -> {
            throw Refusal.forbidden(reason);
        });

        IdempotencyGuard.Claim claim = idempotency.claim(actor, key, operation, fingerprint,
                IdempotencyGuard.SuccessStatus.CREATED);
        if (claim == IdempotencyGuard.Claim.REPLAY) {
            UUID betId = idempotency.responseReference(actor, key, operation);
            return new Result(WriteOutcome.REPLAYED, betId);
        }
        // After the replay check, so a retry of a bet that went through still answers with it after a host turns its
        // mode off.
        ProposeRules.Settings settings = tables.getFirst();
        ProposeRules.modeBlock(gate.mode(), settings, viewer)
                .or(() -> gate.league() == null ? java.util.Optional.empty()
                        : ProposeRules.leagueBlock(gate.league(), settings, viewer))
                .ifPresent(reason -> {
                    throw Refusal.forbidden(reason);
                });
        NewBet row = bet.get();
        if (suggestionId != null) {
            suggestions.claim(suggestionId, tableId, actor, row.mode(), row.gameId(), row.configJson(),
                    row.includesOvertime());
        }
        points.shortfall(actor, tableId, null, row.riskCents(), row.forFun()).ifPresent(shortfall -> {
            throw new NotEnoughPoints(gate.shortfallMessage(shortfall));
        });
        UUID betId = UUID.randomUUID();
        Timestamp closeBy = row.lockBy() == null ? null
                : Timestamp.from(row.lockBy().minusSeconds(BetLockService.EXIT_SECONDS));
        jdbc.update("""
                WITH stamp AS MATERIALIZED (SELECT clock_timestamp() AS at)
                INSERT INTO bets (id, table_id, proposer_id, mode, game_id, config, question, choices,
                                  wager_cents, locks_at, created_at, settler_rule, includes_overtime, suggestion_id)
                SELECT ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?,
                       CASE WHEN ?::timestamptz > stamp.at
                            THEN LEAST(stamp.at + (? * interval '1 second'), ?::timestamptz)
                            ELSE stamp.at + (? * interval '1 second') END,
                       stamp.at, ?, ?, ? FROM stamp
                """, betId, tableId, actor, row.mode(), row.gameId(), row.configJson(), row.question(),
                row.choicesJson(), row.wagerCents(),
                closeBy, row.durationSec(), closeBy, row.durationSec(),
                row.settlerRule(), row.includesOvertime(), suggestionId);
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

    /** The clock has run out on the result (or on regulation, for a bet without overtime) before Final. */
    static class ResultSettled extends Refusal {
        ResultSettled(boolean regulationOnly) {
            super(409, "game_unavailable", regulationOnly
                    ? "Regulation is over in that game, so turn on Overtime counts to bet on it."
                    : "That game's result is already decided, so it can't take new bets.");
        }
    }

    private static Result failure(WriteOutcome outcome) {
        return new Result(outcome, null);
    }


    private record Member(String role, boolean canBet) {}
}
