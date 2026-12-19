package com.p2picks.app.demo;

import com.p2picks.app.sports.FeedGame;
import com.p2picks.app.sports.FeedPlayer;
import com.p2picks.app.sports.StatLine;
import com.p2picks.app.sports.StatsSync;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.GameSync;
import com.p2picks.app.sports.League;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Games that are always on: three slots (two NBA, one NFL) that each loop through a 15-minute pregame, 75 minutes
 * live and 10 minutes final, staggered so there are live games at any hour. Each loop is a new game
 * ({@code NBA-DEV-demo-<slot>-<loop>}) written through the real dev game sync, so bets on them lock and settle like
 * any other, and each slot also lists its next {@link #AHEAD} loops as scheduled games. A league's slots take turns
 * through rounds of every real team (owner decision, 2026-12-19): each team plays once a round, in a shuffled order,
 * and two games at once never share a team. A game's teams and scores are a pure function of the clock: nothing to
 * save, and a restart picks up where the loop is. Its players are the teams' real rosters ({@link DemoRosters}), or
 * made-up ones until the feed has them. See docs/site/demo-data.md.
 */
@Component
@ConditionalOnProperty(name = "pvpicks.demo.enabled", havingValue = "true")
public class DemoGames {
    private static final Logger log = LoggerFactory.getLogger(DemoGames.class);
    static final Instant ANCHOR = Instant.parse("2026-01-01T00:00:00Z");
    static final Duration PREGAME = Duration.ofMinutes(15);
    static final Duration LIVE = Duration.ofMinutes(75);
    static final Duration LOOP = Duration.ofMinutes(100);
    /** How many loops past the current one each slot lists as scheduled games. */
    static final int AHEAD = 2;

    record Slot(String name, League league, Duration offset) {}

    static final List<Slot> SLOTS = List.of(
            new Slot("nba1", League.NBA, Duration.ZERO),
            new Slot("nfl1", League.NFL, Duration.ofMinutes(35)),
            new Slot("nba2", League.NBA, Duration.ofMinutes(65)));

    record Club(String abbreviation, String city, String name) {}

    /** Every team, with the feed's abbreviations and names. */
    static final List<Club> NBA = List.of(
            new Club("ATL", "Atlanta", "Hawks"), new Club("BOS", "Boston", "Celtics"),
            new Club("BKN", "Brooklyn", "Nets"), new Club("CHA", "Charlotte", "Hornets"),
            new Club("CHI", "Chicago", "Bulls"), new Club("CLE", "Cleveland", "Cavaliers"),
            new Club("DAL", "Dallas", "Mavericks"), new Club("DEN", "Denver", "Nuggets"),
            new Club("DET", "Detroit", "Pistons"), new Club("GSW", "Golden State", "Warriors"),
            new Club("HOU", "Houston", "Rockets"), new Club("IND", "Indiana", "Pacers"),
            new Club("LAC", "LA", "Clippers"), new Club("LAL", "Los Angeles", "Lakers"),
            new Club("MEM", "Memphis", "Grizzlies"), new Club("MIA", "Miami", "Heat"),
            new Club("MIL", "Milwaukee", "Bucks"), new Club("MIN", "Minnesota", "Timberwolves"),
            new Club("NOP", "New Orleans", "Pelicans"), new Club("NYK", "New York", "Knicks"),
            new Club("OKC", "Oklahoma City", "Thunder"), new Club("ORL", "Orlando", "Magic"),
            new Club("PHI", "Philadelphia", "76ers"), new Club("PHX", "Phoenix", "Suns"),
            new Club("POR", "Portland", "Trail Blazers"), new Club("SAC", "Sacramento", "Kings"),
            new Club("SAS", "San Antonio", "Spurs"), new Club("TOR", "Toronto", "Raptors"),
            new Club("UTA", "Utah", "Jazz"), new Club("WAS", "Washington", "Wizards"));
    static final List<Club> NFL = List.of(
            new Club("ARI", "Arizona", "Cardinals"), new Club("ATL", "Atlanta", "Falcons"),
            new Club("BAL", "Baltimore", "Ravens"), new Club("BUF", "Buffalo", "Bills"),
            new Club("CAR", "Carolina", "Panthers"), new Club("CHI", "Chicago", "Bears"),
            new Club("CIN", "Cincinnati", "Bengals"), new Club("CLE", "Cleveland", "Browns"),
            new Club("DAL", "Dallas", "Cowboys"), new Club("DEN", "Denver", "Broncos"),
            new Club("DET", "Detroit", "Lions"), new Club("GB", "Green Bay", "Packers"),
            new Club("HOU", "Houston", "Texans"), new Club("IND", "Indianapolis", "Colts"),
            new Club("JAX", "Jacksonville", "Jaguars"), new Club("KC", "Kansas City", "Chiefs"),
            new Club("LAC", "Los Angeles", "Chargers"), new Club("LAR", "Los Angeles", "Rams"),
            new Club("LV", "Las Vegas", "Raiders"), new Club("MIA", "Miami", "Dolphins"),
            new Club("MIN", "Minnesota", "Vikings"), new Club("NE", "New England", "Patriots"),
            new Club("NO", "New Orleans", "Saints"), new Club("NYG", "New York", "Giants"),
            new Club("NYJ", "New York", "Jets"), new Club("PHI", "Philadelphia", "Eagles"),
            new Club("PIT", "Pittsburgh", "Steelers"), new Club("SEA", "Seattle", "Seahawks"),
            new Club("SF", "San Francisco", "49ers"), new Club("TB", "Tampa Bay", "Buccaneers"),
            new Club("TEN", "Tennessee", "Titans"), new Club("WSH", "Washington", "Commanders"));

    /** A game's players: who plays (the demo's production goes to them, best first) and who sits. */
    record Rosters(List<FeedPlayer> homeStarters, List<FeedPlayer> homeBench, List<FeedPlayer> awayStarters,
                   List<FeedPlayer> awayBench) {}

    private final GameSync sync;
    private final StatsSync stats;
    private final DemoRosters real;
    private final Clock clock;
    /** Each game's players, fixed once it tips off (or once real ones are found). */
    private final Map<String, Rosters> rosters = new ConcurrentHashMap<>();
    /** What each game's stored lines show (its minute, or pregame), so a tick writes only what changed. */
    private final Map<String, Long> written = new ConcurrentHashMap<>();

    DemoGames(GameSync sync, StatsSync stats, DemoRosters real, Clock clock) {
        this.sync = sync;
        this.stats = stats;
        this.real = real;
        this.clock = clock;
    }

    /** After a demo reset wiped the stored lines: write them all again. */
    void forget() {
        rosters.clear();
        written.clear();
    }

    @Scheduled(fixedDelayString = "${pvpicks.demo.games.tick:PT10S}", initialDelayString = "PT5S")
    public void tick() {
        Instant now = clock.instant();
        try {
            Map<League, List<FeedGame>> games = new EnumMap<>(League.class);
            Map<String, long[]> loops = new LinkedHashMap<>();
            for (Slot slot : SLOTS) {
                long current = loop(slot, now);
                for (long n = current; n <= current + AHEAD; n++) {
                    FeedGame game = game(slot, n, now);
                    games.computeIfAbsent(slot.league(), league -> new ArrayList<>()).add(game);
                    loops.put(game.id(), new long[] {SLOTS.indexOf(slot), n});
                }
            }
            games.forEach((league, list) -> sync.recordDev(league, list, now));
            rosters.keySet().retainAll(loops.keySet());
            written.keySet().retainAll(loops.keySet());
            // Box scores for the player modes, from the same minute-by-minute scoring, written when they change.
            for (Map.Entry<String, long[]> entry : loops.entrySet()) {
                Slot slot = SLOTS.get((int) entry.getValue()[0]);
                long n = entry.getValue()[1];
                Instant tipOff = tipOff(slot, n);
                boolean started = !now.isBefore(tipOff);
                Rosters players = rostersFor(slot, n, entry.getKey(), started);
                if (players == null) continue;
                long minute = started ? Math.min(Duration.between(tipOff, now).toMinutes(), LIVE.toMinutes()) : -1;
                if (Long.valueOf(minute).equals(written.get(entry.getKey()))) continue;
                stats.recordGame(entry.getKey(), box(slot, n, now, players), now);
                written.put(entry.getKey(), minute);
            }
        } catch (RuntimeException exception) {
            log.warn("Demo games tick failed", exception);
        }
    }

    /**
     * The game's players: real ones once the feed has both teams, else made-up ones, and only from tip-off (a
     * pregame game waits for the real rosters rather than listing made-up players it would have to take back).
     */
    private Rosters rostersFor(Slot slot, long n, String gameId, boolean started) {
        Rosters known = rosters.get(gameId);
        if (known != null) return known;
        Club[] sides = matchup(slot, n);
        List<FeedPlayer> home = started && real.madeUp(gameId) ? List.of()
                : real.roster(slot.league(), sides[0].abbreviation());
        List<FeedPlayer> away = home.isEmpty() ? List.of() : real.roster(slot.league(), sides[1].abbreviation());
        Rosters found;
        if (!home.isEmpty() && !away.isEmpty()) {
            found = lineup(slot.league(), sides, home, away);
        } else if (started) {
            found = new Rosters(roster(slot.league(), sides[0].abbreviation()), List.of(),
                    roster(slot.league(), sides[1].abbreviation()), List.of());
        } else {
            return null;
        }
        rosters.put(gameId, found);
        return found;
    }

    /** Real rosters (best first) as starters and bench: NFL starters fill the demo's positions, made-up if missing. */
    static Rosters lineup(League league, Club[] sides, List<FeedPlayer> home, List<FeedPlayer> away) {
        List<List<FeedPlayer>> split = new ArrayList<>();
        for (int side = 0; side < 2; side++) {
            List<FeedPlayer> ranked = side == 0 ? home : away;
            List<FeedPlayer> starters = new ArrayList<>();
            List<FeedPlayer> bench = new ArrayList<>(ranked);
            if (league == League.NBA) {
                starters.addAll(bench.subList(0, Math.min(SHARE.length, bench.size())));
                bench.removeAll(starters);
            } else {
                List<FeedPlayer> madeUp = roster(league, sides[side].abbreviation());
                for (int i = 0; i < NFL_POSITIONS.length; i++) {
                    String role = NFL_POSITIONS[i];
                    FeedPlayer pick = bench.stream().filter(player -> plays(role, player.position())).findFirst()
                            .orElse(madeUp.get(i));
                    bench.remove(pick);
                    starters.add(pick);
                }
            }
            split.add(starters);
            split.add(bench);
        }
        return new Rosters(split.get(0), split.get(1), split.get(2), split.get(3));
    }

    /** Whether a real position can fill a demo role: fullbacks run, place kickers kick. */
    private static boolean plays(String role, String position) {
        if (position == null) return false;
        return switch (role) {
            case "RB" -> position.equals("RB") || position.equals("FB");
            case "K" -> position.equals("K") || position.equals("PK");
            default -> position.equals(role);
        };
    }

    static long loop(Slot slot, Instant at) {
        return Math.floorDiv(Duration.between(ANCHOR.plus(slot.offset()), at).toSeconds(), LOOP.toSeconds());
    }

    private static Instant tipOff(Slot slot, long n) {
        return ANCHOR.plus(slot.offset()).plus(LOOP.multipliedBy(n)).plus(PREGAME);
    }

    /**
     * Home and away in the slot's loop {@code n}: the league's slots take turns through rounds of every team (game
     * {@code n * slots + slot}), each round a seeded shuffle. A round whose first game would share a team with the last
     * game of the round before (they overlap in time) swaps that pair with the first one that doesn't.
     */
    static Club[] matchup(Slot slot, long n) {
        List<Slot> same = SLOTS.stream().filter(each -> each.league() == slot.league()).toList();
        List<Club> clubs = slot.league() == League.NBA ? NBA : NFL;
        int perRound = clubs.size() / 2;
        long index = n * same.size() + same.indexOf(slot);
        long round = Math.floorDiv(index, perRound);
        int at = (int) Math.floorMod(index, perRound);
        List<Club> order = shuffled(slot.league(), clubs, round);
        List<Club> before = shuffled(slot.league(), clubs, round - 1);
        List<Club> last = before.subList(clubs.size() - 2, clubs.size());
        int first = 0;
        while (last.contains(order.get(2 * first)) || last.contains(order.get(2 * first + 1))) first++;
        if (at == 0) at = first;
        else if (at == first) at = 0;
        return new Club[] {order.get(2 * at), order.get(2 * at + 1)};
    }

    private static List<Club> shuffled(League league, List<Club> clubs, long round) {
        List<Club> order = new ArrayList<>(clubs);
        Collections.shuffle(order, new Random(league.ordinal() * 1_000_003L + round));
        return order;
    }

    private static final String[] FIRST = {"Jalen", "Marcus", "Tyrese", "Devin", "Isaiah", "Caleb", "Darius",
        "Malik", "Andre", "Jordan", "Trey", "Cam", "Xavier", "Zion", "Ty", "Nico"};
    private static final String[] LAST = {"Holloway", "Brightwater", "Okafor", "Lindqvist", "Ramsey", "Delacroix",
        "Whitfield", "Abernathy", "Castellano", "Mbeki", "Sorensen", "Prescott", "Vasquez", "Thornbury", "Kowalski"};
    private static final String[] NBA_POSITIONS = {"G", "G", "F", "F", "C", "G", "F", "C"};
    /** The demo's NFL starters by role, in production order. */
    private static final String[] NFL_POSITIONS = {"QB", "RB", "WR", "WR", "TE", "RB", "WR", "K"};
    /** Each player's share of the team's production, best first. */
    private static final double[] SHARE = {0.24, 0.18, 0.15, 0.12, 0.10, 0.09, 0.07, 0.05};

    /** A club's made-up roster, until the feed has its real one: the same eight players every game, stable ids. */
    static List<FeedPlayer> roster(League league, String club) {
        Random random = new Random(club.hashCode() * 31L + league.ordinal());
        List<FeedPlayer> players = new ArrayList<>();
        for (int i = 0; i < SHARE.length; i++) {
            players.add(new FeedPlayer(league, "DEV-demo-" + club + "-" + (i + 1), FIRST[random.nextInt(FIRST.length)],
                    LAST[random.nextInt(LAST.length)], (league == League.NBA ? NBA_POSITIONS : NFL_POSITIONS)[i], club));
        }
        return players;
    }

    /**
     * Both teams' lines in loop {@code n} as it stands at {@code at}: the starters' from the score, everyone else's as
     * didn't play. Before tip-off everyone's a blank line, so the players are there to bet on.
     */
    static List<StatLine> box(Slot slot, long n, Instant at, Rosters rosters) {
        Instant tipOff = tipOff(slot, n);
        String providerId = "DEV-demo-" + slot.name() + "-" + n;
        List<StatLine> lines = new ArrayList<>();
        List<List<FeedPlayer>> starters = List.of(rosters.homeStarters(), rosters.awayStarters());
        List<List<FeedPlayer>> benches = List.of(rosters.homeBench(), rosters.awayBench());
        if (at.isBefore(tipOff)) {
            for (int side = 0; side < 2; side++) {
                for (FeedPlayer player : starters.get(side)) {
                    lines.add(new StatLine(slot.league(), providerId, player, false, Map.of()));
                }
                for (FeedPlayer player : benches.get(side)) {
                    lines.add(new StatLine(slot.league(), providerId, player, false, Map.of()));
                }
            }
            return lines;
        }
        Random random = new Random(slot.name().hashCode() * 1_000_003L + n);
        int minutes = (int) LIVE.toMinutes();
        int[][] scored = scoring(slot.league(), random, minutes);
        int upTo = (int) Math.min(Duration.between(tipOff, at).toMinutes(), minutes);
        for (int side = 0; side < 2; side++) {
            int points = 0;
            int touchdowns = 0;
            int fieldGoals = 0;
            for (int m = 0; m < upTo; m++) {
                int minute = scored[side][m];
                points += minute;
                // A minute's points are a touchdown with its extra point (7), a field goal (3) and/or a safety (2),
                // so the kicker's line explains the score the way Next Score reads it.
                if (minute >= 6) {
                    touchdowns++;
                    minute -= 7;
                }
                if (minute >= 3) fieldGoals++;
            }
            List<FeedPlayer> players = starters.get(side);
            for (int i = 0; i < players.size(); i++) {
                double share = SHARE[i];
                Map<String, Integer> line = new LinkedHashMap<>();
                if (slot.league() == League.NBA) {
                    int playerPoints = (int) Math.round(points * share);
                    line.put("points", playerPoints);
                    line.put("rebounds", (int) Math.round(upTo * share * 0.6));
                    line.put("assists", (int) Math.round(upTo * share * 0.4));
                    line.put("threes", playerPoints / 9);
                    line.put("stocks", (int) Math.round(upTo * share * 0.12));
                } else {
                    // The starter's demo role, whatever the feed calls their position (a fullback runs as a back).
                    String role = NFL_POSITIONS[i];
                    line.put("passing_yards", role.equals("QB") ? points * 8 + upTo * 2 : 0);
                    line.put("rushing_yards", role.equals("RB") ? (int) Math.round(upTo * share * 6) : 0);
                    boolean catches = role.equals("WR") || role.equals("TE") || role.equals("RB");
                    line.put("receiving_yards", catches ? (int) Math.round(upTo * share * 8) : 0);
                    line.put("receptions", catches ? (int) Math.round(upTo * share * 0.6) : 0);
                    // Touchdowns go round-robin to the backs and receivers (players 2-5).
                    int scorers = 4;
                    line.put("touchdowns", i >= 1 && i <= scorers ? touchdowns / scorers
                            + (touchdowns % scorers >= i ? 1 : 0) : 0);
                    boolean kicker = role.equals("K");
                    line.put("field_goals", kicker ? fieldGoals : 0);
                    line.put("extra_points", kicker ? touchdowns : 0);
                }
                lines.add(new StatLine(slot.league(), providerId, players.get(i), true, line));
            }
            for (FeedPlayer player : benches.get(side)) {
                lines.add(new StatLine(slot.league(), providerId, player, false, Map.of()));
            }
        }
        return lines;
    }

    /** The slot's game in loop {@code n}, as it stands at {@code at}. */
    static FeedGame game(Slot slot, long n, Instant at) {
        Instant tipOff = tipOff(slot, n);
        Random random = new Random(slot.name().hashCode() * 1_000_003L + n);
        Club[] sides = matchup(slot, n);
        Club home = sides[0];
        Club away = sides[1];
        int minutes = (int) LIVE.toMinutes();
        int[][] scored = scoring(slot.league(), random, minutes);
        String providerId = "DEV-demo-" + slot.name() + "-" + n;
        long played = Duration.between(tipOff, at).toMinutes();
        if (at.isBefore(tipOff)) {
            return new FeedGame(slot.league(), providerId, GameStatus.SCHEDULED, tipOff, null, null,
                    team(home, null, null), team(away, null, null), null);
        }
        boolean over = played >= minutes;
        int upTo = (int) Math.min(played, minutes);
        int quarter = Math.min(4, 1 + upTo * 4 / minutes);
        double quarterLength = minutes / 4.0;
        double intoQuarter = upTo - (quarter - 1) * quarterLength;
        int clockMinutes = slot.league() == League.NBA ? 12 : 15;
        int secondsLeft = (int) Math.max(0, Math.round(clockMinutes * 60 * (1 - intoQuarter / quarterLength)));
        String gameClock = over ? null : "%d:%02d".formatted(secondsLeft / 60, secondsLeft % 60);
        return new FeedGame(slot.league(), providerId, over ? GameStatus.FINAL : GameStatus.LIVE, tipOff,
                over ? 4 : quarter, gameClock, team(home, scored[0], upTo), team(away, scored[1], upTo), null);
    }

    /**
     * Points per minute for home and away. NBA about 115 a side, NFL about 24, and never tied at the end (the demo
     * has no overtime): the home side gets a last-minute point or field goal.
     */
    private static int[][] scoring(League league, Random random, int minutes) {
        int[][] scored = new int[2][minutes];
        for (int side = 0; side < 2; side++) {
            for (int m = 0; m < minutes; m++) {
                if (league == League.NBA) {
                    scored[side][m] = new int[] {0, 1, 1, 2, 2, 2, 3}[random.nextInt(7)];
                } else if (random.nextDouble() < 0.06) {
                    double kind = random.nextDouble();
                    scored[side][m] = kind < 0.6 ? 7 : kind < 0.95 ? 3 : 2;
                }
            }
        }
        int home = 0;
        int away = 0;
        for (int m = 0; m < minutes; m++) {
            home += scored[0][m];
            away += scored[1][m];
        }
        if (home == away) scored[0][minutes - 1] += league == League.NBA ? 1 : 3;
        return scored;
    }

    private static FeedGame.Team team(Club club, int[] scored, Integer upTo) {
        if (scored == null) return new FeedGame.Team(club.abbreviation(), club.name(), club.city(), null, List.of());
        int minutes = scored.length;
        List<Integer> periods = new ArrayList<>();
        int total = 0;
        for (int quarter = 0; quarter < 4; quarter++) {
            int from = quarter * minutes / 4;
            int to = (quarter + 1) * minutes / 4;
            if (from >= upTo && quarter > 0) break;
            int points = 0;
            for (int m = from; m < Math.min(to, upTo); m++) points += scored[m];
            periods.add(points);
            total += points;
        }
        return new FeedGame.Team(club.abbreviation(), club.name(), club.city(), total, periods);
    }
}
