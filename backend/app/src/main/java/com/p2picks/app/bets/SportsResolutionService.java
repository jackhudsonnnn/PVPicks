package com.p2picks.app.bets;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.GameTimelines;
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
    private final GameTimelines timelines;
    private final LiveBetWindow window;
    private final SportsPlans plans;

    SportsResolutionService(JdbcTemplate jdbc, SportsBetLoader loader, GameLookup games, BetResolutionWriter writer,
            GameTimelines timelines, LiveBetWindow window, SportsPlans plans) {
        this.window = window;
        this.plans = plans;
        this.jdbc = jdbc;
        this.loader = loader;
        this.games = games;
        this.writer = writer;
        this.timelines = timelines;
    }

    /**
     * The automatic result for a bet's terms, with the no-result wash once the wait has gone on too long. The bet
     * counts from its start, a moment after lock ({@link LiveBetWindow}), or rather from the first feed fetch after
     * then ({@link #countedFrom}): nothing is decided before then, a line already reached by then washes, and Next
     * Score's starting point moves there. The mode decides from one {@link GameTimeline} of the game.
     */
    private SportsOutcome.Result decide(SportsBet terms, String gameId, Instant now) {
        SportsMode mode = terms.definition();
        GameLookup.Game game = games.find(gameId).orElse(null);
        Instant start = window.start(terms.lockedAt(), game == null ? null : game.league());
        if (game == null) {
            // Without a stored game there's nothing to decide from: wait, then the no-result wash.
            return SportsOutcome.orNoResult(new SportsOutcome.Result.Wait(), null, terms.lockedAt(), now);
        }
        Instant suspendedSince = games.suspendedSince(game.id());
        if (start != null && now.isBefore(start)) {
            SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
            return interrupted != null ? interrupted : new SportsOutcome.Result.Wait();
        }
        GameTimeline timeline = timelines.of(game);
        Counted count = start == null ? null : countedFrom(mode, game, start, timeline);
        if (count != null && count.wash() != null) return new SportsOutcome.Result.Wash(count.wash());
        Instant from = count == null ? null : count.from();
        if (start != null && from == null) {
            // A canceled or suspended game needs no fresh fetch: nobody gains from when it was seen.
            SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
            if (interrupted != null) return interrupted;
            // No fetch has seen the game since the start: wait for one (or wash after the no-result limit).
            return SportsOutcome.orNoResult(new SportsOutcome.Result.Wait(), game, terms.lockedAt(), now);
        }
        boolean regulationOnly = mode.overtimeSetting() && !terms.includesOvertime();
        if (from != null && (LiveBetWindow.endedByStart(game.finalAt(),
                regulationOnly ? timeline.overtimeStart() : null, !regulationOnly, from)
                || decidedAt(regulationOnly, gameId, from))) {
            return new SportsOutcome.Result.Wash(LiveBetWindow.GAME_ENDED_AROUND_LOCK);
        }
        if (from != null) {
            var around = mode.reachedAroundLock(terms, from, timeline);
            if (around.isPresent()) return new SportsOutcome.Result.Wash(around.get());
        }
        SportsBet counted = from == null ? terms : terms.countedFrom(from);
        return SportsOutcome.orNoResult(mode.decide(counted, game, suspendedSince, now, timeline), game,
                terms.lockedAt(), now);
    }

    /**
     * Whether the feed showed the result settled at {@code at} before saying Final or starting overtime: the fourth
     * quarter's (or an overtime's) clock run out with one side ahead, or, with Overtime counts off, regulation's
     * clock run out at all (tied included: overtime doesn't count, so the regulation result is known).
     */
    private boolean decidedAt(boolean regulationOnly, String gameId, Instant at) {
        GameLookup.Moment moment = games.at(gameId, at).orElse(null);
        if (moment == null) return false;
        return moment.decided() || (regulationOnly && moment.regulationOver());
    }

    /**
     * Where a locked bet counts from, as {@link #decide} reads it (for live stats); null before lock, before its
     * start, or until the feed has shown it.
     */
    Instant countingFrom(SportsBet terms, GameLookup.Game game, GameTimeline timeline) {
        Instant start = window.start(terms.lockedAt(), game.league());
        if (start == null) return null;
        Counted count = countedFrom(terms.definition(), game, start, timeline);
        return count == null ? null : count.from();
    }

    /** Where a bet starts counting, or the wash when that can't be told. */
    private record Counted(Instant from, String wash) {}

    static final String STATS_OFF_AROUND_LOCK = "Stats didn't match the score around lock";
    static final String PLAYS_OFF_AROUND_LOCK = "Plays didn't match the score around lock";
    /** How long after a bet's start its stats may take to match the score before it washes. */
    static final java.time.Duration STATS_MATCH_LIMIT = java.time.Duration.ofMinutes(2);

    /**
     * When the bet starts counting: the first scoreboard fetch at or after {@code start}, and for modes judged on
     * player stats (player modes, Next Score) or plays (Predict Drive) the first such fetch too, whichever is later;
     * null until both have come. What those fetches show counts as before lock. A feed that stalled across lock would
     * otherwise show plays made before lock as if made after it (security review, 2026-12-18). A scoreboard showing
     * the game not started needs no other fetch (there's nothing yet), nor one showing it over (the game-ended wash
     * decides).
     */
    private Counted countedFrom(SportsMode mode, GameLookup.Game game, Instant start, GameTimeline timeline) {
        String gameId = game.id();
        var board = games.firstObservation(gameId, GameLookup.Observed.GAME, start).orElse(null);
        if (board == null) return null;
        if (mode.counting() == SportsMode.Counting.PLAYS) return playsFrom(game, start, board, timeline);
        // A plan without stats never fetches them: the scoreboard is all there is to wait for.
        boolean judgedOnStats = mode.counting() != SportsMode.Counting.SCOREBOARD
                && plans.offers(game.league(), FeedDataset.STATS);
        if (!judgedOnStats || board.status() == GameStatus.SCHEDULED || board.status() == GameStatus.FINAL) {
            return new Counted(board.observedAt(), null);
        }
        if (mode.counting() == SportsMode.Counting.ANY_STATS) {
            // Next Score lets lagging stats catch up with the score itself (NextScoreOutcome).
            var lines = games.firstObservation(gameId, GameLookup.Observed.STATS, start).orElse(null);
            if (lines == null) return null;
            return new Counted(later(lines.observedAt(), board.observedAt()), null);
        }
        Instant matched = matchingStats(game, start, timeline);
        if (matched != null) return new Counted(later(matched, board.observedAt()), null);
        // Fetches kept coming past the limit and none added up: the stats can't vouch for the picture at lock.
        boolean pastLimit = games.firstObservation(gameId, GameLookup.Observed.STATS, start.plus(STATS_MATCH_LIMIT))
                .isPresent();
        return pastLimit ? new Counted(null, STATS_OFF_AROUND_LOCK) : null;
    }

    /**
     * Predict Drive's start: the first plays fetch from {@code start} to the match limit whose plays show the score the
     * scoreboard showed then. Plays behind the score would put a drive already under way after lock.
     */
    private Counted playsFrom(GameLookup.Game game, Instant start, GameLookup.Observation board,
            GameTimeline timeline) {
        if (board.status() == GameStatus.SCHEDULED || board.status() == GameStatus.FINAL) {
            return new Counted(board.observedAt(), null);
        }
        List<Instant> fetches = games.observations(game.id(), GameLookup.Observed.PLAYS, start,
                start.plus(STATS_MATCH_LIMIT));
        for (Instant fetch : fetches) {
            int home = 0;
            int away = 0;
            for (GameTimeline.Play play : timeline.plays()) {
                if (play.firstSeenAt().isAfter(fetch)) continue;
                if (play.home() != null) home = Math.max(home, play.home());
                if (play.away() != null) away = Math.max(away, play.away());
            }
            PlayerStatsLookup.ScoreUpdate score = timeline.scoreAt(fetch);
            if (score.home() == home && score.away() == away) return new Counted(later(fetch, board.observedAt()), null);
        }
        boolean pastLimit = games.firstObservation(game.id(), GameLookup.Observed.PLAYS, start.plus(STATS_MATCH_LIMIT))
                .isPresent();
        return pastLimit ? new Counted(null, PLAYS_OFF_AROUND_LOCK) : null;
    }

    /**
     * The first stats fetch from {@code start} to the match limit whose team totals add up to the scoreboard's score
     * then, or null. A fetch can come back with a box score behind the scoreboard (a basket just before lock not yet
     * credited); counting from it would let that basket count after lock (fairness review, 2026-12-18).
     */
    private Instant matchingStats(GameLookup.Game game, Instant start, GameTimeline timeline) {
        List<Instant> fetches = games.observations(game.id(), GameLookup.Observed.STATS, start,
                start.plus(STATS_MATCH_LIMIT));
        if (fetches.isEmpty()) return null;
        List<PlayerStatsLookup.ScoringTotals> totals = timeline.scoringTotals();
        for (Instant fetch : fetches) {
            PlayerStatsLookup.ScoreUpdate score = timeline.scoreAt(fetch);
            int home = score.home();
            int away = score.away();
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

    @Transactional
    public Outcome resolve(UUID betId, Instant now) {
        // Decide from unlocked data first, so waiting bets never lock anyone; the locked pass decides again.
        SportsBetLoader.Peek peek = loader.peek(betId);
        if (peek == null || peek.gameId() == null || !peek.status().equals("PENDING")
                || !SportsModes.has(peek.terms().mode())) {
            return Outcome.SKIPPED;
        }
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
