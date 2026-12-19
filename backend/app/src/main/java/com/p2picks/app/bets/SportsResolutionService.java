package com.p2picks.app.bets;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.PlayerStatsLookup;
import com.p2picks.app.sports.SportsPlans;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies the feed's automatic result to one Pending sports bet (domain rules, "Sports outcomes"). */
@Service
public class SportsResolutionService {
    public enum Outcome { RESOLVED, WAITING, SKIPPED }

    private final JdbcTemplate jdbc;
    private final SportsBetLoader loader;
    private final GameLookup games;
    private final BetResolutionWriter writer;
    private final PlayerStatsLookup stats;
    private final LiveBetWindow window;
    private final SportsPlans plans;

    SportsResolutionService(JdbcTemplate jdbc, SportsBetLoader loader, GameLookup games, BetResolutionWriter writer,
            PlayerStatsLookup stats, LiveBetWindow window, SportsPlans plans) {
        this.window = window;
        this.plans = plans;
        this.jdbc = jdbc;
        this.loader = loader;
        this.games = games;
        this.writer = writer;
        this.stats = stats;
    }

    /**
     * The automatic result for a bet's terms, with the no-result wash once the wait has gone on too long. The bet
     * counts from its start, a moment after lock ({@link LiveBetWindow}), or rather from the first feed fetch after
     * then ({@link #countedFrom}): nothing is decided before then, a line already reached by then washes, and Next
     * Score's starting point moves there.
     */
    private SportsOutcome.Result decide(SportsOutcome.Terms terms, String gameId, Instant now) {
        GameLookup.Game game = games.find(gameId).orElse(null);
        Instant start = window.start(terms.lockedAt(), game == null ? null : game.league());
        if (start != null && now.isBefore(start)) {
            Instant suspendedSince = game == null ? null : games.suspendedSince(game.id());
            SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
            return interrupted != null ? interrupted : new SportsOutcome.Result.Wait();
        }
        Counted count = start == null || game == null ? null : countedFrom(terms, game, start);
        if (count != null && count.wash() != null) return new SportsOutcome.Result.Wash(count.wash());
        Instant from = start == null || game == null ? start : count == null ? null : count.from();
        if (start != null && game != null && from == null) {
            // A canceled or suspended game needs no fresh fetch: nobody gains from when it was seen.
            SportsOutcome.Result interrupted = SportsOutcome.interruption(game, games.suspendedSince(game.id()), now);
            if (interrupted != null) return interrupted;
            // No fetch has seen the game since the start: wait for one (or wash after the no-result limit).
            return SportsOutcome.orNoResult(new SportsOutcome.Result.Wait(), game, terms.lockedAt(), now);
        }
        if (from != null && game != null && (LiveBetWindow.endedByStart(game.finalAt(),
                terms.includesOvertime() ? null : stats.overtimeStart(gameId), terms.includesOvertime(), from)
                || decidedAt(terms, gameId, from))) {
            return new SportsOutcome.Result.Wash(LiveBetWindow.GAME_ENDED_AROUND_LOCK);
        }
        if (from != null && game != null) {
            Integer combined = terms.mode().equals("totals")
                    ? combinedAt(gameId, from, terms.includesOvertime()) : null;
            var around = LiveBetWindow.reachedAroundLock(terms, combined,
                    // At or before the count's start, as Next Score's baseline counts (the database keeps microseconds).
                    player -> stats.valueBefore(gameId, player, terms.statFor(player), from.plusNanos(1_000)));
            if (around.isPresent()) return new SportsOutcome.Result.Wash(around.get());
        }
        SportsOutcome.Terms counted = from == null ? terms : terms.countedFrom(from);
        return SportsOutcome.orNoResult(decideMode(counted, game, gameId, now), game, terms.lockedAt(), now);
    }

    /**
     * Whether the feed showed the result settled at {@code at} before saying Final or starting overtime: the fourth
     * quarter's (or an overtime's) clock run out with one side ahead, or, with Overtime counts off, regulation's
     * clock run out at all (tied included: overtime doesn't count, so the regulation result is known).
     */
    private boolean decidedAt(SportsOutcome.Terms terms, String gameId, Instant at) {
        GameLookup.Moment moment = games.at(gameId, at).orElse(null);
        if (moment == null) return false;
        boolean regulationOnly = !terms.includesOvertime() && !terms.mode().equals(SportsProposalService.NEXT_SCORE);
        return moment.decided() || (regulationOnly && moment.regulationOver());
    }

