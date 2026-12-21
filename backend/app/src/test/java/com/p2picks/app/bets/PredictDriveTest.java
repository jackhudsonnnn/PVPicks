package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup.ScoreUpdate;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Predict Drive: drives read from the plays, which one the bet covers, and how it ended. DET hosts GB. */
class PredictDriveTest {
    private static final Instant START = Instant.parse("2026-11-15T19:00:15Z");
    private static final Instant FINAL_AT = START.plusSeconds(7200);
    private static final SportsOutcome.Result WAIT = new SportsOutcome.Result.Wait();

    /** Plays first seen at seconds relative to the bet's start, with the score after each. */
    private static final class Feed {
        final FakeTimeline timeline = new FakeTimeline();
        long order;
        int period = 1;
        int home;
        int away;

        Feed() {
            timeline.playsOffered = true;
        }

        Feed period(int period) {
            this.period = period;
            return this;
        }

        /** A play that leaves the score as it was. */
        Feed play(int seconds, String type, String team) {
            return play(seconds, type, team, home, away);
        }

        /** A play and the score after it; the scoreboard shows the score at the same moment. */
        Feed play(int seconds, String type, String team, int home, int away) {
            Instant at = START.plusSeconds(seconds);
            timeline.plays.add(new GameTimeline.Play(++order, at, period, home != this.home || away != this.away,
                    null, home, away, List.of(), type, team));
            if (home != this.home || away != this.away) timeline.scores.add(new ScoreUpdate(at, period, home, away));
            this.home = home;
            this.away = away;
            return this;
        }

        /** The scoreboard alone. */
        Feed board(int seconds, int home, int away) {
            timeline.scores.add(new ScoreUpdate(START.plusSeconds(seconds), period, home, away));
            return this;
        }

        GameLookup.Game game(GameStatus status) {
            ScoreUpdate last = timeline.scores.isEmpty() ? new ScoreUpdate(START, null, 0, 0)
                    : timeline.scores.getLast();
            return new GameLookup.Game("NFL-1", League.NFL, status, null, START.minusSeconds(600),
                    status == GameStatus.FINAL ? FINAL_AT : null, new GameLookup.Team("DET", last.home(), List.of()),
                    new GameLookup.Team("GB", last.away(), List.of()));
        }

        SportsOutcome.Result decide(GameStatus status, Instant now) {
            return Bets.decide(Bets.predictDrive(START), game(status), null, now, timeline);
        }

        /** Live stats' drive line: before lock, or locked and counting from {@code from} (null: not yet). */
        String state(boolean locked, Instant from, GameStatus status) {
            SportsBet bet = Bets.predictDrive(locked ? START.minusSeconds(5) : null);
            SportsMode.State state = bet.definition().state(bet, () -> from, game(status), timeline);
            assertThat(state.label()).isEqualTo("Drive");
            return state.text();
        }

        String state() {
            return state(true, START, GameStatus.LIVE);
        }

        SportsOutcome.Result live() {
            return decide(GameStatus.LIVE, START.plusSeconds(3000));
        }

        SportsOutcome.Result live(int seconds) {
            return decide(GameStatus.LIVE, START.plusSeconds(seconds));
        }
    }

    private static SportsOutcome.Result winner(String choice) {
        return new SportsOutcome.Result.Winner(choice);
    }

    private static SportsOutcome.Result wash(String reason) {
        return new SportsOutcome.Result.Wash(reason);
    }

    /** Pregame: the opening kickoff to GB starts the drive the bet covers. */
    private static Feed opening() {
        return new Feed().play(10, "Kickoff", "GB").play(20, "Rush", "GB").play(30, "Pass Reception", "GB");
    }

    @Test
    void aTouchdownEndsTheDriveAndItsTryDoesNotMatter() {
        assertThat(opening().play(40, "Passing Touchdown", "GB", 0, 6).play(50, "Extra Point Good", "GB", 0, 7)
                .live()).isEqualTo(winner("Touchdown"));
    }

    @Test
    void aFieldGoal() {
        assertThat(opening().play(40, "Field Goal Good", "GB", 0, 3).live()).isEqualTo(winner("Field goal"));
    }

