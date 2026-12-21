package com.p2picks.app.bets;

import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.FeedGame;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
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
import java.util.function.Supplier;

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
 * <p>Kickoffs are the only boundary (owner decision, 2026-12-21): a kickoff that comes while a drive is still open
 * cuts it short, which is how the NFL starts each half and each overtime, playoff overtime included, so no rule
 * knows which periods make a half. The feed's own end-of-half, end-of-regulation and end-of-game markers only clear
 * who has the ball, and a play from scrimmage right after one (no kickoff) ends the open drive as unreadable. A drive
 * whose ending the plays didn't show (a score on a play that doesn't count for possession, points for the kicking
 * team on a kickoff, the other team's play with no change of the ball before it) ends as unreadable too, never as a
 * guessed result.
 *
 * <p>The bet covers the first drive whose first play wasn't seen by its start, whichever team has it: pregame, the
 * opening kickoff; at halftime, the second half's; between drives, the next one; mid-drive, the one after (owner
 * decisions, 2026-12-19 and 2026-12-21). It washes when a kickoff or the game's end cuts the drive short, when the
 * game ends before it, and when the ending can't be read (a play that moves both scores or by an amount no ending
 * scores, a missing play): after up to {@link SportsOutcome#PLAY_LAG}, so a revised play can still settle it (owner
 * decision, 2026-12-19). A result settles when its play is seen and stands if the provider revises the play later.
 *
 * <p>Live stats show the drive as one line, the same for everyone ({@link #state}).
 */
final class PredictDriveMode implements SportsMode {
    static final List<String> CHOICES = List.of("Touchdown", "Field goal", "Punt", "Turnover");
    static final String UNCLEAR = "Couldn't tell how the drive ended";
    static final String HALF_ENDED = "The half or game ended mid-drive";
    static final String GAME_ENDED = "The game ended before the drive";
    static final String STATE_LABEL = "Drive";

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

    /**
     * Before lock, what the bet will cover and who has the ball; after it, the drive it covers: "Next drive after
     * lock (DET has the ball)", "KC's drive, Q2, 5 plays", "Ended: Punt" (owner decision, 2026-12-21).
     */
    @Override
    public State state(SportsBet bet, Supplier<Instant> countingFrom, GameLookup.Game game, GameTimeline timeline) {
        Reading reading = read(timeline.plays(), game.home().abbreviation());
        String ball = reading.hasBall();
        if (bet.lockedAt() == null) {
            return new State(STATE_LABEL, "Covers the first drive to start after picks lock."
                    + (ball == null ? "" : " " + ball + " has the ball now."));
        }
        Instant from = countingFrom.get();
        Drive covered = from == null ? null : covered(reading.drives(), from);
        boolean over = game.status() == GameStatus.FINAL;
        if (covered == null) {
            return new State(STATE_LABEL, over && from != null ? GAME_ENDED
                    : "Next drive after lock" + (ball == null ? "" : " (" + ball + " has the ball)"));
        }
        if (covered.ending == null && !over) {
            String plays = covered.plays == 0 ? "kickoff" : covered.plays + (covered.plays == 1 ? " play" : " plays");
            return new State(STATE_LABEL, covered.team + "'s drive, " + FeedGame.quarter(covered.lastPeriod) + ", "
                    + plays);
        }
        Ending ending = covered.ending == null ? Ending.HALF : covered.ending;
        return new State(STATE_LABEL, switch (ending) {
            case TOUCHDOWN -> "Ended: " + CHOICES.get(0);
            case FIELD_GOAL -> "Ended: " + CHOICES.get(1);
            case PUNT -> "Ended: " + CHOICES.get(2);
            case TURNOVER -> "Ended: " + CHOICES.get(3);
            case HALF -> "Cut short: the half or game ended";
            case UNCLEAR -> "Ended: couldn't tell how";
        });
    }

    /** The first drive that started after {@code from}, or null. */
    private static Drive covered(List<Drive> drives, Instant from) {
        for (Drive drive : drives) {
            if (drive.startSeen.isAfter(from)) return drive;
        }
        return null;
    }

    @Override
    public SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline) {
        SportsOutcome.Result interrupted = SportsOutcome.interruption(game, suspendedSince, now);
        if (interrupted != null) return interrupted;
        Instant from = bet.lockedAt();
        if (from == null) return new SportsOutcome.Result.Wait();
        List<GameTimeline.Play> plays = timeline.plays();
        Drive covered = covered(drives(plays, game.home().abbreviation()), from);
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
     * One drive: the team with the ball, when its first play was first seen, its plays from scrimmage so far and the
     * period of the latest, and how it ended (null while open) with when that was first seen.
     */
    static final class Drive {
        final String team;
        final Instant startSeen;
        int plays;
        int lastPeriod;
        Ending ending;
        Instant endSeen;

        Drive(String team, Instant startSeen, int period) {
            this.team = team;
            this.startSeen = startSeen;
            this.lastPeriod = period;
        }

        void end(Ending how, Instant seen) {
            if (ending != null) return;
            ending = how;
            endSeen = seen;
        }
    }

    /** The drives in the plays, and who has the ball now (null between a score or a half's end and the kickoff). */
    record Reading(List<Drive> drives, String hasBall) {}

    /** The drives in the plays, in game order (see the class comment for the rules). */
    static List<Drive> drives(List<GameTimeline.Play> plays, String homeTeam) {
        return read(plays, homeTeam).drives();
    }

    static Reading read(List<GameTimeline.Play> plays, String homeTeam) {
        List<Drive> drives = new ArrayList<>();
        Drive current = null;
        String possession = null;
        boolean kickNext = false;
        boolean halfEnded = false;
        int home = 0;
        int away = 0;
        int period = 1;
        for (GameTimeline.Play play : plays) {
            String type = play.type() == null ? "" : play.type().toLowerCase(Locale.ROOT);
            if (play.period() != null) period = play.period();
            // A score below one already seen is a provider glitch (a stray 0-0 mid-game), read as missing: an
            // overturned score is corrected on its own play, not on the plays after it.
            int homeMoved = play.home() == null ? 0 : Math.max(0, play.home() - home);
            int awayMoved = play.away() == null ? 0 : Math.max(0, play.away() - away);
            home += homeMoved;
            away += awayMoved;
            boolean scored = homeMoved > 0 || awayMoved > 0;
            // After a score the next kick is the kickoff (a free kick after a safety may be a punt).
            boolean kickoff = type.contains("kickoff") || (kickNext && type.contains("punt"));
            if (isTry(type) || play.team() == null || (!kickoff && !isScrimmage(type))) {
                // Points on a play that doesn't count for possession: the drive's ending isn't in its plays. A try
                // after a touchdown changes nothing, as that drive has already ended.
                if (scored && current != null) current.end(Ending.UNCLEAR, play.firstSeenAt());
                if (scored) kickNext = true;
                if (scored || HALF_MARKERS.contains(type)) possession = null;
                if (HALF_MARKERS.contains(type)) halfEnded = true;
                continue;
            }
            kickNext = false;
            boolean kickMissing = halfEnded && !kickoff;
            halfEnded = false;
            if (kickoff) {
                // The team it lists has the ball: the receiver, or the kicking team after an onside recovery.
                boolean listedIsHome = play.team().equals(homeTeam);
                int listedMoved = listedIsHome ? homeMoved : awayMoved;
                int otherMoved = listedIsHome ? awayMoved : homeMoved;
                boolean returned = listedMoved >= 6 && listedMoved <= 8 && otherMoved == 0;
                // A kickoff while a drive is open cuts it short; points from before the kick mean a play went missing.
                if (current != null) current.end(scored && !returned ? Ending.UNCLEAR : Ending.HALF, play.firstSeenAt());
                current = new Drive(play.team(), play.firstSeenAt(), period);
                drives.add(current);
                if (returned) current.end(Ending.TOUCHDOWN, play.firstSeenAt());
                possession = returned ? null : play.team();
                kickNext = returned;
                continue;
            }
            // The play's offense: whoever had the ball before it. The team it lists has the ball after it.
            String offense = possession == null ? play.team() : possession;
            String after = play.team();
            // A half's end is always followed by a kickoff: a play from scrimmage instead means it went missing, and
            // the drive open at the half can't be told from the one after it.
            if (kickMissing && current != null) current.end(Ending.UNCLEAR, play.firstSeenAt());
            if (current == null || current.ending != null || !offense.equals(current.team)) {
                // A new drive: the first one seen, the same team again after its drive ended (a punt it recovered),
                // or the other team's play while a drive was open, whose ending the plays didn't show.
                if (current != null) current.end(Ending.UNCLEAR, play.firstSeenAt());
                current = new Drive(offense, play.firstSeenAt(), period);
                drives.add(current);
            }
            current.plays++;
            current.lastPeriod = period;
            Ending ending = ending(type, current.team.equals(homeTeam), homeMoved, awayMoved);
            if (ending == null && !after.equals(current.team)) {
                ending = type.contains("punt") ? Ending.PUNT : Ending.TURNOVER;
            }
            if (ending != null) current.end(ending, play.firstSeenAt());
            possession = scored ? null : after;
            kickNext = scored;
        }
        return new Reading(List.copyOf(drives), possession);
    }

    /** The feed's markers after which nobody has the ball until a kickoff. */
    private static final Set<String> HALF_MARKERS = Set.of("end of half", "end of regulation", "end of game");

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
