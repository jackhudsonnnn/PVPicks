package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The games a bet can be proposed on now, as the ticker lists them (scheduled on the current New York date, or live
 * from earlier), Scheduled or Live only, with each team's full name and the players who can be picked. The bet box
 * reads this slate to tell which game and players a typed bet is about.
 */
@Component
public class SportsSlate {
    /** A team: its abbreviation, city and name ("Boston", "Celtics"). */
    public record Team(String abbreviation, String city, String name) {
        /** "Boston Celtics" (dev games without a city: the name alone). */
        public String fullName() {
            return city == null || city.isBlank() ? name : city + " " + name;
        }
    }

    /** One game on the slate. */
    public record Game(String id, League league, GameStatus status, Instant startsAt, Team away, Team home) {}

    /**
     * A player who can be picked for a game, with a rank among their team's players: the season average of the
     * league's headline stats (NBA points, NFL scrimmage yards), 0 without one.
     */
    public record Player(String id, String name, String team, String position, double rank) {}

    /** NFL positions with bet stats (passing, rushing, receiving, touchdowns); the rest never take a player bet. */
    private static final List<String> NFL_SKILL = List.of("QB", "RB", "FB", "WR", "TE");

    private final JdbcTemplate jdbc;
    private final PlayerStatsLookup players;
    private final Clock clock;

    SportsSlate(JdbcTemplate jdbc, PlayerStatsLookup players, Clock clock) {
        this.jdbc = jdbc;
        this.players = players;
        this.clock = clock;
    }

    /** Today's games that can still take a bet, live first, then by start. */
    public List<Game> games() {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZoneId.of(GameSync.NEW_YORK));
        return jdbc.query("""
                SELECT id, league, status, starts_at, home_abbreviation, home_city, home_name,
                       away_abbreviation, away_city, away_name
                FROM games
                WHERE status IN ('SCHEDULED', 'LIVE')
                  AND ((starts_at AT TIME ZONE '%1$s')::date = ?
                       OR (status = 'LIVE' AND (starts_at AT TIME ZONE '%1$s')::date < ?))
                  AND starts_at < ?
                ORDER BY status = 'LIVE' DESC, starts_at, id
                """.formatted(GameSync.NEW_YORK), (rs, row) -> new Game(rs.getString("id"),
                League.valueOf(rs.getString("league")), GameStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("starts_at").toInstant(),
                new Team(rs.getString("away_abbreviation"), rs.getString("away_city"), rs.getString("away_name")),
                new Team(rs.getString("home_abbreviation"), rs.getString("home_city"), rs.getString("home_name"))),
                today, today, Timestamp.from(now.plus(Duration.ofDays(1))));
    }

    /**
     * A game's pickable players (NFL: the positions with bet stats), best-ranked first within each team, so a caller
     * can keep each team's top few.
     */
    public List<Player> roster(Game game) {
        List<PlayerStatsLookup.GamePlayer> all = players.players(game.id()).stream()
                .filter(player -> game.league() == League.NBA || NFL_SKILL.contains(player.position()))
                .toList();
        Map<String, Map<String, Double>> averages = players.seasonAverages(
                all.stream().map(PlayerStatsLookup.GamePlayer::id).toList());
        List<Player> ranked = new ArrayList<>();
        for (PlayerStatsLookup.GamePlayer player : all) {
            Map<String, Double> average = averages.getOrDefault(player.id(), Map.of());
            double rank = game.league() == League.NBA ? average.getOrDefault("points", 0.0)
                    : average.getOrDefault("passing_yards", 0.0) + average.getOrDefault("rushing_yards", 0.0)
                            + average.getOrDefault("receiving_yards", 0.0);
            ranked.add(new Player(player.id(), player.name(), player.team(), player.position(), rank));
        }
        ranked.sort(Comparator.comparing(Player::team).thenComparing(Player::rank, Comparator.reverseOrder())
                .thenComparing(Player::name));
        return ranked;
    }

    /**
     * Active players (NFL: the positions with bet stats) whose team has no game in {@code games}: who a typed bet
     * can name and still find no game for.
     */
    public List<Player> offSlate(List<Game> games) {
        String[] teams = games.stream().flatMap(game -> java.util.stream.Stream.of(
                game.league() + ":" + game.home().abbreviation(), game.league() + ":" + game.away().abbreviation()))
                .toArray(String[]::new);
        return jdbc.query("""
                SELECT id, trim(first_name || ' ' || last_name) AS name, team_abbreviation, "position" FROM players
                WHERE active AND team_abbreviation IS NOT NULL
                  AND (league = 'NBA' OR "position" = ANY (?::text[]))
                  AND NOT (league || ':' || team_abbreviation = ANY (?::text[]))
                ORDER BY id
                """, (rs, row) -> new Player(rs.getString("id"), rs.getString("name"),
                        rs.getString("team_abbreviation"), rs.getString("position"), 0),
                NFL_SKILL.toArray(String[]::new), teams);
    }

    /** The bet stats of a league by key, with their labels ("threes" → "Threes Made"), in the form's order. */
    public static Map<String, String> stats(League league) {
        Map<String, String> out = new LinkedHashMap<>();
        for (StatLine.Stat stat : StatLine.STATS.get(league)) out.put(stat.key(), stat.label());
        return out;
    }
}
