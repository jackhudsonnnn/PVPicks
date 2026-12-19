package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * A mode on players from the bet's game, each judged on a stat against a number: Player Props (one player, a line)
 * and King Of The Hill (two players, each their own stat and target). With "Overtime counts" off, values are the last
 * observed before overtime began. Settled from player stats; the bet's start waits for stats that match the score.
 */
abstract class PlayerMode implements SportsMode {
    static final String DID_NOT_PLAY = "A player in the bet didn't play";

    /** One player in the bet: the stat they're judged on and the number they must reach. */
    record Racer(String player, String stat, BigDecimal target) {}

    @Override
    public FeedDataset settledFrom() {
        return FeedDataset.STATS;
    }

    @Override
    public Counting counting() {
        return Counting.MATCHING_STATS;
    }

    /** "Line" or "Target", beside each player's number. */
    abstract String targetLabel();

    /** The wash for a number reached by the bet's start. */
    abstract String aroundLock();

    /** The bet's players in {@code config} order, each with their stat and number. */
    static List<Racer> racers(SportsBet bet) {
        JsonNode config = bet.config();
        List<Racer> racers = new ArrayList<>();
        int index = 0;
        for (JsonNode id : config.path("players")) {
            // King Of The Hill: each player's own stat and target; Player Props: the bet's stat and line.
            String stat = config.path("stats").has(index) ? config.path("stats").get(index).asText()
                    : config.path("stat").asText();
            BigDecimal target = config.path("targets").has(index) ? config.path("targets").get(index).decimalValue()
                    : config.path("line").decimalValue();
            racers.add(new Racer(id.asText(), stat, target));
            index++;
        }
        return List.copyOf(racers);
    }

    @Override
    public List<Tracked> tracked(SportsBet bet, GameLookup.Game game, PlayerStatsLookup players) {
        List<Tracked> rows = new ArrayList<>();
        for (Racer racer : racers(bet)) {
            String statLabel = PlayerStatsLookup.label(game.league(), racer.stat());
            var player = players.player(game.id(), racer.player());
            String name = player.map(PlayerStatsLookup.GamePlayer::name).orElse("A player");
            String detail = player.map(p -> String.join(" ", nonBlank(p.team(), p.position()))).orElse("");
            rows.add(new Tracked(key(racer), name + " " + statLabel.toLowerCase(Locale.ROOT), detail, racer.target(),
                    targetLabel()));
        }
        return List.copyOf(rows);
    }

    @Override
    public Map<String, Integer> values(SportsBet bet, GameLookup.Game game, GameTimeline timeline) {
        Map<String, Integer> values = new LinkedHashMap<>();
        for (Racer racer : racers(bet)) values.put(key(racer), timeline.value(racer.player(), racer.stat()));
        return values;
    }

    private static String key(Racer racer) {
        return "player:" + racer.player();
    }

    @Override
    public Optional<String> reachedAroundLock(SportsBet bet, Instant from, GameTimeline timeline) {
        for (Racer racer : racers(bet)) {
            // At or before the count's start, as Next Score's baseline counts (the database keeps microseconds).
            int then = timeline.valueBefore(racer.player(), racer.stat(), from.plusNanos(1_000));
            if (BigDecimal.valueOf(then).compareTo(racer.target()) >= 0) return Optional.of(aroundLock());
        }
        return Optional.empty();
    }

    /** The player's value that counts: now, or with overtime off the last one before overtime began. */
    static int value(GameTimeline timeline, Racer racer, Instant cutoff) {
        return cutoff == null ? timeline.value(racer.player(), racer.stat())
                : timeline.valueBefore(racer.player(), racer.stat(), cutoff);
    }

    /** When overtime stops counting, or null when it counts (or never came). */
    static Instant cutoff(SportsBet bet, GameTimeline timeline) {
        return bet.includesOvertime() ? null : timeline.overtimeStart();
    }

    /**
     * The players and stats picked so far, checked: each stat offered for the game, each player in it, no player
     * twice, no more than the mode takes. Null (with a problem added) when the terms can't be worded yet.
     */
    Picked pick(Drafting drafting, List<String> statKeys, SportsDraftService.Terms terms, GameLookup.Game game,
            List<SportsDraftService.Problem> problems) {
        int playerCount = shape().players();
        if (statKeys.isEmpty() || statKeys.stream().anyMatch(key -> key == null || key.isBlank())) {
            problems.add(new SportsDraftService.Problem("stat", "Pick a stat."));
            return null;
        }
        if (statKeys.stream().anyMatch(key -> !PlayerStatsLookup.isStat(game.league(), key))) {
            problems.add(new SportsDraftService.Problem("stat", "That stat isn't offered for this game. Pick another."));
            return null;
        }
        List<PlayerStatsLookup.GamePlayer> picked = new ArrayList<>();
        for (String id : terms.players()) {
            Optional<PlayerStatsLookup.GamePlayer> player = drafting.player(game.id(), id);
            if (player.isEmpty()) {
                problems.add(new SportsDraftService.Problem("players", "That player isn't in this game. Pick another."));
                return null;
            }
            picked.add(player.get());
        }
        if (picked.stream().map(PlayerStatsLookup.GamePlayer::id).distinct().count() != picked.size()) {
            problems.add(new SportsDraftService.Problem("players", "Pick two different players."));
            return null;
        }
        if (picked.size() > playerCount) {
            problems.add(new SportsDraftService.Problem("players",
                    playerCount == 1 ? "Pick one player." : "Pick two players."));
            return null;
        }
        if (statKeys.size() > Math.max(1, playerCount)) {
            problems.add(new SportsDraftService.Problem("stat", "Pick a stat for each player."));
            return null;
        }
        return new Picked(picked, drafting.seasonAverages(picked.stream().map(PlayerStatsLookup.GamePlayer::id)
                .toList()));
    }

    /** Checked players, with their season averages by stat. */
    record Picked(List<PlayerStatsLookup.GamePlayer> players, Map<String, Map<String, Double>> averages) {
        Double average(PlayerStatsLookup.GamePlayer player, String stat) {
            return averages.getOrDefault(player.id(), Map.of()).get(stat);
        }
    }

    /** Display names as choices; two players with the same name are told apart by team. */
    static List<String> names(List<PlayerStatsLookup.GamePlayer> players) {
        List<String> names = players.stream().map(PlayerStatsLookup.GamePlayer::name).toList();
        if (names.size() == 2 && names.get(0).equalsIgnoreCase(names.get(1))) {
            return players.stream().map(player -> player.name() + " (" + player.team() + ")").toList();
        }
        return names;
    }

    private static List<String> nonBlank(String... parts) {
        List<String> kept = new ArrayList<>();
        for (String part : parts) if (part != null && !part.isBlank()) kept.add(part);
        return kept;
    }
}
