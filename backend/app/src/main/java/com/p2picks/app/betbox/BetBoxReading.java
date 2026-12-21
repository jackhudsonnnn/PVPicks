package com.p2picks.app.betbox;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What code reads in a typed bet before any model is asked (the pipeline's first stage): the slate players and teams
 * it names, the phrases it says ({@link Phrases}), its numbers, and whether those and the ignore list account for every
 * word. When they do, code decides the bet alone; otherwise the model reads the rest, and these facts still win where
 * they apply (owner decisions, 2026-12-20).
 *
 * @param teams LEAGUE:ABBR of every slate team named (nickname, alias, or a city only one slate team has)
 * @param teamsByName the teams named by name or nickname, not only by city
 * @param allRead every word is a name, a phrase or an ignored word, and there are no numbers
 * @param readExceptNumbers the same, but numbers and wager words ("2 points") may be there: the phrases mean what
 *     they say, so they fix the mode and values even when the model reads the numbers
 */
record BetBoxReading(List<Named> players, Set<String> teams, Set<String> teamsByName, List<Phrases.Hit> phrases,
                     List<BetBoxText.Number> numbers, boolean allRead, boolean readExceptNumbers) {

    /** A slate player the message names, in their game. */
    record Named(BetBoxSlate.Player player, BetBoxSlate.Game game) {}

    /** Words that state the wager beside its number ("2 points each"): read, for what the rest means. */
    private static final Set<String> WAGER_WORDS = Set.of("point", "points", "pt", "pts", "each", "buck", "bucks");

    /**
     * Only exact names count here, never close spellings (those are the model's): a full name or nickname first,
     * then a name part only one player on the whole slate has ("Lamb"), on the words still unread.
     */
    static BetBoxReading read(String message, BetBoxSlate slate, Names names, Phrases phrases) {
        List<String> words = List.of(Names.norm(message).split(" "));
        String text = String.join(" ", words);
        boolean[] taken = new boolean[words.size()];

        Set<Named> players = new LinkedHashSet<>();
        for (BetBoxSlate.Game game : slate.games()) {
            for (BetBoxSlate.Player player : game.players()) {
                Set<String> said = new LinkedHashSet<>();
                String full = Names.norm(player.name());
                if (Names.says(text, full)) said.add(full);
                for (String alias : names.aliases(game, player)) if (Names.says(text, alias)) said.add(alias);
                if (said.isEmpty()) continue;
                players.add(new Named(player, game));
                for (String name : said) markPhrase(words, taken, name);
            }
        }
        Map<String, List<Named>> owners = new HashMap<>();
        for (BetBoxSlate.Game game : slate.games()) {
            for (BetBoxSlate.Player player : game.players()) {
                for (String part : new LinkedHashSet<>(List.of(Names.norm(player.name()).split(" ")))) {
                    if (part.length() >= 3 && !Names.BET_WORDS.contains(part) && !phrases.ignored(part)) {
                        owners.computeIfAbsent(part, key -> new ArrayList<>()).add(new Named(player, game));
                    }
                }
            }
        }
        for (int i = 0; i < words.size(); i++) {
            List<Named> owner = taken[i] ? null : owners.get(words.get(i));
            if (owner == null || owner.size() != 1) continue;
            players.add(owner.getFirst());
            taken[i] = true;
        }

        Set<String> teams = new LinkedHashSet<>();
        Set<String> byName = new LinkedHashSet<>();
        Map<String, Set<String>> cities = cities(slate);
        for (BetBoxSlate.Game game : slate.games()) {
            for (BetBoxSlate.Side side : List.of(game.away(), game.home())) {
                String key = game.league() + ":" + side.abbreviation();
                Set<String> said = new LinkedHashSet<>();
                for (String name : names.teamNames(game.league(), side)) if (Names.says(text, name)) said.add(name);
                if (!said.isEmpty()) byName.add(key);
                String city = city(side);
                if (city != null && cities.get(city).size() == 1 && Names.says(text, city)) said.add(city);
                if (said.isEmpty()) continue;
                teams.add(key);
                for (String name : said) markPhrase(words, taken, name);
            }
        }

        List<Phrases.Hit> hits = phrases.find(words, taken);
        for (Phrases.Hit hit : hits) for (int i = hit.start(); i < hit.end(); i++) taken[i] = true;
        List<BetBoxText.Number> numbers = BetBoxText.numbers(message);
        // Text code can't read (another script, emoji, accents) drops out of the words, so it never counts as read:
        // "Lakers" beside it would otherwise skip the model's guard. Curly quotes and dashes are only punctuation.
        boolean plain = message.codePoints().allMatch(c -> c < 128 || punctuationOrSpace(c));
        boolean anything = plain && (!players.isEmpty() || !teams.isEmpty() || !hits.isEmpty());
        boolean all = anything;
        boolean exceptNumbers = anything;
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            boolean read = taken[i] || word.isEmpty() || phrases.ignored(word);
            all &= read;
            exceptNumbers &= read || word.matches("\\d+") || WAGER_WORDS.contains(word);
        }
        return new BetBoxReading(List.copyOf(players), Set.copyOf(teams), Set.copyOf(byName), hits, numbers,
                all && numbers.isEmpty(), exceptNumbers);
    }

    /** Marks the words of {@code phrase} where they appear in a row. */
    private static void markPhrase(List<String> words, boolean[] taken, String phrase) {
        String[] parts = phrase.split(" ");
        for (int i = 0; i + parts.length <= words.size(); i++) {
            boolean match = true;
            for (int j = 0; j < parts.length && match; j++) match = words.get(i + j).equals(parts[j]);
            if (match) for (int j = 0; j < parts.length; j++) taken[i + j] = true;
        }
    }

    /** A team's city: its name less the last word ("Baltimore", "Golden State"); null for a one-word name. */
    private static String city(BetBoxSlate.Side side) {
        String[] words = Names.norm(side.name()).split(" ");
        return words.length < 2 ? null : String.join(" ", List.of(words).subList(0, words.length - 1));
    }

    /** Each city on the slate and the teams it could mean ("los angeles": two teams, so it names neither). */
    private static Map<String, Set<String>> cities(BetBoxSlate slate) {
        Map<String, Set<String>> out = new HashMap<>();
        for (BetBoxSlate.Game game : slate.games()) {
            for (BetBoxSlate.Side side : List.of(game.away(), game.home())) {
                String city = city(side);
                if (city != null) out.computeIfAbsent(city, key -> new HashSet<>()).add(game.league() + ":"
                        + side.abbreviation());
            }
        }
        return out;
    }

    /**
     * Whether the message names a slate player or a team by name or nickname: then it's a bet attempt, never
     * off-topic. A city alone doesn't count here ("the weather in Boston"); it still finds the game.
     */
    boolean namesTheSlate() {
        return !players.isEmpty() || !teamsByName.isEmpty();
    }

    /** The one slate game everything named belongs to, or null (nothing named, or two games). */
    BetBoxSlate.Game game(BetBoxSlate slate) {
        Set<BetBoxSlate.Game> games = new LinkedHashSet<>();
        for (Named named : players) games.add(named.game());
        for (BetBoxSlate.Game game : slate.games()) {
            if (teams.contains(game.league() + ":" + game.away().abbreviation())
                    || teams.contains(game.league() + ":" + game.home().abbreviation())) {
                games.add(game);
            }
        }
        if (games.size() == 1) return games.iterator().next();
        // A team in two games: the one game that holds everything named ("Ravens Steelers").
        List<BetBoxSlate.Game> holding = games.stream().filter(this::holdsAll).toList();
        return holding.size() == 1 ? holding.getFirst() : null;
    }

    private boolean holdsAll(BetBoxSlate.Game game) {
        Set<String> sides = Set.of(game.league() + ":" + game.away().abbreviation(),
                game.league() + ":" + game.home().abbreviation());
        return sides.containsAll(teams) && players.stream().allMatch(named -> named.game().id().equals(game.id()));
    }

    /** The players named in {@code game}. */
    List<BetBoxSlate.Player> playersIn(BetBoxSlate.Game game) {
        return players.stream().filter(named -> named.game().id().equals(game.id())).map(Named::player).toList();
    }

    /** How many of {@code game}'s teams are named. */
    int teamsIn(BetBoxSlate.Game game) {
        int count = 0;
        for (BetBoxSlate.Side side : List.of(game.away(), game.home())) {
            if (teams.contains(game.league() + ":" + side.abbreviation())) count++;
        }
        return count;
    }

    /** The stat the phrases fix, when they fix exactly one that {@code league} has. */
    String stat(Set<String> leagueStats) {
        Set<String> stats = new LinkedHashSet<>();
        for (Phrases.Hit hit : phrases) if (hit.phrase().stat() != null) stats.add(hit.phrase().stat());
        stats.retainAll(leagueStats);
        return stats.size() == 1 ? stats.iterator().next() : null;
    }

    /** The line the phrases fix, when they fix exactly one, with its note. */
    Phrases.Phrase linePhrase() {
        Map<BigDecimal, Phrases.Phrase> lines = new LinkedHashMap<>();
        for (Phrases.Hit hit : phrases) {
            if (hit.phrase().line() != null) lines.putIfAbsent(hit.phrase().line().stripTrailingZeros(), hit.phrase());
        }
        return lines.size() == 1 ? lines.values().iterator().next() : null;
    }

    /**
     * The modes the phrases agree on, best first: each phrase that names modes narrows the list ("over under TDs"
     * is Player Props).
     */
    List<String> modes() {
        List<String> agreed = null;
        for (Phrases.Hit hit : phrases) {
            List<String> modes = hit.phrase().modes();
            if (modes.isEmpty()) continue;
            if (agreed == null) {
                agreed = new ArrayList<>(modes);
            } else {
                agreed.retainAll(modes);
            }
        }
        return agreed == null ? List.of() : List.copyOf(agreed);
    }

    /** For the trace. */
    String summary() {
        List<String> parts = new ArrayList<>();
        if (!players.isEmpty()) parts.add("players=" + players.stream().map(named -> named.player().id()).toList());
        if (!teams.isEmpty()) parts.add("teams=" + teams);
        if (!phrases.isEmpty()) parts.add("phrases=" + phrases.stream().map(Phrases.Hit::said).toList());
        if (!numbers.isEmpty()) parts.add("numbers=" + numbers.size());
        parts.add(allRead ? "all read" : "not all read");
        return String.join(", ", parts);
    }

    private static boolean punctuationOrSpace(int c) {
        return switch (Character.getType(c)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                    Character.OTHER_PUNCTUATION, Character.SPACE_SEPARATOR -> true;
            default -> false;
        };
    }
}
