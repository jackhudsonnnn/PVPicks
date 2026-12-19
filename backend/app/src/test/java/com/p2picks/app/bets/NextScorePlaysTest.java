package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup.ScoreUpdate;
import com.p2picks.app.sports.PlayerStatsLookup.ScoringTotals;
import com.p2picks.app.sports.PlayerStatsLookup.TeamScoring;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Next Score decided from the play-by-play, and its fallback to team totals. */
class NextScorePlaysTest {
    /** The bet's start (lock plus the window), when its baseline is taken. */
    private static final Instant START = Instant.parse("2026-11-15T19:00:15Z");
    private static final Instant FINAL_AT = START.plusSeconds(3600);
    private static final SportsOutcome.Result WAIT = new SportsOutcome.Result.Wait();

    /** Builds a game's scoreboard updates and plays, seconds relative to the start. DET hosts GB; BOS hosts NYK. */
    private static final class Feed {
        final League league;
        final FakeTimeline timeline = new FakeTimeline();
        long order;

        Feed(League league) {
            this.league = league;
            timeline.playsOffered = true;
        }

        Feed score(int seconds, int home, int away) {
            timeline.scores.add(new ScoreUpdate(START.plusSeconds(seconds), 2, home, away));
            return this;
        }

        /** A play first seen at {@code seconds}, with the score after it. */
        Feed play(int seconds, int home, int away) {
            timeline.plays.add(new GameTimeline.Play(++order, START.plusSeconds(seconds), 2, true, null, home, away,
                    List.of(), "Shot", null));
            return this;
        }

        /** Both: the scoreboard and the play show the score at the same moment. */
        Feed scored(int seconds, int home, int away) {
            return score(seconds, home, away).play(seconds, home, away);
        }

        SportsOutcome.Result decide(GameStatus status, Instant now) {
            ScoreUpdate last = timeline.scores.isEmpty() ? new ScoreUpdate(START, null, 0, 0)
                    : timeline.scores.getLast();
            boolean nfl = league == League.NFL;
            GameLookup.Game game = new GameLookup.Game(nfl ? "NFL-1" : "NBA-1", league, status, null,
                    START.minusSeconds(3600), status == GameStatus.FINAL ? FINAL_AT : null,
                    new GameLookup.Team(nfl ? "DET" : "BOS", last.home(), List.of()),
                    new GameLookup.Team(nfl ? "GB" : "NYK", last.away(), List.of()));
            SportsBet bet = Bets.nextScore(nfl ? NextScoreOutcome.choices(League.NFL, "GB", "DET")
                    : NextScoreOutcome.choices(League.NBA, "NYK", "BOS"), START);
            return Bets.decide(bet, game, null, now, timeline);
        }

        SportsOutcome.Result live() {
            return decide(GameStatus.LIVE, START.plusSeconds(1800));
        }
    }

    private static SportsOutcome.Result winner(String choice) {
        return new SportsOutcome.Result.Winner(choice);
    }

    /** DET 7 – GB 3 at the start, plays caught up. */
    private static Feed nfl() {
        return new Feed(League.NFL).scored(-300, 0, 3).scored(-200, 6, 3).scored(-190, 7, 3);
    }

    @Test
    void theFirstScoringPlayAfterTheStartDecidesByHowMuchItScored() {
        assertThat(nfl().scored(60, 13, 3).scored(70, 14, 3).live()).isEqualTo(winner("DET touchdown"));
        assertThat(nfl().scored(60, 7, 6).live()).isEqualTo(winner("GB field goal"));
        assertThat(nfl().scored(60, 7, 10).live()).as("a touchdown with its extra point in the play")
                .isEqualTo(winner("GB touchdown"));
        assertThat(nfl().live()).as("nothing yet").isEqualTo(WAIT);
    }

    @Test
    void safetiesExtraPointsAndTwoPointPlaysAreSkipped() {
        assertThat(nfl().scored(60, 7, 5).scored(400, 10, 5).live()).as("a safety, then a field goal")
                .isEqualTo(winner("DET field goal"));
        // A DET touchdown just before the start, its try after it, then a GB touchdown.
        Feed late = new Feed(League.NFL).scored(-60, 6, 0).scored(30, 8, 0).scored(400, 8, 6);
        assertThat(late.live()).isEqualTo(winner("GB touchdown"));
    }

