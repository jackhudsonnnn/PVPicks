package com.p2picks.app.bets;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup.ScoreUpdate;
import com.p2picks.app.sports.PlayerStatsLookup.ScoringTotals;
import com.p2picks.app.sports.PlayerStatsLookup.TeamScoring;
import java.time.Instant;
import java.util.List;

/**
 * Next Score: which team scores next after picks lock, and how (domain rules, "Next Score"; player stats, "Next Score
 * from plays" and "Next Score from team totals"). Plays decide first where the plan has them ({@link #fromPlays});
 * team totals, below, are the fallback and the only source on plans without play-by-play. Five choices, away team first: away big, away small, home big, home small, no more scores.
 * NFL: touchdown or field goal (safeties and every other 2-point play don't count). NBA: a 3-pointer or a 2-pointer
 * (free throws don't count).
 *
 * <p>What scored comes from team totals of player stats; the score only checks them. The totals "explain" a team's
 * score when they add up to it: exactly in the NBA (free throws included), and in the NFL with up to two 2-point
 * plays the feed doesn't report. Decisions wait until the latest totals explain the latest score, so neither feed is
 * ahead of the other. Pure.
 *
 * <ol>
 *   <li>Baseline: the totals at lock, which must explain the score at lock. If the stats were behind, later totals
 *       may catch up, as long as the score hasn't moved since lock; otherwise the bet washes.</li>
 *   <li>The first observation after the baseline where any of the four counts rises decides it. Two different ones
 *       rising in one observation washes, because their order is unknown; the same one rising twice still decides
 *       it.</li>
 *   <li>None by Final plus the grace period means "No more scores". Totals that still don't explain the score then
 *       wash.</li>
 * </ol>
 */
final class NextScoreOutcome {
    static final String UNREADABLE = "Couldn't tell the scoring play";
    /** NFL 2-point plays per team (safeties, two-point conversions, defensive returns) the totals may leave out. */
    static final int MAX_TWO_POINT_PLAYS = 2;

    private NextScoreOutcome() {}

    /** The five choices, in order: away big, away small, home big, home small, none. */
    static List<String> choices(League league, String away, String home) {
        String big = league == League.NFL ? "touchdown" : "3";
        String small = league == League.NFL ? "field goal" : "2";
        return List.of(away + " " + big, away + " " + small, home + " " + big, home + " " + small, "No more scores");
    }

