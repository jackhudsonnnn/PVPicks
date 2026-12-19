package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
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

    @Test
    void canceledGamesWashEveryPlayerMode() {
        var postponed = new GameLookup.Game("NBA-1", League.NBA, GameStatus.POSTPONED, "canceled",
                FINAL_AT, null, new GameLookup.Team("BOS", null, List.of()), new GameLookup.Team("NYK", null, List.of()));
        assertThat(Bets.decide(props("23.5", true), postponed, null,
                SETTLED, new FakeTimeline())).isEqualTo(new SportsOutcome.Result.Wash("Game canceled or postponed"));
    }
}