    @Test
    void aPlayTheFeedShowedByTheStartIsBeforeTheBet() {
        // The field goal's play came in just after the start, but the scoreboard already showed it: it doesn't count.
        Feed lagging = new Feed(League.NFL).score(-10, 3, 0).play(20, 3, 0).scored(300, 3, 7);
        assertThat(lagging.live()).isEqualTo(winner("GB touchdown"));
        // The play was seen before the scoreboard caught up: also before the bet.
        Feed ahead = new Feed(League.NFL).play(-5, 0, 3).score(10, 0, 3).scored(300, 6, 3);
        assertThat(ahead.live()).isEqualTo(winner("DET touchdown"));
    }

    @Test
    void theExactOrderTellsTwoQuickBasketsApart() {
        // Two baskets between stats updates washed on team totals; plays keep their order.
        Feed quick = new Feed(League.NBA).scored(-60, 10, 8).scored(20, 12, 8).scored(24, 12, 11);
        assertThat(quick.live()).isEqualTo(winner("BOS 2"));
        // Free throws are skipped.
        Feed freeThrows = new Feed(League.NBA).scored(-60, 10, 8).scored(20, 10, 9).scored(21, 10, 10)
                .scored(40, 13, 10);
        assertThat(freeThrows.live()).isEqualTo(winner("BOS 3"));
    }

    @Test
    void noCountedPlayByFinalIsNoMoreScoresOnceThePlaysCaughtUp() {
        Feed lastSecond = nfl().scored(600, 7, 5);
        assertThat(lastSecond.decide(GameStatus.FINAL, FINAL_AT.plus(SportsOutcome.GRACE)))
                .isEqualTo(winner("No more scores"));
        assertThat(lastSecond.decide(GameStatus.FINAL, FINAL_AT)).as("the grace period").isEqualTo(WAIT);
    }

    @Test
    void aScoreWithoutItsPlayWaitsTwoMinutesThenTeamTotalsDecide() {
        Feed waiting = nfl().score(60, 14, 3);
        assertThat(waiting.decide(GameStatus.LIVE, START.plusSeconds(179))).isEqualTo(WAIT);
        // After two minutes: team totals, which show DET's touchdown after the start.
        waiting.timeline.totals.add(new ScoringTotals(START.minusSeconds(100), new TeamScoring(1, 0, 1),
                new TeamScoring(0, 1, 0)));
        waiting.timeline.totals.add(new ScoringTotals(START.plusSeconds(70), new TeamScoring(2, 0, 2),
                new TeamScoring(0, 1, 0)));
        assertThat(waiting.decide(GameStatus.LIVE, START.plusSeconds(180))).isEqualTo(winner("DET touchdown"));
        // The play arrives within the wait: it decides.
        assertThat(nfl().score(60, 10, 3).play(120, 10, 3).live()).isEqualTo(winner("DET field goal"));
    }

    @Test
    void aPlayThatDoesntReadAsOneScoreFallsBackToTeamTotals() {
        // Both teams' scores move in one play; with no team totals to read, the totals logic waits.
        assertThat(nfl().scored(60, 14, 6).live()).isEqualTo(WAIT);
        // A jump no single play makes.
        assertThat(nfl().scored(60, 7, 13).live()).isEqualTo(WAIT);
        // Part of the play's points were already on the scoreboard by the start.
        Feed straddle = new Feed(League.NFL).score(-10, 1, 0).play(30, 7, 0);
        assertThat(straddle.live()).isEqualTo(WAIT);
    }

    @Test
    void withoutPlayByPlayOnThePlanOnlyTeamTotalsCount() {
        Feed feed = nfl().scored(60, 13, 3);
        feed.timeline.playsOffered = false;
        assertThat(feed.live()).as("team totals don't show it yet").isEqualTo(WAIT);
    }
}