    /**
     * Plays first ({@link #fromPlays}) where the league's plan has play-by-play, then team totals: when the plays lag
     * the score for longer than {@link SportsOutcome#PLAY_LAG}, or don't add up.
     */
    static SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline) {
        if (timeline.playsOffered() && game != null && bet.lockedAt() != null
                && SportsOutcome.interruption(game, suspendedSince, now) == null) {
            SportsOutcome.Result fromPlays = fromPlays(bet, game, now, timeline);
            if (fromPlays != null) return fromPlays;
        }
        return decide(bet, game, suspendedSince, now, timeline.scores(), timeline.scoringTotals());
    }

    /** What a play that moved one team's score counts as. */
    private enum Kind { BIG, SMALL, SKIPPED }

    /**
     * Next Score from the play-by-play, which gives the order of scores exactly: null to fall back to team totals.
     *
     * <ol>
     *   <li>Baseline: the score the feed showed by the bet's start, on the scoreboard or in a play seen by then,
     *       whichever is higher for each team. A score first seen after the start but already in that picture (a
     *       lagging play) doesn't count.</li>
     *   <li>The first play after the baseline that moves a score decides it when it's a counted kind: by how much the
     *       team's score moved (NFL 6 to 8 a touchdown, 3 a field goal; NBA 3 or 2). One-point and two-point plays
     *       (free throws, extra points, two-point tries, safeties) are skipped, and the next one decides.</li>
     *   <li>No counted play, the plays caught up with the score, and Final plus the grace period: No more
     *       scores.</li>
     *   <li>The score moved and its play hasn't come: wait up to {@link SportsOutcome#PLAY_LAG} from when the
     *       scoreboard showed it, then fall back. A play that doesn't read as one score (both teams' scores move, a
     *       score goes down, a jump no single play makes, a play that straddles the baseline) falls back too.</li>
     * </ol>
     * A result settles when its play is seen and stands if the provider revises the play later; the host can
     * override (owner decision, 2026-12-19).
     */
    static SportsOutcome.Result fromPlays(SportsBet bet, GameLookup.Game game, Instant now, GameTimeline timeline) {
        Instant from = bet.lockedAt();
        List<GameTimeline.Play> plays = timeline.plays().stream()
                .filter(play -> play.home() != null && play.away() != null).toList();
        ScoreUpdate atStart = timeline.scoreAt(from);
        int baseHome = atStart.home();
        int baseAway = atStart.away();
        for (GameTimeline.Play play : plays) {
            if (play.firstSeenAt().isAfter(from)) continue;
            baseHome = Math.max(baseHome, play.home());
            baseAway = Math.max(baseAway, play.away());
        }
        int home = 0;
        int away = 0;
        for (GameTimeline.Play play : plays) {
            boolean after = play.home() > baseHome || play.away() > baseAway;
            if (after) {
                int homeMoved = play.home() - home;
                int awayMoved = play.away() - away;
                if (homeMoved < 0 || awayMoved < 0 || (homeMoved > 0 && awayMoved > 0)) return null;
                boolean forHome = homeMoved > 0;
                // Part of this play's points were already in the baseline: it can't be read as after the start.
                if ((forHome ? home : away) < (forHome ? baseHome : baseAway)) return null;
                Kind kind = kind(game.league(), forHome ? homeMoved : awayMoved);
                if (kind == null) return null;
                // In choice order: away big, away small, home big, home small.
                if (kind != Kind.SKIPPED) return bet.winner((forHome ? 2 : 0) + (kind == Kind.BIG ? 0 : 1));
            }
            home = Math.max(home, play.home());
            away = Math.max(away, play.away());
        }
        if (score(game.home()) > home || score(game.away()) > away) {
            // The scoreboard is ahead of the plays: wait for the play, then let team totals decide.
            Instant moved = now;
            for (ScoreUpdate update : timeline.scores()) {
                if (update.home() > home || update.away() > away) {
                    moved = update.observedAt();
                    break;
                }
            }
            return now.isBefore(moved.plus(SportsOutcome.PLAY_LAG)) ? new SportsOutcome.Result.Wait() : null;
        }
        return SportsOutcome.settledFinal(game, now) ? bet.winner(4) : new SportsOutcome.Result.Wait();
    }

    /** What moving one team's score by {@code points} in one play counts as; null when no single play does that. */
    private static Kind kind(League league, int points) {
        if (league == League.NFL) {
            if (points >= 6 && points <= 8) return Kind.BIG;
            if (points == 3) return Kind.SMALL;
            return points == 1 || points == 2 ? Kind.SKIPPED : null;
        }
        return switch (points) {
            case 3 -> Kind.BIG;
            case 2 -> Kind.SMALL;
            case 1 -> Kind.SKIPPED;
            default -> null;
        };
    }

    static SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince,
            Instant now, List<ScoreUpdate> scores, List<ScoringTotals> totals) {
        SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
        if (interrupted != null) return interrupted;
        Instant lockedAt = bet.lockedAt();
        if (lockedAt == null) return new SportsOutcome.Result.Wait();
        League league = game.league();
        boolean settled = SportsOutcome.settledFinal(game, now);
        SportsOutcome.Result notYet = settled ? new SportsOutcome.Result.Wash(UNREADABLE)
                : new SportsOutcome.Result.Wait();
        ScoreUpdate atLock = scoreAt(scores, lockedAt);

        int next = 0;
        ScoringTotals base = new ScoringTotals(lockedAt, TeamScoring.NONE, TeamScoring.NONE);
        while (next < totals.size() && !totals.get(next).observedAt().isAfter(lockedAt)) base = totals.get(next++);
        if (!explains(league, base, atLock.home(), atLock.away())) {
            // The stats were behind the score at lock: let them catch up while the score stands still.
            boolean caughtUp = false;
            while (next < totals.size()) {
                ScoringTotals later = totals.get(next++);
                ScoreUpdate score = scoreAt(scores, later.observedAt());
                if (score.home() != atLock.home() || score.away() != atLock.away()) {
                    return new SportsOutcome.Result.Wash(UNREADABLE);
                }
                if (explains(league, later, atLock.home(), atLock.away())) {
                    base = later;
                    caughtUp = true;
                    break;
                }
            }
            if (!caughtUp) return notYet;
        }

        ScoringTotals latest = totals.isEmpty() ? base : totals.getLast();
        boolean current = explains(league, latest, score(game.home()), score(game.away()));
        for (; next < totals.size(); next++) {
            ScoringTotals observed = totals.get(next);
            // In choice order: away big, away small, home big, home small.
            boolean[] rose = {
                    observed.away().big() > base.away().big(), observed.away().small() > base.away().small(),
                    observed.home().big() > base.home().big(), observed.home().small() > base.home().small()};
            int kinds = 0;
            int which = -1;
            for (int i = 0; i < rose.length; i++) {
                if (rose[i]) {
                    kinds++;
                    which = i;
                }
            }
            if (kinds > 1) return new SportsOutcome.Result.Wash(UNREADABLE);
            if (kinds == 1) {
                if (!current) return notYet;
                return bet.winner(which);
            }
        }
        if (!settled) return new SportsOutcome.Result.Wait();
        return current ? bet.winner(4)
                : new SportsOutcome.Result.Wash(UNREADABLE);
    }

    /** Whether the totals explain both scores (NFL: leaving only a few 2-point plays unaccounted for). */
    static boolean explains(League league, ScoringTotals totals, int home, int away) {
        return explains(league, totals.home(), home) && explains(league, totals.away(), away);
    }

    private static boolean explains(League league, TeamScoring team, int score) {
        int unexplained = score - team.points(league);
        if (league == League.NBA) return unexplained == 0;
        return unexplained >= 0 && unexplained % 2 == 0 && unexplained <= 2 * MAX_TWO_POINT_PLAYS;
    }

    /** The score as last observed at or before {@code at}; 0–0 before the first update. */
    private static ScoreUpdate scoreAt(List<ScoreUpdate> scores, Instant at) {
        ScoreUpdate found = new ScoreUpdate(at, null, 0, 0);
        for (ScoreUpdate update : scores) {
            if (update.observedAt().isAfter(at)) break;
            found = update;
        }
        return found;
    }

    private static int score(GameLookup.Team team) {
        return team.score() == null ? 0 : team.score();
    }
}