    @Test
    void aPuntEvenWhenReturnedForAScore() {
        // A punt lists the receiving team (the team with the ball after it).
        assertThat(opening().play(40, "Punt", "DET").live()).isEqualTo(winner("Punt"));
        assertThat(opening().play(40, "Punt Return Touchdown", "DET", 6, 0).live()).isEqualTo(winner("Punt"));
        assertThat(opening().play(40, "Muffed Punt Recovery (Opponent)", "GB").live()).as("the kicking team recovers")
                .isEqualTo(winner("Punt"));
    }

    @Test
    void theOtherTeamWithTheBallIsATurnover() {
        // A play that leaves DET with the ball: a turnover on downs, an interception, a lost fumble, a missed field
        // goal. The play lists DET, the team with the ball after it.
        Feed feed = opening().play(40, "Pass Incompletion", "GB").play(45, "Penalty", "DET").play(48, "Timeout", "DET");
        assertThat(feed.live()).as("penalties and timeouts don't change who has the ball").isEqualTo(WAIT);
        assertThat(feed.play(50, "Pass Incompletion", "DET").live()).as("fourth down").isEqualTo(winner("Turnover"));
        assertThat(opening().play(40, "Pass Interception Return", "DET").live()).isEqualTo(winner("Turnover"));
        assertThat(opening().play(40, "Sack Opp Fumble Recovery", "DET").live()).isEqualTo(winner("Turnover"));
        assertThat(opening().play(40, "Field Goal Missed", "DET").live()).isEqualTo(winner("Turnover"));
        assertThat(opening().play(40, "Blocked Field Goal", "DET").live()).isEqualTo(winner("Turnover"));
        assertThat(opening().play(40, "Fumble Recovery (Own)", "GB").live()).as("GB kept it").isEqualTo(WAIT);
        assertThat(opening().play(40, "Pass Incompletion", "GB").play(60, "Rush", "DET").live())
                .as("DET with the ball without a play that showed the change").isEqualTo(winner("Turnover"));
    }

    @Test
    void pointsForTheOtherTeamAreATurnover() {
        assertThat(opening().play(40, "Interception Return Touchdown", "DET", 6, 0).live())
                .isEqualTo(winner("Turnover"));
        assertThat(opening().play(40, "Safety", "GB", 2, 0).live()).isEqualTo(winner("Turnover"));
    }

    @Test
    void aKickoffReturnedForATouchdownIsATouchdown() {
        assertThat(new Feed().play(10, "Kickoff Return Touchdown", "GB", 0, 6).live())
                .isEqualTo(winner("Touchdown"));
    }

    @Test
    void anOnsideRecoveryIsTheKickingTeamsDrive() {
        // The kickoff lists the team that recovered it.
        Feed feed = new Feed().play(10, "Kickoff", "DET").play(20, "Rush", "DET").play(30, "Punt", "GB");
        assertThat(feed.live()).isEqualTo(winner("Punt"));
    }

    @Test
    void midDriveTheBetCoversTheNextDrive() {
        Feed feed = new Feed().play(-30, "Kickoff", "GB").play(-20, "Rush", "GB").play(40, "Punt", "DET");
        assertThat(feed.live()).as("GB's punt ends the drive under way at the start").isEqualTo(WAIT);
        assertThat(feed.play(60, "Rush", "DET").play(70, "Rushing Touchdown", "DET", 6, 0).live())
                .isEqualTo(winner("Touchdown"));
    }

    @Test
    void betweenDrivesTheBetCoversTheNextOne() {
        // GB punted before the start; DET's first play comes after it.
        Feed feed = new Feed().play(-30, "Kickoff", "GB").play(-20, "Punt", "DET").play(30, "Sack", "DET")
                .play(40, "Field Goal Good", "DET", 3, 0);
        assertThat(feed.live()).isEqualTo(winner("Field goal"));
    }

    @Test
    void theHalfEndingMidDriveWashesAtTheNextKickoff() {
        Feed feed = opening().period(2).play(40, "Rush", "GB").play(45, "End of Half", "GB");
        assertThat(feed.live()).as("halftime: the drive is cut short only by the kickoff").isEqualTo(WAIT);
        assertThat(feed.period(3).play(60, "Kickoff", "DET").live()).isEqualTo(wash(PredictDriveMode.HALF_ENDED));
        assertThat(opening().period(4).play(40, "Rush", "GB").play(45, "End of Regulation", "GB").period(5)
                .play(60, "Kickoff", "DET").live()).as("into overtime").isEqualTo(wash(PredictDriveMode.HALF_ENDED));
    }

