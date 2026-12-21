package com.p2picks.app.bets;

import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Predict Drive (NFL): how the next drive after the bet's start ends. Touchdown, Field goal, Punt or Turnover. Read
 * only from the play-by-play, so only a plan with plays offers it (owner decision, 2026-12-19: no team-totals
 * fallback). "Overtime counts" doesn't apply.
 *
 * <p>Drives come from the plays in game order ({@link #drives}). The team a play lists has the ball after it (as
 * BallDontLie sends it: a kickoff or a punt lists the receiver, a takeaway the team that took the ball, a score the
 * scorer), so a play belongs to the drive of the team that had the ball before it, and a kickoff starts the drive of
 * the team it lists. Only scrimmage plays and kicks count for possession (penalties, timeouts and period ends don't),
 * and tries after a touchdown are skipped. A score below one already seen is read as missing (a provider glitch).
 * A drive ends:
 * <ul>
 *   <li>Touchdown: the drive's team scores 6 to 8 in one play (a kickoff returned for a touchdown included).</li>
 *   <li>Field goal: the drive's team scores 3.</li>
 *   <li>Punt: a punt play (blocked or returned for a score too).</li>
 *   <li>Turnover: the other team scores (a pick-six, a fumble return, a safety), or a play hands them the ball: an
 *       interception, a lost fumble, a missed or blocked field goal, or a turnover on downs.</li>
 * </ul>
 * After an onside kick or a muffed return, the drive is whoever has the ball (owner decision, 2026-12-19): the
 * kickoff lists the team that recovered it.
 *
 * <p>The bet covers the first drive whose first play wasn't seen by its start: pregame or between drives, the next
 * one; mid-drive, the one after (owner decision, 2026-12-19). It washes when the half or the game ends during the
 * drive, when the game ends before it, and when the ending can't be read (a play that moves both scores or by an
 * amount no ending scores, a drive ended by a kickoff with no ending, the scoreboard ahead of the plays): after up to
 * {@link SportsOutcome#PLAY_LAG}, so a revised play can still settle it (owner decision, 2026-12-19). A result
 * settles when its play is seen and stands if the provider revises the play later.
 */
final class PredictDriveMode implements SportsMode {
    static final List<String> CHOICES = List.of("Touchdown", "Field goal", "Punt", "Turnover");
    static final String UNCLEAR = "Couldn't tell how the drive ended";
    static final String HALF_ENDED = "The half or game ended mid-drive";
    static final String GAME_ENDED = "The game ended before the drive";

    @Override
    public String id() {
        return "predict_drive";
    }

    @Override
    public Set<League> leagues() {
        return EnumSet.of(League.NFL);
    }

    @Override
    public FeedDataset settledFrom() {
        return FeedDataset.PLAYS;
    }

    @Override
    public Shape shape() {
        return Shape.NONE;
    }

    @Override
    public boolean overtimeSetting() {
        return false;
    }

    @Override
    public Counting counting() {
        return Counting.PLAYS;
    }

    @Override
    public Worded draft(Drafting drafting, SportsDraftService.Terms terms, GameLookup.Game game,
            List<SportsDraftService.Problem> problems) {
        return new Worded(game.away().abbreviation() + " @ " + game.home().abbreviation()
                + ": how does the next drive end?", CHOICES, null, List.of(), drafting.object());
    }

    @Override
    public List<Tracked> tracked(SportsBet bet, GameLookup.Game game, PlayerStatsLookup players) {
        return List.of();
    }

    @Override
    public Map<String, Integer> values(SportsBet bet, GameLookup.Game game, GameTimeline timeline) {
        return Map.of();
    }

    @Override
    public SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline) {
        SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
        if (interrupted != null) return interrupted;
        Instant from = bet.lockedAt();
        if (from == null) return new SportsOutcome.Result.Wait();
        List<GameTimeline.Play> plays = timeline.plays();
        Drive covered = null;
        for (Drive drive : drives(plays, game.home().abbreviation())) {
            if (drive.startSeen.isAfter(from)) {
                covered = drive;
                break;
            }
        }
        if (covered != null && covered.ending != null) {
            return switch (covered.ending) {
                case TOUCHDOWN -> bet.winner(0);
                case FIELD_GOAL -> bet.winner(1);
                case PUNT -> bet.winner(2);
                case TURNOVER -> bet.winner(3);
                case HALF -> new SportsOutcome.Result.Wash(HALF_ENDED);
                case UNCLEAR -> now.isBefore(covered.endSeen.plus(SportsOutcome.PLAY_LAG))
                        ? new SportsOutcome.Result.Wait() : new SportsOutcome.Result.Wash(UNCLEAR);
            };
        }
        // Still open, or not started. The plays may be behind a score the scoreboard already shows: wait for them,
        // however long. Only a scoring ending moves the scoreboard, so washing here would cancel only Touchdown and
        // Field goal wins (owner decision, 2026-12-21). A feed that never catches up washes at the no-result limit.
        if (scoreboardAhead(plays, timeline)) return new SportsOutcome.Result.Wait();
        if (SportsOutcome.settledFinal(game, now)) {
            return new SportsOutcome.Result.Wash(covered == null ? GAME_ENDED : HALF_ENDED);
        }
        return new SportsOutcome.Result.Wait();
    }

    /** Whether the scoreboard shows a score no play has shown yet. */
    private static boolean scoreboardAhead(List<GameTimeline.Play> plays, GameTimeline timeline) {
        int home = 0;
        int away = 0;
        for (GameTimeline.Play play : plays) {
            if (play.home() != null) home = Math.max(home, play.home());
            if (play.away() != null) away = Math.max(away, play.away());
        }
        for (PlayerStatsLookup.ScoreUpdate update : timeline.scores()) {
            if (update.home() > home || update.away() > away) return true;
        }
        return false;
    }

    enum Ending { TOUCHDOWN, FIELD_GOAL, PUNT, TURNOVER, HALF, UNCLEAR }

    /**
     * One drive: the team with the ball, when its first play was first seen, and how it ended (null while open) with
     * when that was first seen.
     */
    static final class Drive {
        final String team;
        final Instant startSeen;
        final int startPeriod;
        Ending ending;
        Instant endSeen;

        Drive(String team, Instant startSeen, int startPeriod) {
            this.team = team;
            this.startSeen = startSeen;
            this.startPeriod = startPeriod;
        }

        void end(Ending how, Instant seen) {
            if (ending != null) return;
            ending = how;
            endSeen = seen;
        }
    }

    /** The drives in the plays, in game order (see the class comment for the rules). */
    static List<Drive> drives(List<GameTimeline.Play> plays, String homeTeam) {
        List<Drive> drives = new ArrayList<>();
        Drive current = null;
        String possession = null;
        int home = 0;
        int away = 0;
        for (GameTimeline.Play play : plays) {
            String type = play.type() == null ? "" : play.type().toLowerCase(Locale.ROOT);
            int period = play.period() == null ? (current == null ? 1 : current.startPeriod) : play.period();
            // A score below one already seen is a provider glitch (a stray 0-0 mid-game), read as missing: an
            // overturned score is corrected on its own play, not on the plays after it.
            int homeMoved = play.home() == null ? 0 : Math.max(0, play.home() - home);
            int awayMoved = play.away() == null ? 0 : Math.max(0, play.away() - away);
            home += homeMoved;
            away += awayMoved;
            if (isTry(type) || play.team() == null) continue;
            boolean kickoff = type.contains("kickoff");
            if (!kickoff && !isScrimmage(type)) continue;
            // The play's offense: whoever had the ball before it. The team it lists has the ball after it.
            String offense = kickoff || possession == null ? play.team() : possession;
            String after = play.team();
            possession = after;
            if (current != null && current.ending == null && crossesHalf(current.startPeriod, period)) {
                current.end(Ending.HALF, play.firstSeenAt());
            }
            if (kickoff) {
                // A kick ends a drive with no ending yet (one the plays never showed ending).
                if (current != null) current.end(Ending.UNCLEAR, play.firstSeenAt());
                current = new Drive(offense, play.firstSeenAt(), period);
                drives.add(current);
            } else if (current == null || (current.ending != null || !offense.equals(current.team))) {
                // A new drive: the first one seen, the same team again after its drive ended (a punt it recovered),
                // or the other team after an ending the plays didn't show.
                if (current != null) current.end(Ending.TURNOVER, play.firstSeenAt());
                current = new Drive(offense, play.firstSeenAt(), period);
                drives.add(current);
            }
            Ending ending = ending(type, current.team.equals(homeTeam), homeMoved, awayMoved);
            if (ending == null && !kickoff && !after.equals(current.team)) {
                ending = type.contains("punt") ? Ending.PUNT : Ending.TURNOVER;
            }
            if (ending != null) current.end(ending, play.firstSeenAt());
        }
        return drives;
    }

    /** How a play ends the drive of {@code driveTeam}, or null when it doesn't. */
    private static Ending ending(String type, boolean driveIsHome, int homeMoved, int awayMoved) {
        if (homeMoved > 0 && awayMoved > 0) return Ending.UNCLEAR;
        if (homeMoved == 0 && awayMoved == 0) return type.contains("punt") ? Ending.PUNT : null;
        boolean forDrive = (homeMoved > 0) == driveIsHome;
        int points = Math.max(homeMoved, awayMoved);
        if (forDrive) {
            if (points >= 6 && points <= 8) return Ending.TOUCHDOWN;
            if (points == 3) return Ending.FIELD_GOAL;
            return Ending.UNCLEAR;
        }
        return type.contains("punt") ? Ending.PUNT : Ending.TURNOVER;
    }

    /** Whether a drive that started in {@code startPeriod} is still going in another half (each overtime its own). */
    private static boolean crossesHalf(int startPeriod, int period) {
        return half(startPeriod) != half(period);
    }

    private static int half(int period) {
        return period <= 2 ? 1 : period <= 4 ? 2 : period;
    }

    private static boolean isTry(String type) {
        return type.contains("extra point") || type.contains("two-point") || type.contains("two point")
                || type.contains("2pt") || type.contains("conversion");
    }

    private static final List<String> SCRIMMAGE = List.of("rush", "pass", "sack", "kneel", "spike", "punt",
            "field goal", "fumble", "interception", "touchdown", "safety");

    private static boolean isScrimmage(String type) {
        for (String word : SCRIMMAGE) {
            if (type.contains(word)) return true;
        }
        return false;
    }
}