    /**
     * When the bet starts counting: the first scoreboard fetch at or after {@code start}, and for modes judged on
     * player stats (player modes, Next Score) the first stats fetch too, whichever is later; null until both have
     * come. What those fetches show counts as before lock. A feed that stalled across lock would otherwise show plays
     * made before lock as if made after it (security review, 2026-12-18). A scoreboard showing the game not started
     * needs no stats fetch (there are no stats yet), nor one showing it over (the game-ended wash decides).
     */
    /** Where a bet starts counting, or the wash when that can't be told. */
    private record Counted(Instant from, String wash) {}

    static final String STATS_OFF_AROUND_LOCK = "Stats didn't match the score around lock";
    /** How long after a bet's start its stats may take to match the score before it washes. */
    static final java.time.Duration STATS_MATCH_LIMIT = java.time.Duration.ofMinutes(2);

    private Counted countedFrom(SportsOutcome.Terms terms, GameLookup.Game game, Instant start) {
        String gameId = game.id();
        var board = games.firstObservation(gameId, GameLookup.Observed.GAME, start).orElse(null);
        if (board == null) return null;
        // A plan without stats never fetches them: the scoreboard is all there is to wait for.
        boolean judgedOnStats = (SportsProposalService.PLAYER_MODES.contains(terms.mode())
                || terms.mode().equals(SportsProposalService.NEXT_SCORE))
                && plans.offers(game.league(), FeedDataset.STATS);
        if (!judgedOnStats || board.status() == GameStatus.SCHEDULED || board.status() == GameStatus.FINAL) {
            return new Counted(board.observedAt(), null);
        }
        if (terms.mode().equals(SportsProposalService.NEXT_SCORE)) {
            // Next Score lets lagging stats catch up with the score itself (NextScoreOutcome).
            var lines = games.firstObservation(gameId, GameLookup.Observed.STATS, start).orElse(null);
            if (lines == null) return null;
            return new Counted(later(lines.observedAt(), board.observedAt()), null);
        }
        Instant matched = matchingStats(game, start);
        if (matched != null) return new Counted(later(matched, board.observedAt()), null);
        // Fetches kept coming past the limit and none added up: the stats can't vouch for the picture at lock.
        boolean pastLimit = games.firstObservation(gameId, GameLookup.Observed.STATS, start.plus(STATS_MATCH_LIMIT))
                .isPresent();
        return pastLimit ? new Counted(null, STATS_OFF_AROUND_LOCK) : null;
    }

