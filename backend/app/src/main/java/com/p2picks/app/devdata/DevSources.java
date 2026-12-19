package com.p2picks.app.devdata;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.sports.FeedGame;
import com.p2picks.app.sports.FeedGameLine;
import com.p2picks.app.sports.FeedInjury;
import com.p2picks.app.sports.FeedPlay;
import com.p2picks.app.sports.FeedPlayer;
import com.p2picks.app.sports.FeedPropLine;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.ProviderParsing;
import com.p2picks.app.sports.StatLine;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reading dev sports data: scenario files (hand-written, live-edited) and recorded chunks (cut from real
 * recordings). Both produce games and player lines in the canonical feed shape, with `DEV-` provider ids and start
 * times relative to when the run started, so they show up today alongside real games.
 */
final class DevSources {
    /** Names become part of game ids, so they're limited to what provider ids allow. */
    static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,40}");
    private static final Pattern RESPONSE =
            Pattern.compile("(\\d+)_(games|stats|box_scores|plays|odds|player_props)(?:_(\\w+))?\\.json");

    record Info(String name, String title, String description, League league) {}

    /**
     * What a source contributes at a moment: games, and by game provider id each game's player lines, plays and
     * prop lines; the games' lines; and injury reports for {@code injuryScope}, the source's own players (provider
     * ids; empty: the source sets no reports).
     */
    record State(League league, List<FeedGame> games, Map<String, List<StatLine>> lines,
                 Map<String, List<FeedPlay>> plays, List<FeedGameLine> gameLines,
                 Map<String, List<FeedPropLine>> propLines, List<String> injuryScope, List<FeedInjury> injuries) {
        State(League league, List<FeedGame> games, Map<String, List<StatLine>> lines) {
            this(league, games, lines, Map.of(), List.of(), Map.of(), List.of(), List.of());
        }
    }

    private DevSources() {}

    // ---------------------------------------------------------------- Scenarios

    static Path scenarioFile(Path root, String name) {
        return root.resolve("scenarios").resolve(name + ".json");
    }

    static List<String> scenarioNames(Path root) throws IOException {
        Path dir = root.resolve("scenarios");
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(file -> file.getFileName().toString()).filter(file -> file.endsWith(".json"))
                    .map(file -> file.substring(0, file.length() - 5)).filter(name -> NAME.matcher(name).matches())
                    .sorted().toList();
        }
    }

    static Info scenarioInfo(ObjectMapper json, Path root, String name) throws IOException {
        JsonNode file = json.readTree(scenarioFile(root, name).toFile());
        return new Info(name, text(file, "title", name), text(file, "description", ""), league(file));
    }

    /**
     * A scenario's state `elapsed` after its run started: the base `games` and `players`, then every step whose
     * `afterSeconds` has passed, merged in order by id. Re-read on every tick, so saving the file changes the data.
     */
    static State scenario(ObjectMapper json, Path root, String name, Instant startedAt, Duration elapsed)
            throws IOException {
        JsonNode file = json.readTree(scenarioFile(root, name).toFile());
        League league = league(file);
        Map<String, ObjectNode> games = byId(file.path("games"), "games");
        Map<String, ObjectNode> players = byId(file.path("players"), "players");
        Map<String, ObjectNode> plays = byId(file.path("plays"), "plays");
        List<JsonNode> steps = new ArrayList<>();
        file.path("steps").forEach(steps::add);
        steps.sort(Comparator.comparingDouble(step -> step.path("afterSeconds").asDouble()));
        for (JsonNode step : steps) {
            if (step.path("afterSeconds").asDouble() > elapsed.toMillis() / 1000.0) break;
            merge(games, step.path("games"), "step games");
            merge(players, step.path("players"), "step players");
            merge(plays, step.path("plays"), "step plays");
        }
        String prefix = "DEV-" + name + "-";
        Instant now = startedAt.plus(elapsed);
        List<FeedGame> feedGames = new ArrayList<>();
        Map<String, String> gameIds = new LinkedHashMap<>();
        List<FeedGameLine> gameLines = new ArrayList<>();
        for (ObjectNode game : games.values()) {
            String key = game.path("id").asText();
            FeedGame feed = game(league, prefix + key, game, startedAt);
            feedGames.add(feed);
            gameIds.put(key, feed.providerId());
            JsonNode line = game.path("lines");
            if (line.isObject()) {
                gameLines.add(new FeedGameLine(league, feed.providerId(), decimal(line, "spread"),
                        decimal(line, "total"), now));
            }
        }
        Map<String, List<StatLine>> lines = new LinkedHashMap<>();
        Map<String, List<FeedPropLine>> propLines = new LinkedHashMap<>();
        List<String> scope = new ArrayList<>();
        List<FeedInjury> injuries = new ArrayList<>();
        Set<String> known = new java.util.LinkedHashSet<>(
                StatLine.STATS.get(league).stream().map(StatLine.Stat::key).toList());
        // The scoring keys Next Score needs to explain the score (NFL kicks, NBA twos and free throws).
        known.addAll(StatLine.SCORING.get(league));
        for (ObjectNode player : players.values()) {
            String key = player.path("id").asText();
            String game = gameIds.get(player.path("game").asText());
            if (game == null) throw new IllegalArgumentException("Player " + key + " names an unknown game");
            Map<String, Integer> stats = new LinkedHashMap<>();
            for (String stat : known) stats.put(stat, 0);
            player.path("stats").properties().forEach(entry -> {
                if (!known.contains(entry.getKey())) {
                    throw new IllegalArgumentException("Unknown " + league + " stat \"" + entry.getKey()
                            + "\" (use " + String.join(", ", known) + ")");
                }
                stats.put(entry.getKey(), entry.getValue().asInt());
            });
            FeedPlayer feedPlayer = new FeedPlayer(league, prefix + key, text(player, "firstName", ""),
                    text(player, "lastName", key), text(player, "position", null), text(player, "team", null));
            lines.computeIfAbsent(game, ignored -> new ArrayList<>()).add(new StatLine(league, game, feedPlayer,
                    player.path("played").asBoolean(true), stats));
            player.path("lines").properties().forEach(entry -> {
                if (!known.contains(entry.getKey())) {
                    throw new IllegalArgumentException("Unknown " + league + " stat \"" + entry.getKey()
                            + "\" in " + key + "'s lines");
                }
                propLines.computeIfAbsent(game, ignored -> new ArrayList<>()).add(new FeedPropLine(league, game,
                        prefix + key, entry.getKey(), entry.getValue().decimalValue(), now));
            });
            scope.add(prefix + key);
            JsonNode injury = player.path("injury");
            if (injury.isObject()) {
                String status = text(injury, "status", "");
                FeedInjury.Status parsed;
                try {
                    parsed = FeedInjury.Status.valueOf(status);
                } catch (IllegalArgumentException unknown) {
                    throw new IllegalArgumentException(key + "'s injury status must be OUT, DOUBTFUL, QUESTIONABLE"
                            + " or PROBABLE");
                }
                injuries.add(new FeedInjury(league, prefix + key, parsed, text(injury, "note", null), null, now));
            }
        }
        Map<String, List<FeedPlay>> playsByGame = new LinkedHashMap<>();
        Map<String, String> playerIds = new LinkedHashMap<>();
        for (String key : players.keySet()) playerIds.put(key, prefix + key);
        for (ObjectNode play : plays.values()) {
            String key = play.path("id").asText();
            String game = gameIds.get(play.path("game").asText());
            if (game == null) throw new IllegalArgumentException("Play " + key + " names an unknown game");
            if (!play.path("order").canConvertToLong()) {
                throw new IllegalArgumentException("Play " + key + " needs a whole-number \"order\"");
            }
            List<String> participants = new ArrayList<>();
            play.path("players").forEach(who -> {
                String id = playerIds.get(who.asText());
                if (id == null) throw new IllegalArgumentException("Play " + key + " names an unknown player");
                participants.add(id);
            });
            Integer value = play.hasNonNull("scoreValue") ? play.path("scoreValue").asInt() : null;
            playsByGame.computeIfAbsent(game, ignored -> new ArrayList<>()).add(new FeedPlay(league, game,
                    prefix + key, play.path("order").asLong(),
                    play.hasNonNull("period") ? play.path("period").asInt() : null, text(play, "clock", null),
                    text(play, "type", null), text(play, "text", null),
                    play.path("scoring").asBoolean(value != null && value > 0), value,
                    play.hasNonNull("home") ? play.path("home").asInt() : null,
                    play.hasNonNull("away") ? play.path("away").asInt() : null, text(play, "team", null),
                    participants, null));
        }
        playsByGame.values().forEach(list -> list.sort(Comparator.comparingLong(FeedPlay::order)));
        return new State(league, List.copyOf(feedGames), lines, playsByGame, gameLines, propLines,
                List.copyOf(scope), injuries);
    }

    private static FeedGame game(League league, String providerId, JsonNode game, Instant startedAt) {
        GameStatus status = GameStatus.valueOf(text(game, "status", "SCHEDULED"));
        Instant startsAt = startedAt.plus(Duration.ofSeconds(Math.round(game.path("startsInMinutes").asDouble() * 60)));
        String providerState = text(game, "providerState", switch (status) {
            case SCHEDULED -> "scheduled";
            case LIVE -> "in_progress";
            case FINAL -> "final";
            case POSTPONED -> "postponed";
        });
        return new FeedGame(league, providerId, status, startsAt,
                game.hasNonNull("period") ? game.path("period").asInt() : null, text(game, "clock", null),
                team(game.path("home")), team(game.path("away")), providerState);
    }

    private static FeedGame.Team team(JsonNode team) {
        List<Integer> periods = new ArrayList<>();
        team.path("periods").forEach(points -> periods.add(points.asInt()));
        return new FeedGame.Team(text(team, "abbreviation", null), text(team, "name", ""), text(team, "city", ""),
                team.hasNonNull("score") ? team.path("score").asInt() : null, periods);
    }

    // ---------------------------------------------------------------- Chunks

    static List<String> chunkNames(Path root) throws IOException {
        Path dir = root.resolve("chunks");
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(file -> Files.isRegularFile(file.resolve("chunk.json")))
                    .map(file -> file.getFileName().toString()).filter(name -> NAME.matcher(name).matches())
                    .sorted().toList();
        }
    }

    static Info chunkInfo(ObjectMapper json, Path root, String name) throws IOException {
        JsonNode file = json.readTree(root.resolve("chunks").resolve(name).resolve("chunk.json").toFile());
        return new Info(name, text(file, "title", name), text(file, "description", ""), league(file));
    }

    static Duration chunkLength(ObjectMapper json, Path root, String name) throws IOException {
        JsonNode file = json.readTree(root.resolve("chunks").resolve(name).resolve("chunk.json").toFile());
        return Duration.ofSeconds(file.path("durationSeconds").asLong());
    }

    /**
     * A chunk's state at `position` into it: the latest recorded games response, and the latest stats (or box
     * score), plays, odds and props response per game, at or before that point, parsed by the live feed's mapping.
     * Games keep their recorded clock and scores; start times shift so the chunk's first moment is when the run
     * started.
     */
    static State chunk(ObjectMapper json, Path root, String name, Instant startedAt, Duration position)
            throws IOException {
        Path dir = root.resolve("chunks").resolve(name);
        JsonNode file = json.readTree(dir.resolve("chunk.json").toFile());
        League league = league(file);
        Instant recordedFrom = Instant.parse(text(file, "recordedFrom", null));
        Duration shift = Duration.between(recordedFrom, startedAt);
        Path latestGames = null;
        Path firstGames = null;
        long latestGamesAt = -1;
        // By kind (stats, plays, odds, player_props), each game's latest response at or before the position.
        Map<String, Map<String, Path>> latest = new LinkedHashMap<>();
        Map<String, Long> latestAt = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(dir.resolve("responses"))) {
            for (Path response : files.sorted().toList()) {
                Matcher match = RESPONSE.matcher(response.getFileName().toString());
                if (!match.matches()) continue;
                long at = Long.parseLong(match.group(1));
                String kind = match.group(2);
                if (firstGames == null && kind.equals("games")) firstGames = response;
                if (at > position.toMillis()) continue;
                if (kind.equals("games")) {
                    if (at >= latestGamesAt) {
                        latestGames = response;
                        latestGamesAt = at;
                    }
                } else if (match.group(3) != null) {
                    String key = kind + "/" + match.group(3);
                    if (at >= latestAt.getOrDefault(key, -1L)) {
                        latest.computeIfAbsent(kind, ignored -> new LinkedHashMap<>()).put(match.group(3), response);
                        latestAt.put(key, at);
                    }
                }
            }
        }
        // Before the first recorded response, show it anyway, so a chunk has games from the moment it starts.
        if (latestGames == null) latestGames = firstGames;
        String prefix = "DEV-" + name + "-";
        List<FeedGame> games = new ArrayList<>();
        if (latestGames != null) {
            for (FeedGame game : ProviderParsing.games(league, body(json, latestGames))) {
                games.add(new FeedGame(league, prefix + game.providerId(), game.status(), game.startsAt().plus(shift),
                        game.period(), game.clock(), game.home(), game.away(), game.providerState()));
            }
        }
        java.util.function.Predicate<String> shown = game -> games.stream()
                .anyMatch(feed -> feed.providerId().equals(prefix + game));
        // One recorded request can cover several games: each file keeps its own game's rows only.
        // Live NBA player lines come from box scores (one per game, cut from the all-games response) or stats
        // responses: the newer of the two counts.
        Map<String, Path> statFiles = new LinkedHashMap<>(latest.getOrDefault("stats", Map.of()));
        latest.getOrDefault("box_scores", Map.of()).forEach((game, box) -> {
            if (latestAt.get("box_scores/" + game) > latestAt.getOrDefault("stats/" + game, -1L)) {
                statFiles.put(game, box);
            }
        });
        Map<String, List<StatLine>> lines = new LinkedHashMap<>();
        for (Map.Entry<String, Path> saved : statFiles.entrySet()) {
            if (!shown.test(saved.getKey())) continue;
            String game = prefix + saved.getKey();
            List<StatLine> gameLines = new ArrayList<>();
            JsonNode recorded = body(json, saved.getValue());
            boolean box = saved.getValue().getFileName().toString().contains("_box_scores_");
            List<StatLine> parsed = box ? ProviderParsing.boxScoreStats(recorded)
                    : ProviderParsing.stats(league, recorded);
            for (StatLine line : parsed) {
                if (!line.gameProviderId().equals(saved.getKey())) continue;
                gameLines.add(new StatLine(league, game, line.player(), line.played(), line.stats()));
            }
            lines.put(game, gameLines);
        }
        Map<String, List<FeedPlay>> plays = new LinkedHashMap<>();
        for (Map.Entry<String, Path> saved : latest.getOrDefault("plays", Map.of()).entrySet()) {
            if (!shown.test(saved.getKey())) continue;
            plays.put(prefix + saved.getKey(), ProviderParsing.plays(league, body(json, saved.getValue())).stream()
                    .filter(play -> play.gameProviderId().equals(saved.getKey())).toList());
        }
        List<FeedGameLine> gameLines = new ArrayList<>();
        for (Map.Entry<String, Path> saved : latest.getOrDefault("odds", Map.of()).entrySet()) {
            if (!shown.test(saved.getKey())) continue;
            for (FeedGameLine line : ProviderParsing.lines(league, body(json, saved.getValue()))) {
                if (!line.gameProviderId().equals(saved.getKey())) continue;
                gameLines.add(new FeedGameLine(league, prefix + saved.getKey(), line.homeSpread(), line.total(),
                        line.updatedAt() == null ? null : line.updatedAt().plus(shift)));
            }
        }
        Map<String, List<FeedPropLine>> propLines = new LinkedHashMap<>();
        for (Map.Entry<String, Path> saved : latest.getOrDefault("player_props", Map.of()).entrySet()) {
            if (!shown.test(saved.getKey())) continue;
            List<FeedPropLine> gameProps = new ArrayList<>();
            for (FeedPropLine line : ProviderParsing.propLines(league, body(json, saved.getValue()))) {
                if (!line.gameProviderId().equals(saved.getKey())) continue;
                gameProps.add(new FeedPropLine(league, prefix + saved.getKey(), line.playerProviderId(), line.stat(),
                        line.line(), line.updatedAt() == null ? null : line.updatedAt().plus(shift)));
            }
            propLines.put(prefix + saved.getKey(), gameProps);
        }
        // Recorded injury reports are for real players at another time: chunks leave reports alone.
        return new State(league, List.copyOf(games), lines, plays, gameLines, propLines, List.of(), List.of());
    }

    /** A saved response's body: recordings wrap it as `{receivedAt, league, endpoint, query, status, body}`. */
    private static JsonNode body(ObjectMapper json, Path file) throws IOException {
        JsonNode node = json.readTree(file.toFile());
        return node.has("body") ? node.path("body") : node;
    }

    // ---------------------------------------------------------------- Helpers

    private static League league(JsonNode file) {
        String league = text(file, "league", null);
        if (league == null) throw new IllegalArgumentException("\"league\" is required (NBA or NFL)");
        return League.valueOf(league);
    }

    private static Map<String, ObjectNode> byId(JsonNode array, String what) {
        Map<String, ObjectNode> byId = new LinkedHashMap<>();
        merge(byId, array, what);
        return byId;
    }

    /** Merges objects into `into` by their `id`; nested objects merge too, other values replace. */
    private static void merge(Map<String, ObjectNode> into, JsonNode array, String what) {
        if (array.isMissingNode() || array.isNull()) return;
        if (!array.isArray()) throw new IllegalArgumentException("\"" + what + "\" must be a list");
        for (JsonNode item : (ArrayNode) array) {
            String id = item.path("id").asText("");
            if (!NAME.matcher(id).matches()) {
                throw new IllegalArgumentException("Each of " + what + " needs an \"id\" of lowercase letters, digits,"
                        + " - or _");
            }
            ObjectNode existing = into.get(id);
            into.put(id, existing == null ? ((ObjectNode) item).deepCopy() : deepMerge(existing, (ObjectNode) item));
        }
    }

    private static ObjectNode deepMerge(ObjectNode base, ObjectNode change) {
        change.properties().forEach(entry -> {
            JsonNode current = base.get(entry.getKey());
            if (current instanceof ObjectNode object && entry.getValue() instanceof ObjectNode update) {
                deepMerge(object, update);
            } else {
                base.set(entry.getKey(), entry.getValue().deepCopy());
            }
        });
        return base;
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        return node.path(field).isNumber() ? node.path(field).decimalValue() : null;
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : fallback;
    }
}
