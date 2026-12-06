package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.League;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlayerOutcomeTest {
    private static final Instant FINAL_AT = Instant.parse("2026-11-15T03:00:00Z");
    private static final Instant SETTLED = FINAL_AT.plus(SportsOutcome.GRACE);
    private static final Instant OT = FINAL_AT.minus(Duration.ofMinutes(10));

    private static GameLookup.Game game(GameStatus status) {
        return new GameLookup.Game("NBA-1", League.NBA, status, null, FINAL_AT.minusSeconds(9000),
                status == GameStatus.FINAL ? FINAL_AT : null, new GameLookup.Team("BOS", 100, List.of()),
                new GameLookup.Team("NYK", 99, List.of()));
    }

    /** Stats per player: current value, value before overtime, and when they first reached a number. */
    private static final class Facts implements PlayerOutcome.Facts {
        final Map<String, Integer> now = new HashMap<>();
        final Map<String, Integer> regulation = new HashMap<>();
        final Map<String, Instant> reached = new HashMap<>();
        final Map<String, Boolean> played = new HashMap<>();
        Instant overtime;

        Facts player(String id, int value, int beforeOvertime, Instant reachedAt) {
            now.put(id, value);
            regulation.put(id, beforeOvertime);
            if (reachedAt != null) reached.put(id, reachedAt);
            played.put(id, true);
            return this;
        }

        @Override
        public boolean played(String playerId) {
            return played.getOrDefault(playerId, false);
        }

        @Override
        public int value(String playerId, String stat) {
            return now.getOrDefault(playerId, 0);
        }

        @Override
        public Instant overtimeStart() {
            return overtime;
        }

        @Override
        public int valueBefore(String playerId, String stat, Instant cutoff) {
            return regulation.getOrDefault(playerId, 0);
        }

        @Override
        public Instant firstReached(String playerId, String stat, int target) {
            // "id/stat@target" or "id@target" when a test needs a specific stat or target, else "id" for any.
            Instant inStat = reached.get(playerId + "/" + stat + "@" + target);
            return inStat != null ? inStat : reached.getOrDefault(playerId + "@" + target, reached.get(playerId));
        }
    }

    private static SportsOutcome.Terms terms(String mode, String line, boolean overtime, List<String> choices,
            List<String> players) {
        return new SportsOutcome.Terms(mode, line == null ? null : new BigDecimal(line), overtime, choices,
                "points", players, FINAL_AT.minus(Duration.ofHours(2)));
    }

    @Test
    void overtimeOffUsesTheValuesBeforeOvertime() {
        Facts facts = new Facts().player("a", 30, 22, null);
        facts.overtime = OT;
        List<String> choices = List.of("Over 23.5", "Under 23.5");
        assertThat(PlayerOutcome.decide(terms("player_props", "23.5", false, choices, List.of("a")),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Under 23.5"));
        assertThat(PlayerOutcome.decide(terms("player_props", "23.5", true, choices, List.of("a")),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Over 23.5"));
    }

    @Test
    void playerPropsIsOverUnderOrPushOnAWholeLine() {
        List<String> choices = List.of("Over 24.5", "Under 24.5");
        Facts facts = new Facts().player("a", 25, 25, null);
        assertThat(PlayerOutcome.decide(terms("player_props", "24.5", true, choices, List.of("a")),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Over 24.5"));
        facts.now.put("a", 20);
        assertThat(PlayerOutcome.decide(terms("player_props", "24.5", true, choices, List.of("a")),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Winner("Under 24.5"));
        facts.now.put("a", 25);
        assertThat(PlayerOutcome.decide(terms("player_props", "25", true, List.of("Over 25", "Under 25"), List.of("a")),
                game(GameStatus.FINAL), null, SETTLED, facts)).isEqualTo(new SportsOutcome.Result.Wash("Push"));
    }

    @Test
    void kingOfTheHillSettlesOnTheFirstToReachItOrNeitherAfterFinal() {
        List<String> choices = List.of("A Player", "B Player", "Neither");
        Instant early = FINAL_AT.minus(Duration.ofMinutes(60));
        Facts facts = new Facts().player("a", 31, 31, early.plusSeconds(60)).player("b", 30, 30, early);
        var terms = king("30", "30", true, choices);
        assertThat(PlayerOutcome.decide(terms, game(GameStatus.LIVE), null, early, facts))
                .as("settles mid-game").isEqualTo(new SportsOutcome.Result.Winner("B Player"));
        facts.reached.put("a", early);
        assertThat(PlayerOutcome.decide(terms, game(GameStatus.LIVE), null, early, facts))
                .isEqualTo(new SportsOutcome.Result.Wash(PlayerOutcome.SAME_UPDATE));
        Facts nobody = new Facts().player("a", 10, 10, null).player("b", 12, 12, null);
        assertThat(PlayerOutcome.decide(terms, game(GameStatus.LIVE), null, early, nobody))
                .isEqualTo(new SportsOutcome.Result.Wait());
        assertThat(PlayerOutcome.decide(terms, game(GameStatus.FINAL), null, SETTLED, nobody))
                .isEqualTo(new SportsOutcome.Result.Winner("Neither"));
        Facts inOvertime = new Facts().player("a", 31, 29, OT.plusSeconds(30)).player("b", 20, 20, null);
        inOvertime.overtime = OT;
        assertThat(PlayerOutcome.decide(king("30", "30", false, choices),
                game(GameStatus.FINAL), null, SETTLED, inOvertime))
                .as("reached in overtime with overtime off doesn't count").isEqualTo(new SportsOutcome.Result.Winner("Neither"));
    }

    @Test
    void kingOfTheHillRacesEachPlayerToTheirOwnTarget() {
        List<String> choices = List.of("A Player (31)", "B Player (35)", "Neither");
        Instant early = FINAL_AT.minus(Duration.ofMinutes(60));
        // B reaches 30 first, but their target is 35; A reaches their own 31 a minute later.
        Facts facts = new Facts().player("a", 31, 31, null).player("b", 33, 33, null);
        facts.reached.put("a@30", early);
        facts.reached.put("a@31", early.plusSeconds(60));
        facts.reached.put("b@30", early.minusSeconds(60));
        assertThat(PlayerOutcome.decide(king("31", "35", true, choices), game(GameStatus.LIVE), null, early, facts))
                .isEqualTo(new SportsOutcome.Result.Winner("A Player (31)"));
        assertThat(PlayerOutcome.decide(king("30", "30", true, List.of("A Player", "B Player", "Neither")),
                game(GameStatus.LIVE), null, early, facts))
                .as("with one shared target B was first").isEqualTo(new SportsOutcome.Result.Winner("B Player"));
    }

    private static SportsOutcome.Terms king(String a, String b, boolean overtime, List<String> choices) {
        return king(a, b, overtime, choices, List.of("points", "points"));
    }

    private static SportsOutcome.Terms king(String a, String b, boolean overtime, List<String> choices,
            List<String> stats) {
        return new SportsOutcome.Terms("king_of_the_hill", null, overtime, choices, null, List.of("a", "b"),
                FINAL_AT.minus(Duration.ofHours(2)), List.of(new BigDecimal(a), new BigDecimal(b)), stats);
    }

    @Test
    void kingOfTheHillRacesEachPlayerInTheirOwnStat() {
        List<String> choices = List.of("A Player (30 points)", "B Player (10 rebounds)", "Neither");
        Instant early = FINAL_AT.minus(Duration.ofMinutes(60));
        Facts facts = new Facts().player("a", 30, 30, null).player("b", 10, 10, null);
        // B reached 10 points early, which doesn't count: B's stat is rebounds, reached after A's 30 points.
        facts.reached.put("b/points@10", early.minusSeconds(120));
        facts.reached.put("a/points@30", early);
        facts.reached.put("b/rebounds@10", early.plusSeconds(60));
        assertThat(PlayerOutcome.decide(king("30", "10", true, choices, List.of("points", "rebounds")),
                game(GameStatus.LIVE), null, early, facts)).isEqualTo(new SportsOutcome.Result.Winner(choices.get(0)));
    }

    @Test
    void canceledGamesWashEveryPlayerMode() {
        var postponed = new GameLookup.Game("NBA-1", League.NBA, GameStatus.POSTPONED, "canceled",
                FINAL_AT, null, new GameLookup.Team("BOS", null, List.of()), new GameLookup.Team("NYK", null, List.of()));
        assertThat(PlayerOutcome.decide(terms("player_props", "23.5", true, List.of("Over 23.5", "Under 23.5"), List.of("a")), postponed, null,
                SETTLED, new Facts())).isEqualTo(new SportsOutcome.Result.Wash("Game canceled or postponed"));
    }
}