    /**
     * The first stats fetch from {@code start} to the match limit whose team totals add up to the scoreboard's score
     * then, or null. A fetch can come back with a box score behind the scoreboard (a basket just before lock not yet
     * credited); counting from it would let that basket count after lock (fairness review, 2026-12-18).
     */
    private Instant matchingStats(GameLookup.Game game, Instant start) {
        List<Instant> fetches = games.observations(game.id(), GameLookup.Observed.STATS, start,
                start.plus(STATS_MATCH_LIMIT));
        if (fetches.isEmpty()) return null;
        List<PlayerStatsLookup.ScoreUpdate> scores = stats.scores(game.id());
        List<PlayerStatsLookup.ScoringTotals> totals = stats.scoringTotals(game.id(), game.league(),
                game.home().abbreviation(), game.away().abbreviation());
        for (Instant fetch : fetches) {
            int home = 0;
            int away = 0;
            for (PlayerStatsLookup.ScoreUpdate score : scores) {
                if (score.observedAt().isAfter(fetch)) break;
                home = score.home();
                away = score.away();
            }
            PlayerStatsLookup.ScoringTotals then = new PlayerStatsLookup.ScoringTotals(fetch,
                    PlayerStatsLookup.TeamScoring.NONE, PlayerStatsLookup.TeamScoring.NONE);
            for (PlayerStatsLookup.ScoringTotals total : totals) {
                if (total.observedAt().isAfter(fetch)) break;
                then = total;
            }
            if (NextScoreOutcome.explains(game.league(), then, home, away)) return fetch;
        }
        return null;
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    /**
     * The combined score the feed showed at {@code at} (0 before any score). Null with overtime off once regulation
     * was over by then: that total was final before lock, and the lock wash judged it.
     */
    private Integer combinedAt(String gameId, Instant at, boolean includesOvertime) {
        PlayerStatsLookup.ScoreUpdate last = null;
        for (PlayerStatsLookup.ScoreUpdate update : stats.scores(gameId)) {
            if (update.observedAt().isAfter(at)) break;
            last = update;
        }
        if (last == null) return 0;
        if (!includesOvertime && last.period() != null && last.period() > REGULATION_PERIODS) return null;
        return last.home() + last.away();
    }

    /** Quarters in an NBA or NFL game; a later period is overtime. */
    private static final int REGULATION_PERIODS = 4;

    /** The automatic result for a bet's terms: score modes, player modes or Next Score. */
    private SportsOutcome.Result decideMode(SportsOutcome.Terms terms, GameLookup.Game game, String gameId,
            Instant now) {
        Instant suspendedSince = game == null ? null : games.suspendedSince(game.id());
        if (SportsProposalService.PLAYER_MODES.contains(terms.mode())) {
            return PlayerOutcome.decide(terms, game, suspendedSince, now, facts(gameId));
        }
        if (terms.mode().equals(SportsProposalService.NEXT_SCORE)) {
            return NextScoreOutcome.decide(terms, game, suspendedSince, now, stats.scores(gameId), game == null
                    ? List.of() : stats.scoringTotals(gameId, game.league(), game.home().abbreviation(),
                    game.away().abbreviation()));
        }
        return SportsOutcome.decide(terms, game, suspendedSince, now);
    }

    private PlayerOutcome.Facts facts(String gameId) {
        java.util.Map<String, PlayerStatsLookup.GamePlayer> lines = new java.util.HashMap<>();
        for (PlayerStatsLookup.GamePlayer player : stats.players(gameId)) lines.put(player.id(), player);
        return new PlayerOutcome.Facts() {
            @Override
            public boolean played(String playerId) {
                PlayerStatsLookup.GamePlayer line = lines.get(playerId);
                return line != null && line.played();
            }

            @Override
            public int value(String playerId, String stat) {
                PlayerStatsLookup.GamePlayer line = lines.get(playerId);
                return line == null ? 0 : line.stat(stat);
            }

            @Override
            public Instant overtimeStart() {
                return stats.overtimeStart(gameId);
            }

            @Override
            public int valueBefore(String playerId, String stat, Instant cutoff) {
                return stats.valueBefore(gameId, playerId, stat, cutoff);
            }

            @Override
            public Instant firstReached(String playerId, String stat, int target) {
                return stats.firstReached(gameId, playerId, stat, target);
            }
        };
    }

    @Transactional
    public Outcome resolve(UUID betId, Instant now) {
        // Decide from unlocked data first, so waiting bets never lock anyone; the locked pass decides again.
        SportsBetLoader.Peek peek = loader.peek(betId);
        if (peek == null || peek.gameId() == null || !peek.status().equals("PENDING")) return Outcome.SKIPPED;
        if (decide(peek.terms(), peek.gameId(), now) instanceof SportsOutcome.Result.Wait) {
            return Outcome.WAITING;
        }
        List<UUID> affected = loader.affectedUsers(betId);
        if (affected == null) return Outcome.SKIPPED;
        String ids = "{" + String.join(",", affected.stream().map(UUID::toString).toList()) + "}";
        Set<UUID> locked = new HashSet<>(jdbc.query("SELECT id FROM users WHERE id = ANY (?::uuid[]) ORDER BY id "
                + "FOR UPDATE", (rs, row) -> rs.getObject("id", UUID.class), ids));
        SportsBetLoader.Loaded bet = loader.load(betId, locked);
        if (bet == null || !bet.status().equals("PENDING") || bet.gameId() == null
                || !SportsProposalService.MODES.contains(bet.mode())) {
            return Outcome.SKIPPED;
        }
        SportsOutcome.Result result = decide(bet.terms(), bet.gameId(), now);
        if (result instanceof SportsOutcome.Result.Winner winner) {
            writer.apply(bet.bet(), winner.choice(), null, null, false);
        } else if (result instanceof SportsOutcome.Result.Wash wash) {
            writer.apply(bet.bet(), null, wash.reason(), null, false);
        } else {
            return Outcome.WAITING;
        }
        return Outcome.RESOLVED;
    }
}
