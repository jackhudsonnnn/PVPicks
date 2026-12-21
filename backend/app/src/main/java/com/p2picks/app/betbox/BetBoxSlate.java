package com.p2picks.app.betbox;

import com.p2picks.app.common.BetTypes;
import java.util.List;
import java.util.Map;

/**
 * The games a typed bet can be about, as the pipeline sees them: today's proposable games with both teams and the
 * players who can be picked, and each league's bet stats. Built from the sports slate for a table (or from a fixture
 * in tests and evals).
 */
/**
 * {@code elsewhere}: by league, the active players whose team has no game on the slate (a bet naming one gets a note).
 */
record BetBoxSlate(List<Game> games, Map<String, Map<String, String>> stats, Map<String, List<Player>> elsewhere) {
    /** A team: abbreviation and full name ("BOS", "Boston Celtics"). */
    record Side(String abbreviation, String name) {}

    /** A pickable player, best-ranked first within each team. {@code position}: "WR", "G", …; null when unknown. */
    record Player(String id, String name, String team, String position) {
        Player(String id, String name, String team) {
            this(id, name, team, null);
        }
    }

    record Game(String id, String league, boolean live, String date, Side away, Side home, List<Player> players) {
        Side side(String abbreviation) {
            return away.abbreviation().equals(abbreviation) ? away : home.abbreviation().equals(abbreviation) ? home
                    : null;
        }

        Player player(String id) {
            return players.stream().filter(player -> player.id().equals(id)).findFirst().orElse(null);
        }
    }

    BetBoxSlate {
        games = List.copyOf(games);
        stats = Map.copyOf(stats);
        elsewhere = Map.copyOf(elsewhere);
    }

    /** A slate with no directory of players elsewhere. */
    BetBoxSlate(List<Game> games, Map<String, Map<String, String>> stats) {
        this(games, stats, Map.of());
    }

    Game game(String id) {
        return games.stream().filter(game -> game.id().equals(id)).findFirst().orElse(null);
    }

    /** Only that sports league's games; Custom, Card games or no league keeps them all. */
    BetBoxSlate onlyLeague(String league) {
        return league == null || !BetTypes.LEAGUES.contains(league) ? this
                : new BetBoxSlate(games.stream().filter(game -> game.league().equals(league)).toList(), stats,
                        elsewhere.containsKey(league) ? Map.of(league, elsewhere.get(league)) : Map.of());
    }
}
