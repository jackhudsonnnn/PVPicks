package com.p2picks.app.bets;

import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Spreads: the line is the home team's spread; home covers when its score plus the spread beats the away score. The
 * choices run away then home, as the scoreboard and the cover widget show them.
 */
final class SpreadsMode extends ScoreMode {
    @Override
    public String id() {
        return "spreads";
    }

    @Override
    SportsDraftService.NumberRule rule(GameLookup.Game game, boolean includesOvertime) {
        return SportsDraftService.SPREAD;
    }

    @Override
    public String marketLineDetail(GameLookup.Game game) {
        return game.home().abbreviation() + " spread";
    }

    @Override
    String market() {
        return "spread";
    }

    @Override
    SportsProposalService.Terms wording(BigDecimal line, String home, String away) {
        // A 0 spread is who wins outright (a tie pushes).
        return new SportsProposalService.Terms(line.signum() == 0 ? "Who wins, " + away + " or " + home + "?"
                : home + " " + signed(line) + ", who covers?", List.of(away, home));
    }

    private static String signed(BigDecimal value) {
        String plain = value.stripTrailingZeros().toPlainString();
        return value.signum() > 0 ? "+" + plain : plain;
    }

    @Override
    int compare(int home, int away, BigDecimal line) {
        // Above 0 is the first choice, the away side: it covers when it beats the home score plus the spread.
        return BigDecimal.valueOf(away).compareTo(BigDecimal.valueOf(home).add(line));
    }

    @Override
    public List<Tracked> tracked(SportsBet bet, GameLookup.Game game, PlayerStatsLookup players) {
        String home = game.home().abbreviation();
        return List.of(new Tracked("margin", home + " margin", home + " minus " + game.away().abbreviation(),
                line(bet), "Spread"));
    }

    @Override
    public Map<String, Integer> values(SportsBet bet, GameLookup.Game game, GameTimeline timeline) {
        int home = game.home().score() == null ? 0 : game.home().score();
        int away = game.away().score() == null ? 0 : game.away().score();
        return Map.of("margin", home - away);
    }
}
