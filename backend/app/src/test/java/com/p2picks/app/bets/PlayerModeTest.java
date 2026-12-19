package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The player modes' automatic results: Player Props and King Of The Hill. */
class PlayerModeTest {
    private static final Instant FINAL_AT = Instant.parse("2026-11-15T03:00:00Z");
    private static final Instant SETTLED = FINAL_AT.plus(SportsOutcome.GRACE);
    private static final Instant OT = FINAL_AT.minus(Duration.ofMinutes(10));

    private static GameLookup.Game game(GameStatus status) {
        return new GameLookup.Game("NBA-1", League.NBA, status, null, FINAL_AT.minusSeconds(9000),
                status == GameStatus.FINAL ? FINAL_AT : null, new GameLookup.Team("BOS", 100, List.of()),
                new GameLookup.Team("NYK", 99, List.of()));
    }

    private static final Instant LOCKED = FINAL_AT.minus(Duration.ofHours(2));

    private static SportsBet props(String line, boolean overtime) {
        return Bets.props("a", "points", line, overtime, LOCKED);
    }

    @Test
    void overtimeOffUsesTheValuesBeforeOvertime() {
        FakeTimeline facts = new FakeTimeline().player("a", 30, 22, null);
        facts.overtime = OT;
        List<String> choices = List.of("Over", "Under");
        assertThat(Bets.decide(props("23.5", false),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Under"));
        assertThat(Bets.decide(props("23.5", true),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Over"));
    }

    @Test
    void playerPropsIsOverUnderOrPushOnAWholeLine() {
        List<String> choices = List.of("Over", "Under");
        FakeTimeline facts = new FakeTimeline().player("a", 25, 25, null);
        assertThat(Bets.decide(props("24.5", true),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Over"));
        facts.now.put("a", 20);
        assertThat(Bets.decide(props("24.5", true),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Under"));
        facts.now.put("a", 25);
        assertThat(Bets.decide(props("25", true),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Wash("Push"));
    }

    @Test
    void kingOfTheHillSettlesOnTheFirstToReachItOrNeitherAfterFinal() {
        List<String> choices = List.of("A Player", "B Player", "Neither");
        Instant early = FINAL_AT.minus(Duration.ofMinutes(60));
        FakeTimeline facts = new FakeTimeline().player("a", 31, 31, early.plusSeconds(60)).player("b", 30, 30, early);
        var terms = king("30", "30", true, choices);
        assertThat(Bets.decide(terms, game(GameStatus.LIVE), null, early, facts))
                .as("settles mid-game").isEqualTo(new SportsOutcome.Result.Winner("B Player"));
        facts.reached.put("a", early);
        assertThat(Bets.decide(terms, game(GameStatus.LIVE), null, early, facts))
                .isEqualTo(new SportsOutcome.Result.Wash(KingOfTheHillMode.SAME_UPDATE));
        FakeTimeline nobody = new FakeTimeline().player("a", 10, 10, null).player("b", 12, 12, null);
        assertThat(Bets.decide(terms, game(GameStatus.LIVE), null, early, nobody))
                .isEqualTo(new SportsOutcome.Result.Wait());
        assertThat(Bets.decide(terms, game(GameStatus.FINAL), null, SETTLED, nobody))
                .isEqualTo(new SportsOutcome.Result.Winner("Neither"));
        FakeTimeline inOvertime = new FakeTimeline().player("a", 31, 29, OT.plusSeconds(30)).player("b", 20, 20, null);
        inOvertime.overtime = OT;
        assertThat(Bets.decide(king("30", "30", false, choices),
                game(GameStatus.FINAL), null, SETTLED, inOvertime))
                .as("reached in overtime with overtime off doesn't count").isEqualTo(new SportsOutcome.Result.Winner("Neither"));
    }

    @Test
    void kingOfTheHillRacesEachPlayerToTheirOwnTarget() {
        List<String> choices = List.of("A Player (31)", "B Player (35)", "Neither");
        Instant early = FINAL_AT.minus(Duration.ofMinutes(60));
        // B reaches 30 first, but their target is 35; A reaches their own 31 a minute later.
        FakeTimeline facts = new FakeTimeline().player("a", 31, 31, null).player("b", 33, 33, null);
        facts.reached.put("a@30", early);
        facts.reached.put("a@31", early.plusSeconds(60));
        facts.reached.put("b@30", early.minusSeconds(60));
        assertThat(Bets.decide(king("31", "35", true, choices), game(GameStatus.LIVE), null, early, facts))
                .isEqualTo(new SportsOutcome.Result.Winner("A Player (31)"));
        assertThat(Bets.decide(king("30", "30", true, List.of("A Player", "B Player", "Neither")),
                game(GameStatus.LIVE), null, early, facts))
                .as("with one shared target B was first").isEqualTo(new SportsOutcome.Result.Winner("B Player"));
    }

    private static SportsBet king(String a, String b, boolean overtime, List<String> choices) {
        return king(a, b, overtime, choices, List.of("points", "points"));
    }

    private static SportsBet king(String a, String b, boolean overtime, List<String> choices, List<String> stats) {
        return Bets.king(List.of("a", "b"), stats, List.of(Integer.parseInt(a), Integer.parseInt(b)), overtime,
                choices, LOCKED);
    }

    @Test
    void kingOfTheHillRacesEachPlayerInTheirOwnStat() {
        List<String> choices = List.of("A Player (30 points)", "B Player (10 rebounds)", "Neither");
        Instant early = FINAL_AT.minus(Duration.ofMinutes(60));
        FakeTimeline facts = new FakeTimeline().player("a", 30, 30, null).player("b", 10, 10, null);
        // B reached 10 points early, which doesn't count: B's stat is rebounds, reached after A's 30 points.
        facts.reached.put("b/points@10", early.minusSeconds(120));
        facts.reached.put("a/points@30", early);
        facts.reached.put("b/rebounds@10", early.plusSeconds(60));
        assertThat(Bets.decide(king("30", "10", true, choices, List.of("points", "rebounds")),
                game(GameStatus.LIVE), null, early, facts)).isEqualTo(new SportsOutcome.Result.Winner(choices.get(0)));
    }

    /** An NBA scoring play by {@code scorer}, in game order. */
    private static GameTimeline.Play basket(long order, String scorer, int points, int period) {
        return new GameTimeline.Play(order, FINAL_AT.minusSeconds(3600 - order), period, true, points, null, null,
                List.of(scorer), "Jump Shot", null);
    }

    @Test
    void kingOfTheHillPlaysTellWhoReachedItFirstInTheSameUpdate() {
        List<String> choices = List.of("A Player", "B Player", "Neither");
        Instant update = FINAL_AT.minus(Duration.ofMinutes(60));
        // Both reach 30 in one stats update; the plays show B's last basket came first.
        FakeTimeline timeline = new FakeTimeline().player("a", 31, 31, update).player("b", 30, 30, update);
        timeline.playsOffered = true;
        timeline.plays.addAll(List.of(basket(1, "a", 28, 1), basket(2, "b", 28, 1), basket(3, "b", 2, 2),
                basket(4, "a", 3, 2)));
        var bet = king("30", "30", true, choices);
        assertThat(Bets.decide(bet, game(GameStatus.LIVE), null, update, timeline)).isEqualTo(new SportsOutcome.Result.Winner("B Player"));
        // Plays missing one of A's baskets: wait for them, then wash after two minutes.
        timeline.plays.removeLast();
        assertThat(Bets.decide(bet, game(GameStatus.LIVE), null, update.plusSeconds(119), timeline))
                .isEqualTo(new SportsOutcome.Result.Wait());
        assertThat(Bets.decide(bet, game(GameStatus.LIVE), null, update.plusSeconds(120), timeline))
                .isEqualTo(new SportsOutcome.Result.Wash(KingOfTheHillMode.SAME_UPDATE));
        // Rebounds aren't in the plays: the same update washes at once.
        assertThat(Bets.decide(king("30", "30", true, choices, List.of("points", "rebounds")),
                game(GameStatus.LIVE), null, update, timeline))
                .isEqualTo(new SportsOutcome.Result.Wash(KingOfTheHillMode.SAME_UPDATE));
        // Without play-by-play on the plan, as before.
        timeline.playsOffered = false;
        assertThat(Bets.decide(bet, game(GameStatus.LIVE), null, update, timeline))
                .isEqualTo(new SportsOutcome.Result.Wash(KingOfTheHillMode.SAME_UPDATE));
    }

    @Test
    void kingOfTheHillPlaysCountThreesAndLeaveOutOvertimeWhenItDoesntCount() {
        List<String> choices = List.of("A Player", "B Player", "Neither");
        Instant update = FINAL_AT.minus(Duration.ofMinutes(60));
        FakeTimeline threes = new FakeTimeline().player("a", 2, 2, update).player("b", 2, 2, update);
        threes.playsOffered = true;
        threes.plays.addAll(List.of(basket(1, "a", 3, 1), basket(2, "b", 3, 1), basket(3, "a", 2, 1),
                basket(4, "b", 3, 1), basket(5, "a", 3, 1)));
        assertThat(Bets.decide(Bets.king(List.of("a", "b"), List.of("threes", "threes"), List.of(2, 2), true,
                choices, FINAL_AT.minus(Duration.ofHours(2))), game(GameStatus.LIVE), null, update, threes))
                .as("a 2 isn't a three").isEqualTo(new SportsOutcome.Result.Winner("B Player"));
        // Overtime off: A's 30th point came in an overtime play, so the plays can't show A reaching it in regulation.
        FakeTimeline overtime = new FakeTimeline().player("a", 30, 30, update).player("b", 30, 30, update);
        overtime.playsOffered = true;
        overtime.overtime = OT;
        overtime.plays.addAll(List.of(basket(1, "b", 30, 4), basket(2, "a", 28, 4), basket(3, "a", 2, 5)));
        assertThat(Bets.decide(king("30", "30", false, choices), game(GameStatus.LIVE), null,
                update.plusSeconds(120), overtime)).isEqualTo(new SportsOutcome.Result.Wash(KingOfTheHillMode.SAME_UPDATE));
    }

    @Test
    void canceledGamesWashEveryPlayerMode() {
        var postponed = new GameLookup.Game("NBA-1", League.NBA, GameStatus.POSTPONED, "canceled",
                FINAL_AT, null, new GameLookup.Team("BOS", null, List.of()), new GameLookup.Team("NYK", null, List.of()));
        assertThat(Bets.decide(props("23.5", true), postponed, null,
                SETTLED, new FakeTimeline())).isEqualTo(new SportsOutcome.Result.Wash("Game canceled or postponed"));
    }
}