    @Test
    void aDriveGoesOnAcrossPeriodsWithoutAKickoff() {
        // Into the second quarter, and from one playoff overtime period into the next: no rule knows which periods
        // make a half, only the kickoff that starts one ends a drive.
        assertThat(opening().period(2).play(40, "Rush", "GB").play(50, "Passing Touchdown", "GB", 0, 7).live())
                .isEqualTo(winner("Touchdown"));
        Feed overtime = new Feed().period(5).play(10, "Kickoff", "GB").play(20, "Rush", "GB").play(25, "End Period",
                "GB").period(6).play(30, "Pass Reception", "GB").play(40, "Field Goal Good", "GB", 0, 3);
        assertThat(overtime.live()).isEqualTo(winner("Field goal"));
    }

    @Test
    void theHalfsMarkerClearsWhoHasTheBall() {
        // The second half's kickoff never came through: DET's first play isn't read as taking GB's ball.
        Feed feed = opening().period(2).play(40, "Rush", "GB").play(45, "End of Half", "GB").period(3)
                .play(60, "Rush", "DET");
        assertThat(feed.live()).isEqualTo(wash(PredictDriveMode.UNCLEAR));
        // Or GB's again: the drive open at the half doesn't run on into the second half.
        Feed same = opening().period(2).play(40, "Rush", "GB").play(45, "End of Half", "GB").period(3)
                .play(60, "Rush", "GB").play(70, "Passing Touchdown", "GB", 0, 7);
        assertThat(same.live()).isEqualTo(wash(PredictDriveMode.UNCLEAR));
    }

    @Test
    void theGameEndingMidDriveOrBeforeItWashes() {
        assertThat(opening().decide(GameStatus.FINAL, FINAL_AT.plusSeconds(1500)))
                .isEqualTo(wash(PredictDriveMode.HALF_ENDED));
        assertThat(new Feed().play(-20, "Rush", "GB").decide(GameStatus.FINAL, FINAL_AT.plusSeconds(1500)))
                .isEqualTo(wash(PredictDriveMode.GAME_ENDED));
        assertThat(opening().decide(GameStatus.FINAL, FINAL_AT.plusSeconds(60))).as("within the grace period")
                .isEqualTo(WAIT);
    }

    @Test
    void anUnreadableEndingWaitsForARevisionThenWashes() {
        Feed feed = opening().play(40, "Pass Reception", "GB", 0, 4);
        assertThat(feed.live(100)).isEqualTo(WAIT);
        assertThat(feed.live(161)).isEqualTo(wash(PredictDriveMode.UNCLEAR));
        assertThat(opening().play(40, "Rush", "GB", 3, 3).live()).as("both scores moved")
                .isEqualTo(wash(PredictDriveMode.UNCLEAR));
    }

    @Test
    void aKickoffCutsAnOpenDriveShort() {
        assertThat(opening().play(60, "Kickoff", "GB").live()).isEqualTo(wash(PredictDriveMode.HALF_ENDED));
    }

    @Test
    void pointsThePlaysDidntShowScoringAreUnreadable() {
        // GB's touchdown play went missing: its points first show on the kickoff that followed.
        assertThat(opening().play(60, "Kickoff", "DET", 0, 7).live()).isEqualTo(wash(PredictDriveMode.UNCLEAR));
        // A safety on a penalty: points on a play that doesn't count for who has the ball.
        assertThat(opening().play(40, "Penalty", "GB", 2, 0).live()).isEqualTo(wash(PredictDriveMode.UNCLEAR));
        // A return touchdown on the kickoff is the receiving team's drive, not a missing play.
        assertThat(new Feed().play(10, "Kickoff", "GB", 0, 7).live()).isEqualTo(winner("Touchdown"));
    }

    @Test
    void aFreeKickAfterASafetyStartsTheNextDriveEvenAsAPunt() {
        // GB's drive (before the start) ends in a safety; GB's free kick is a punt that DET fields.
        Feed feed = new Feed().play(-30, "Kickoff", "GB").play(-20, "Rush", "GB").play(10, "Safety", "DET", 2, 0)
                .play(20, "Punt", "DET").play(30, "Rush", "DET").play(40, "Rushing Touchdown", "DET", 8, 0);
        assertThat(feed.live()).isEqualTo(winner("Touchdown"));
    }

