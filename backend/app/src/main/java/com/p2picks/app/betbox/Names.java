package com.p2picks.app.betbox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Names in a typed bet, matched by code against the slate: players by full name, nickname, one name part or a close
 * spelling; teams by nickname or alias (cities are too ambiguous alone); games by any of those; and a named opponent
 * that isn't in the picked game.
 */
final class Names {
    private final Nicknames nicknames;

    Names(Nicknames nicknames) {
        this.nicknames = nicknames;
    }

    private static final Pattern NOT_NAME = Pattern.compile("[^a-z0-9 ]");

    /** Lowercase letters, digits and single spaces ("Karl-Anthony" → "karl anthony"). */
    static String norm(String text) {
        String lowered = text.toLowerCase(Locale.ROOT).replace('-', ' ');
        return NOT_NAME.matcher(lowered).replaceAll("").replaceAll("\\s+", " ").strip();
    }

    /** Whether {@code phrase} appears in normalized text as whole words. */
    static boolean says(String textNorm, String phrase) {
        if (phrase == null || phrase.isEmpty()) return false;
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(phrase) + "(?![a-z0-9])").matcher(textNorm).find();
    }

    /** Everyday bet words that are also name parts somewhere on a slate (Jordan Love; "game"). */
    static final Set<String> BET_WORDS = Set.of("over", "under", "game", "total", "love", "the", "and", "for",
            "points", "win", "wins", "next");

    Set<String> aliases(BetBoxSlate.Game game, BetBoxSlate.Player player) {
        return nicknames.player(player.id(), player.name());
    }

    /** "Anthony Edwards (Ant, Ant Man)": a player for model prompts, with the table's nicknames. */
    String withAliases(BetBoxSlate.Game game, BetBoxSlate.Player player) {
        List<String> aliases = new ArrayList<>(aliases(game, player));
        aliases.sort(null);
        return player.name() + (aliases.isEmpty() ? "" : " (" + String.join(", ", aliases) + ")");
    }

    private static final Set<String> CITY_WORDS = Set.of("los", "angeles", "new", "york", "san", "francisco",
            "golden", "state", "oklahoma", "city", "kansas", "green", "bay", "las", "vegas", "tampa", "england",
            "orleans", "la");

    /** What a team is called besides its city: its nickname ("celtics", "trail blazers") and the table's aliases. */
    Set<String> teamNames(String league, BetBoxSlate.Side side) {
        List<String> words = List.of(norm(side.name()).split(" "));
        Set<String> out = new LinkedHashSet<>();
        String nick = String.join(" ", words.stream().filter(word -> !CITY_WORDS.contains(word)).toList());
        if (!nick.isEmpty()) out.add(nick);
        if (!words.getLast().isEmpty()) out.add(words.getLast());
        out.addAll(nicknames.team(league + ":" + side.abbreviation()));
        return out;
    }

    /** "Los Angeles Lakers (Lake Show)": a team for model prompts, with aliases its name doesn't already say. */
    String teamLabel(String league, BetBoxSlate.Side side) {
        Set<String> nameWords = new HashSet<>(List.of(norm(side.name()).split(" ")));
        List<String> extra = new ArrayList<>(nicknames.team(league + ":" + side.abbreviation()));
        extra.removeIf(nameWords::contains);
        extra.sort(null);
        return side.name() + (extra.isEmpty() ? "" : " (" + String.join(", ", extra) + ")");
    }

    /** LEAGUE:ABBR of every slate team the text names by nickname or alias. */
    Set<String> teamsNamed(String text, List<BetBoxSlate.Game> games) {
        String t = norm(text);
        Set<String> out = new LinkedHashSet<>();
        for (BetBoxSlate.Game game : games) {
            for (BetBoxSlate.Side side : List.of(game.away(), game.home())) {
                if (teamNames(game.league(), side).stream().anyMatch(name -> says(t, name))) {
                    out.add(game.league() + ":" + side.abbreviation());
                }
            }
        }
        return out;
    }

    private static final Pattern WORDS = Pattern.compile("[a-z0-9']+");

    /** Games whose team (abbreviation, nickname, alias) or player names appear in the text as whole words. */
    List<BetBoxSlate.Game> gamesNamed(String text, List<BetBoxSlate.Game> games) {
        Set<String> words = new HashSet<>();
        Matcher m = WORDS.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) words.add(m.group());
        words.removeAll(BET_WORDS);
        String t = norm(text);
        List<BetBoxSlate.Game> hits = new ArrayList<>();
        for (BetBoxSlate.Game game : games) {
            Set<String> names = new HashSet<>();
            names.add(game.away().abbreviation().toLowerCase(Locale.ROOT));
            names.add(game.home().abbreviation().toLowerCase(Locale.ROOT));
            for (BetBoxSlate.Side side : List.of(game.away(), game.home())) {
                for (String word : side.name().toLowerCase(Locale.ROOT).split(" ")) {
                    if (!Set.of("los", "angeles", "new", "san", "city", "state", "la").contains(word)) names.add(word);
                }
            }
            for (BetBoxSlate.Player player : game.players()) {
                names.addAll(List.of(player.name().toLowerCase(Locale.ROOT).replace(".", "").split(" ")));
            }
            names.removeAll(BET_WORDS);
            boolean byWord = names.stream().anyMatch(words::contains);
            boolean byAlias = game.players().stream().anyMatch(player -> aliases(game, player).stream()
                    .anyMatch(alias -> says(t, alias)))
                    || List.of(game.away(), game.home()).stream().anyMatch(side ->
                            teamNames(game.league(), side).stream().anyMatch(name -> says(t, name)));
            if (byWord || byAlias) hits.add(game);
        }
        return hits;
    }

    private static final Pattern NAME_WORDS = Pattern.compile("[a-z']+");

    /** Whether the text names any slate player (full name, nickname, a name part, or a close spelling). Lenient. */
    boolean namesAPlayer(String text, List<BetBoxSlate.Game> games) {
        String t = norm(text);
        Set<String> parts = new HashSet<>();
        for (BetBoxSlate.Game game : games) {
            for (BetBoxSlate.Player player : game.players()) {
                if (aliases(game, player).stream().anyMatch(alias -> says(t, alias))) return true;
                for (String part : player.name().toLowerCase(Locale.ROOT).replace(".", "").split(" ")) {
                    if (part.length() >= 3 && !BET_WORDS.contains(part)) parts.add(part);
                }
            }
        }
        Matcher m = NAME_WORDS.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String word = m.group();
            if (word.length() < 3 || BET_WORDS.contains(word)) continue;
            if (parts.contains(word)) return true;
            // Typos only for longer words: at full-roster scale, short words are near some name.
            if (word.length() >= 5 && parts.stream().anyMatch(part -> Similarity.ratio(word, part) >= 0.8)) return true;
        }
        return false;
    }

    /**
     * The one player the text names who has no game on the slate, if exactly one: by full name, nickname, or a name
     * part nobody else (on the slate or off it) has. No close spellings: off the slate is every other player.
     */
    String absentPlayer(String text, BetBoxSlate slate) {
        String t = norm(text);
        List<BetBoxSlate.Player> absent = slate.elsewhere().values().stream().flatMap(List::stream).toList();
        Map<String, Integer> owners = new HashMap<>();
        java.util.function.Consumer<BetBoxSlate.Player> count = player -> {
            for (String part : new LinkedHashSet<>(List.of(norm(player.name()).split(" ")))) {
                owners.merge(part, 1, Integer::sum);
            }
        };
        slate.games().forEach(game -> game.players().forEach(count));
        absent.forEach(count);
        Set<BetBoxSlate.Player> hits = new LinkedHashSet<>();
        for (BetBoxSlate.Player player : absent) {
            boolean named = says(t, norm(player.name()))
                    || nicknames.player(player.id(), player.name()).stream().anyMatch(alias -> says(t, alias));
            if (!named) {
                for (String part : norm(player.name()).split(" ")) {
                    if (part.length() >= 4 && !BET_WORDS.contains(part) && owners.get(part) == 1 && says(t, part)) {
                        named = true;
                    }
                }
            }
            if (named) hits.add(player);
        }
        return hits.size() == 1 ? hits.iterator().next().name() : null;
    }

    /** The players of a game the text names: by full name, nickname, a unique name part, or a close spelling. */
    List<BetBoxSlate.Player> playersNamed(String text, BetBoxSlate.Game game) {
        String t = norm(text);
        Map<String, List<BetBoxSlate.Player>> byPart = new HashMap<>();
        for (BetBoxSlate.Player player : game.players()) {
            for (String part : norm(player.name()).split(" ")) {
                if (part.length() >= 3 && !BET_WORDS.contains(part)) {
                    byPart.computeIfAbsent(part, key -> new ArrayList<>()).add(player);
                }
            }
        }
        Set<BetBoxSlate.Player> hits = new LinkedHashSet<>();
        for (BetBoxSlate.Player player : game.players()) {
            if (says(t, norm(player.name())) || aliases(game, player).stream().anyMatch(alias -> says(t, alias))) {
                hits.add(player);
            }
        }
        for (String word : t.split(" ")) {
            List<BetBoxSlate.Player> exact = byPart.get(word);
            if (exact != null && exact.size() == 1) {
                hits.add(exact.getFirst());
                continue;
            }
            if (word.length() < 5 || exact != null) continue;
            String best = null;
            double bestRatio = 0.8;
            for (String part : byPart.keySet()) {
                double ratio = Similarity.ratio(word, part);
                if (ratio >= bestRatio) {
                    best = part;
                    bestRatio = ratio;
                }
            }
            if (best != null && byPart.get(best).size() == 1) hits.add(byPart.get(best).getFirst());
        }
        return List.copyOf(hits);
    }

    private static final Pattern OPPONENT = Pattern.compile(
            "(?:\\bvs\\.?|\\bv\\.?|\\bversus|\\bagainst|@)\\s+(?:the\\s+)?([a-z0-9 .'-]{2,30})", Pattern.CASE_INSENSITIVE);
    private static final Pattern SENTENCE = Pattern.compile("[.!?;]");

    /**
     * Why the picked game can't be the one meant, if a team named as the opponent ("vs the Heat") isn't in it, or the
     * two teams around "vs" don't play each other on the slate. Only after vs / against / @: asides don't count.
     */
    String wrongOpponent(String text, BetBoxSlate.Game game, List<BetBoxSlate.Game> games) {
        Set<String> mine = Set.of(game.league() + ":" + game.away().abbreviation(),
                game.league() + ":" + game.home().abbreviation());
        List<Set<String>> pairs = games.stream().map(g -> Set.of(g.league() + ":" + g.away().abbreviation(),
                g.league() + ":" + g.home().abbreviation())).toList();
        StringBuilder said = new StringBuilder();
        Matcher m = OPPONENT.matcher(text);
        while (m.find()) {
            String[] sentences = SENTENCE.split(text.substring(0, m.start()), -1);
            Set<String> left = teamsNamed(sentences[sentences.length - 1], games);
            Set<String> right = teamsNamed(m.group(1), games);
            if (!left.isEmpty() && !right.isEmpty()
                    && pairs.stream().noneMatch(pair -> intersects(pair, left) && intersects(pair, right))) {
                return "The " + sideName(games, right) + " aren't playing that team today. Pick the game you meant.";
            }
            said.append(m.group(1)).append(' ');
        }
        if (said.isEmpty()) return null;
        Set<String> others = new LinkedHashSet<>(teamsNamed(said.toString(), games));
        others.removeAll(mine);
        if (others.isEmpty()) return null;
        return "The " + sideName(games, others) + " aren't in that game. Pick the game you meant.";
    }

    private static boolean intersects(Set<String> a, Set<String> b) {
        return a.stream().anyMatch(b::contains);
    }

    private static String sideName(List<BetBoxSlate.Game> games, Set<String> keys) {
        for (BetBoxSlate.Game game : games) {
            for (BetBoxSlate.Side side : List.of(game.away(), game.home())) {
                if (keys.contains(game.league() + ":" + side.abbreviation())) return side.name();
            }
        }
        return "team";
    }
}
