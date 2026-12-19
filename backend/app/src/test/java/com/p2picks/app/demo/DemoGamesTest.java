package com.p2picks.app.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.sports.FeedPlayer;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.StatLine;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DemoGamesTest {
    /** Every game of a league in time order: its slots take turns, loop by loop. */
    private static List<DemoGames.Club[]> schedule(League league, int loops) {
        List<DemoGames.Slot> slots = DemoGames.SLOTS.stream().filter(slot -> slot.league() == league).toList();
        List<DemoGames.Club[]> games = new ArrayList<>();
        for (long n = 0; n < loops; n++) {
            for (DemoGames.Slot slot : slots) games.add(DemoGames.matchup(slot, n));
        }
        return games;
    }

    @Test
    void everyTeamPlaysOnceARoundAndBackToBackGamesShareNone() {
        for (League league : League.values()) {
            List<DemoGames.Club> clubs = league == League.NBA ? DemoGames.NBA : DemoGames.NFL;
            int perRound = clubs.size() / 2;
            List<DemoGames.Club[]> games = schedule(league, perRound * 6);
            for (int round = 0; round + perRound <= games.size(); round += perRound) {
                Set<DemoGames.Club> seen = new HashSet<>();
                for (DemoGames.Club[] game : games.subList(round, round + perRound)) {
                    assertThat(game[0]).isNotEqualTo(game[1]);
                    seen.add(game[0]);
                    seen.add(game[1]);
                }
                assertThat(seen).as("%s round %d", league, round / perRound).containsExactlyInAnyOrderElementsOf(clubs);
            }
            for (int i = 1; i < games.size(); i++) {
                assertThat(List.of(games.get(i))).as("%s game %d", league, i)
                        .doesNotContainAnyElementsOf(List.of(games.get(i - 1)));
            }
        }
    }

    @Test
    void realNflRostersFillTheDemoRolesAndTheRestSit() {
        DemoGames.Club[] sides = {DemoGames.NFL.get(0), DemoGames.NFL.get(1)};
        List<FeedPlayer> home = List.of(player("1", "QB"), player("2", "QB"), player("3", "WR"), player("4", "FB"),
                player("5", "PK"), player("6", "TE"));
        List<FeedPlayer> away = List.of(player("7", "RB"));
        DemoGames.Rosters rosters = DemoGames.lineup(League.NFL, sides, home, away);
        List<String> roles = rosters.homeStarters().stream().map(FeedPlayer::providerId).toList();
        // QB, RB, WR, WR, TE, RB, WR, K: the best quarterback, the fullback as a back, the place kicker as kicker;
        // roles nobody real can fill get the made-up player.
        assertThat(roles.get(0)).isEqualTo("1");
        assertThat(roles.get(1)).isEqualTo("4");
        assertThat(roles.get(2)).isEqualTo("3");
        assertThat(roles.get(3)).startsWith("DEV-demo-");
        assertThat(roles.get(4)).isEqualTo("6");
        assertThat(roles.get(7)).isEqualTo("5");
        assertThat(rosters.homeBench()).extracting(FeedPlayer::providerId).containsExactly("2");
        assertThat(rosters.awayStarters().get(1).providerId()).isEqualTo("7");
    }

    @Test
    void everyoneIsListedBeforeTipOffAndOnlyStartersScoreAfter() {
        DemoGames.Slot slot = DemoGames.SLOTS.getFirst();
        DemoGames.Club[] sides = DemoGames.matchup(slot, 0);
        List<FeedPlayer> home = new ArrayList<>();
        for (int i = 0; i < 10; i++) home.add(new FeedPlayer(League.NBA, "h" + i, "Home", "P" + i, "G", "X"));
        List<FeedPlayer> away = List.of(new FeedPlayer(League.NBA, "a0", "Away", "P0", "G", "Y"));
        DemoGames.Rosters rosters = DemoGames.lineup(League.NBA, sides, home, away);
        Instant start = DemoGames.ANCHOR.plus(slot.offset());
        List<StatLine> pregame = DemoGames.box(slot, 0, start, rosters);
        assertThat(pregame).hasSize(11).noneMatch(StatLine::played);
        List<StatLine> live = DemoGames.box(slot, 0, start.plus(DemoGames.PREGAME).plusSeconds(1800), rosters);
        assertThat(live.stream().filter(StatLine::played).map(line -> line.player().providerId()))
                .containsExactly("h0", "h1", "h2", "h3", "h4", "h5", "h6", "h7", "a0");
        assertThat(live.stream().filter(line -> line.player().providerId().equals("h0")).findFirst().orElseThrow()
                .stats().get("points")).isPositive();
    }

    private static FeedPlayer player(String id, String position) {
        return new FeedPlayer(League.NFL, id, "First", "Last" + id, position, "ARI");
    }
}