    @Test
    void theScoreboardAheadOfThePlaysWaitsForThemLikeAnyEnding() {
        // Late plays treat every ending alike: a scoring drive the scoreboard already shows waits, as an unscored
        // punt drive does, however long (the no-result limit is the backstop), and past Final's grace too.
        Feed scored = opening().board(40, 0, 7);
        assertThat(scored.live(100)).isEqualTo(WAIT);
        assertThat(scored.live(3000)).isEqualTo(WAIT);
        assertThat(scored.decide(GameStatus.FINAL, FINAL_AT.plusSeconds(1500))).as("Final, plays still behind")
                .isEqualTo(WAIT);
        assertThat(opening().live(3000)).as("a punt drive the plays haven't shown").isEqualTo(WAIT);
        assertThat(scored.play(2900, "Passing Touchdown", "GB", 0, 7).live(3000)).as("the play came late")
                .isEqualTo(winner("Touchdown"));
    }

    @Test
    void aPlaySeenAtTheStartCountsAsBefore() {
        // The kickoff seen by the start's own fetch: that drive was under way, so the bet covers the next one.
        Feed feed = new Feed().play(0, "Kickoff", "GB").play(20, "Punt", "DET").play(30, "Rush", "DET")
                .play(40, "Punt", "GB");
        assertThat(feed.live()).isEqualTo(winner("Punt"));
        assertThat(new Feed().play(0, "Kickoff", "GB").play(20, "Field Goal Good", "GB", 0, 3).play(30, "Kickoff",
                "DET").play(40, "Rushing Touchdown", "DET", 6, 3).live()).isEqualTo(winner("Touchdown"));
    }

    @Test
    void beforeLockTheLineSaysWhichDriveItCoversAndWhoHasTheBall() {
        assertThat(new Feed().state(false, null, GameStatus.SCHEDULED))
                .isEqualTo("Covers the first drive to start after picks lock.");
        assertThat(opening().state(false, null, GameStatus.LIVE))
                .isEqualTo("Covers the first drive to start after picks lock. GB has the ball now.");
        assertThat(opening().play(40, "Passing Touchdown", "GB", 0, 7).state(false, null, GameStatus.LIVE))
                .as("a kickoff comes next").isEqualTo("Covers the first drive to start after picks lock.");
        assertThat(opening().play(40, "End of Half", "GB").state(false, null, GameStatus.LIVE)).as("halftime")
                .isEqualTo("Covers the first drive to start after picks lock.");
    }

    @Test
    void afterLockTheLineFollowsTheCoveredDrive() {
        Feed underWay = new Feed().play(-30, "Kickoff", "GB").play(-20, "Rush", "GB");
        assertThat(underWay.state()).isEqualTo("Next drive after lock (GB has the ball)");
        assertThat(underWay.state(true, null, GameStatus.LIVE)).as("not counting yet")
                .isEqualTo("Next drive after lock (GB has the ball)");
        assertThat(new Feed().play(10, "Kickoff", "GB").state()).isEqualTo("GB's drive, Q1, kickoff");
        assertThat(new Feed().play(10, "Kickoff", "GB").play(20, "Rush", "GB").state())
                .isEqualTo("GB's drive, Q1, 1 play");
        assertThat(opening().period(2).play(40, "Sack", "GB").state()).isEqualTo("GB's drive, Q2, 3 plays");
        assertThat(opening().play(40, "Punt", "DET").state()).isEqualTo("Ended: Punt");
        assertThat(opening().play(40, "Passing Touchdown", "GB", 0, 7).state()).isEqualTo("Ended: Touchdown");
        assertThat(opening().play(60, "Kickoff", "GB").state()).isEqualTo("Cut short: the half or game ended");
        assertThat(opening().state(true, START, GameStatus.FINAL)).isEqualTo("Cut short: the half or game ended");
        assertThat(underWay.state(true, START, GameStatus.FINAL)).isEqualTo("The game ended before the drive");
        assertThat(opening().play(40, "Rush", "GB", 3, 3).state()).isEqualTo("Ended: couldn't tell how");
    }
}
