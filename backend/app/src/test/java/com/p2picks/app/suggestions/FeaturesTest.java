package com.p2picks.app.suggestions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeaturesTest {
    private static final Instant NOW = Instant.parse("2026-12-22T01:00:00Z");

    private static Candidate spread(String game, boolean live, Instant startsAt, Integer margin, List<String> teams) {
        return new Candidate(Candidate.key("spreads", game, List.of(), null), "spreads", "NBA", game,
                JsonNodeFactory.instance.objectNode(), null, true, "Q", List.of("A", "B"),
                new Candidate.Facts(live, startsAt, margin, teams, List.of(), true));
    }

    private static TableHistory.Bet bet(String mode, String game, List<String> teams, boolean open, Duration ago) {
        return new TableHistory.Bet(mode, game, game == null ? null : "NBA", teams, List.of(), null,
                NOW.minus(ago), open, 100, 60);
    }

    @Test
    void modeLeagueTimingAndLineAreRead() {
        double[] x = Features.of(spread("G1", false, NOW.plus(Duration.ofMinutes(90)), null, List.of("NYK", "BOS")),
                new TableHistory(List.of()), NOW);
        assertThat(x[0]).isEqualTo(1);
        assertThat(x[Features.LEAGUE_NBA]).isEqualTo(1);
        assertThat(x[Features.LIVE]).isZero();
        assertThat(x[Features.STARTS_SOON]).isCloseTo(0.5, within(1e-9));
        assertThat(x[Features.MARKET_LINE]).isEqualTo(1);
        double[] live = Features.of(spread("G1", true, NOW.minusSeconds(600), 3, List.of("NYK", "BOS")),
                new TableHistory(List.of()), NOW);
        assertThat(live[Features.LIVE]).isEqualTo(1);
        assertThat(live[Features.STARTS_SOON]).isZero();
        assertThat(live[Features.CLOSE_GAME]).isCloseTo(1 - 3.0 / Features.CLOSE_NBA, within(1e-9));
    }

    @Test
    void theFocusGameIsTheNewestOpenOneElseTheNewest() {
        TableHistory history = new TableHistory(List.of(bet("totals", "G2", List.of(), false, Duration.ofMinutes(5)),
                bet("spreads", "G1", List.of(), true, Duration.ofMinutes(20))));
        assertThat(Features.focusGame(history)).isEqualTo("G1");
        assertThat(Features.focusGame(new TableHistory(List.of(bet("totals", "G2", List.of(), false,
                Duration.ofMinutes(5)))))).isEqualTo("G2");
        assertThat(Features.of(spread("G1", false, NOW, null, List.of()), history, NOW)[Features.FOCUS_GAME])
                .isEqualTo(1);
    }

    @Test
    void newerBetsWeighMoreInAffinity() {
        List<TableHistory.Bet> newestMatch = List.of(bet("spreads", "G1", List.of("BOS", "MIA"), false,
                Duration.ofMinutes(1)), bet("totals", "G2", List.of("LAL", "PHX"), false, Duration.ofMinutes(2)));
        List<TableHistory.Bet> oldestMatch = List.of(newestMatch.get(1), newestMatch.get(0));
        double newer = Features.share(newestMatch, bet -> bet.teams().contains("BOS"));
        double older = Features.share(oldestMatch, bet -> bet.teams().contains("BOS"));
        assertThat(newer).isCloseTo(1 / 1.9, within(1e-9));
        assertThat(older).isCloseTo(0.9 / 1.9, within(1e-9));
        assertThat(Features.of(spread("G9", false, NOW, null, List.of("NYK", "BOS")), new TableHistory(newestMatch),
                NOW)[Features.TEAM_AFFINITY]).isCloseTo(newer, within(1e-9));
    }

    @Test
    void driftShowsAModeTheTableMovedToward() {
        List<TableHistory.Bet> bets = new ArrayList<>();
        for (int i = 0; i < 20; i++) bets.add(bet("totals", "G", List.of(), false, Duration.ofMinutes(i)));
        for (int i = 0; i < 60; i++) bets.add(bet("spreads", "G", List.of(), false, Duration.ofDays(1 + i)));
        assertThat(Features.drift(bets, "totals")).isCloseTo(1 - 20.0 / 80, within(1e-9));
        assertThat(Features.drift(bets, "spreads")).isCloseTo(0 - 60.0 / 80, within(1e-9));
    }

    @Test
    void theSameBetWithinHoursCountsAsJustPlayed() {
        Candidate candidate = spread("G1", false, NOW, null, List.of());
        TableHistory recent = new TableHistory(List.of(bet("spreads", "G1", List.of(), false, Duration.ofHours(2))));
        TableHistory old = new TableHistory(List.of(bet("spreads", "G1", List.of(), false, Duration.ofHours(7))));
        assertThat(Features.of(candidate, recent, NOW)[Features.RECENT_REPEAT]).isEqualTo(1);
        assertThat(Features.of(candidate, old, NOW)[Features.RECENT_REPEAT]).isZero();
        assertThat(HandWeights.score(Features.of(candidate, recent, NOW)))
                .isLessThan(HandWeights.score(Features.of(candidate, old, NOW)));
    }

    @Test
    void theUsualValueIsTheMostCommonAndTheNewestOfATie() {
        assertThat(SuggestionService.usual(List.of(100L, 250L, 250L, 100L, 50L), 10L)).isEqualTo(100L);
        assertThat(SuggestionService.usual(List.of(250L, 100L, 100L), 10L)).isEqualTo(100L);
        assertThat(SuggestionService.usual(List.<Long>of(), 10L)).isEqualTo(10L);
    }
}
