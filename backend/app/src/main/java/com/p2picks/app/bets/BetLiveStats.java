package com.p2picks.app.bets;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.GameTimelines;
import com.p2picks.app.sports.MarketLines;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Live stats for a sports bet's ticket Details: the numbers its mode follows (a combined score, a margin, a player's
 * stat, each team's touchdowns and field goals) when the bet was proposed, when picks locked, and now.
 *
 * <p>The first two are snapshots in {@code bets.baseline} ({"proposed": {...}, "locked": {...}}), written by the
 * proposal and lock transactions. Once the bet is resolved or washed, "now" stops: it's the {@code result} snapshot
 * (with the score and clock in {@code resultGame}), written when the outcome is applied, and the read is
 * {@code closed}.
 *
 * <p>A bet whose mode follows a sportsbook line (Spreads, Totals, Player Props) also gets a "Suggested line" row: the
 * fresh median line ({@link MarketLines}) when proposed, at lock and now, stored beside the numbers as
 * {@code suggestedLine}. Its Result is the last line recorded before the bet was called, however old (a finished game
 * has no fresh line). It plays no part in the result.
 */
@Component
public class BetLiveStats {
    /** One tracked number. {@code target} is the line or target it's measured against, when the mode has one. */
    public record Row(String label, String detail, Integer proposed, Integer locked, Integer current,
            BigDecimal target, String targetLabel) {}

    /**
     * The Suggested line at each point; any may be null (no fresh line then). {@code signed}: a spread's, shown with
     * a + when positive.
     */
    public record LineRow(String label, String detail, boolean signed, BigDecimal proposed, BigDecimal locked,
            BigDecimal current) {}

    public record Team(String abbreviation, Integer score) {}

    /** A line that isn't a number: what it's about and where it stands (Predict Drive: "Drive", "Ended: Punt"). */
    public record State(String label, String text) {}

    /**
     * {@code closed}: the bet is resolved or washed, so the numbers (and the score and clock) are as of then.
     * {@code suggestedLine}: null for a mode without one, or when no line was ever recorded. {@code state}: the
     * mode's line that isn't a number, now or as of the call; null for a mode without one.
     */
    public record Live(String gameId, String league, String status, Integer period, String clock, Team away,
            Team home, List<Row> rows, LineRow suggestedLine, State state, boolean closed) {}

    static final String LINE = "suggestedLine";
    static final String STATE = "state";
    static final String LINE_LABEL = "Suggested line";

    private record Bet(String mode, String gameId, JsonNode config, boolean includesOvertime, JsonNode baseline,
            String status, Instant lockedAt) {
        boolean closed() {
            return status.equals("SETTLED") || status.equals("WASHED");
        }

        /** As its mode reads it; choices don't change what's followed. */
        SportsBet sports() {
            return new SportsBet(mode, includesOvertime, List.of(), lockedAt, config);
        }
    }

    private final JdbcTemplate jdbc;
    private final GameLookup games;
    private final PlayerStatsLookup stats;
    private final ObjectMapper json;
    private final GameTimelines timelines;
    private final MarketLines lines;
    private final Clock clock;
    private final SportsResolutionService resolution;

    BetLiveStats(JdbcTemplate jdbc, GameLookup games, PlayerStatsLookup stats, ObjectMapper json,
            GameTimelines timelines, MarketLines lines, Clock clock, SportsResolutionService resolution) {
        this.resolution = resolution;
        this.timelines = timelines;
        this.lines = lines;
        this.clock = clock;
        this.jdbc = jdbc;
        this.games = games;
        this.stats = stats;
        this.json = json;
    }

    /** Records the bet's tracked numbers as of now under {@code phase} ("proposed" or "locked"). No-op for U2Pick. */
    public void capture(UUID betId, String phase) {
        Optional<Bet> bet = bet(betId);
        if (bet.isEmpty() || bet.get().gameId() == null) return;
        Optional<GameLookup.Game> game = games.find(bet.get().gameId());
        if (game.isEmpty()) return;
        Map<String, Object> values = new LinkedHashMap<>(values(bet.get(), game.get(), timelines.of(game.get())));
        marketLine(bet.get(), fresh()).ifPresent(line -> values.put(LINE, line));
        if (values.isEmpty()) return;
        try {
            jdbc.update("""
                    UPDATE bets SET baseline = COALESCE(baseline, '{}'::jsonb) || jsonb_build_object(?::text, ?::jsonb)
                    WHERE id = ?
                    """, phase, json.writeValueAsString(values), betId);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot write live stats", exception);
        }
    }

    /**
     * Freezes the tracked numbers, the score and the clock as the bet is called (resolved or washed; a correction
     * records them again). No-op for a bet without a game.
     */
    public void captureResult(UUID betId) {
        Optional<Bet> bet = bet(betId);
        if (bet.isEmpty() || bet.get().gameId() == null) return;
        Optional<GameLookup.Game> found = games.find(bet.get().gameId());
        if (found.isEmpty()) return;
        GameLookup.Game g = found.get();
        Map<String, Object> clock = jdbc.queryForMap("SELECT period, clock FROM games WHERE id = ?", g.id());
        Map<String, Object> game = new LinkedHashMap<>();
        game.put("status", g.status().name());
        game.put("period", clock.get("period"));
        game.put("clock", clock.get("clock"));
        game.put("awayScore", g.away().score());
        game.put("homeScore", g.home().score());
        GameTimeline timeline = timelines.of(g);
        Map<String, Object> result = new LinkedHashMap<>(values(bet.get(), g, timeline));
        marketLine(bet.get(), latest()).ifPresent(line -> result.put(LINE, line));
        State state = state(bet.get(), g, timeline);
        if (state != null) result.put(STATE, state);
        try {
            jdbc.update("""
                    UPDATE bets SET baseline = COALESCE(baseline, '{}'::jsonb)
                        || jsonb_build_object('result', ?::jsonb, 'resultGame', ?::jsonb)
                    WHERE id = ?
                    """, json.writeValueAsString(result), json.writeValueAsString(game), betId);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot write live stats", exception);
        }
    }

    /** The bet's live stats, or empty for a bet without a game (U2Pick) or whose game is gone. */
    public Optional<Live> read(UUID betId) {
        Optional<Bet> found = bet(betId);
        if (found.isEmpty() || found.get().gameId() == null) return Optional.empty();
        Bet bet = found.get();
        Optional<GameLookup.Game> game = games.find(bet.gameId());
        if (game.isEmpty()) return Optional.empty();
        GameLookup.Game g = game.get();
        JsonNode proposed = bet.baseline() == null ? null : bet.baseline().get("proposed");
        JsonNode locked = bet.baseline() == null ? null : bet.baseline().get("locked");
        JsonNode result = bet.closed() && bet.baseline() != null ? bet.baseline().get("result") : null;
        JsonNode at = bet.closed() && bet.baseline() != null ? bet.baseline().get("resultGame") : null;
        GameTimeline timeline = result == null ? timelines.of(g) : null;
        Map<String, Integer> live = result == null ? values(bet, g, timeline) : Map.of();
        State state = result == null ? state(bet, g, timeline) : frozenState(result);
        List<Row> rows = new ArrayList<>();
        for (SportsMode.Tracked tracked : tracked(bet, g)) {
            Integer now = result == null ? live.get(tracked.key()) : number(result, tracked.key());
            rows.add(new Row(tracked.label(), tracked.detail(), number(proposed, tracked.key()),
                    number(locked, tracked.key()), now, tracked.target(), tracked.targetLabel()));
        }
        BigDecimal lineNow = result == null ? marketLine(bet, fresh()).orElse(null) : decimal(result, LINE);
        LineRow line = lineRow(bet, g, decimal(proposed, LINE), decimal(locked, LINE), lineNow);
        Team away = new Team(g.away().abbreviation(), g.away().score());
        Team home = new Team(g.home().abbreviation(), g.home().score());
        if (at != null) {
            return Optional.of(new Live(g.id(), g.league().name(), at.path("status").asText(),
                    number(at, "period"), at.hasNonNull("clock") ? at.get("clock").asText() : null,
                    new Team(away.abbreviation(), number(at, "awayScore")),
                    new Team(home.abbreviation(), number(at, "homeScore")), List.copyOf(rows), line, state, true));
        }
        Map<String, Object> clock = jdbc.queryForMap("SELECT period, clock FROM games WHERE id = ?", bet.gameId());
        return Optional.of(new Live(g.id(), g.league().name(), g.status().name(), (Integer) clock.get("period"),
                (String) clock.get("clock"), away, home, List.copyOf(rows), line, state, bet.closed()));
    }

    /**
     * A proposal's live stats before it exists, for the proposal sheet's preview: what the bet would follow, as it is
     * now (proposed and current are the same; nothing has locked). Empty when the game is gone.
     */
    public Optional<Live> preview(String mode, String gameId, JsonNode config, boolean includesOvertime) {
        Optional<GameLookup.Game> game = games.find(gameId);
        if (game.isEmpty()) return Optional.empty();
        GameLookup.Game g = game.get();
        Bet bet = new Bet(mode, gameId, config, includesOvertime, null, "ACTIVE", null);
        GameTimeline timeline = timelines.of(g);
        Map<String, Integer> now = values(bet, g, timeline);
        List<Row> rows = new ArrayList<>();
        for (SportsMode.Tracked tracked : tracked(bet, g)) {
            Integer value = now.get(tracked.key());
            rows.add(new Row(tracked.label(), tracked.detail(), value, null, value, tracked.target(),
                    tracked.targetLabel()));
        }
        BigDecimal lineNow = marketLine(bet, fresh()).orElse(null);
        Map<String, Object> clock = jdbc.queryForMap("SELECT period, clock FROM games WHERE id = ?", gameId);
        return Optional.of(new Live(g.id(), g.league().name(), g.status().name(), (Integer) clock.get("period"),
                (String) clock.get("clock"), new Team(g.away().abbreviation(), g.away().score()),
                new Team(g.home().abbreviation(), g.home().score()), List.copyOf(rows),
                lineRow(bet, g, lineNow, null, lineNow), state(bet, g, timeline), false));
    }

    /** What the bet's mode follows, in display order (none for a mode that isn't a sports mode). */
    private List<SportsMode.Tracked> tracked(Bet bet, GameLookup.Game game) {
        if (!SportsModes.has(bet.mode())) return List.of();
        return SportsModes.of(bet.mode()).tracked(bet.sports(), game, stats);
    }

    /** The mode's tracked numbers right now. Scores before the start count as 0. */
    private static Map<String, Integer> values(Bet bet, GameLookup.Game game, GameTimeline timeline) {
        if (!SportsModes.has(bet.mode())) return Map.of();
        return SportsModes.of(bet.mode()).values(bet.sports(), game, timeline);
    }

    /** The mode's line that isn't a number, right now; null for a mode without one. */
    private State state(Bet bet, GameLookup.Game game, GameTimeline timeline) {
        if (!SportsModes.has(bet.mode())) return null;
        SportsBet terms = bet.sports();
        SportsMode.State state = SportsModes.of(bet.mode()).state(terms,
                () -> resolution.countingFrom(terms, game, timeline), game, timeline);
        return state == null ? null : new State(state.label(), state.text());
    }

    /** The line as frozen at the call; null for a mode without one. */
    private static State frozenState(JsonNode result) {
        JsonNode state = result.get(STATE);
        if (state == null || !state.isObject()) return null;
        return new State(state.path("label").asText(), state.path("text").asText());
    }

    /** The row, or null when the mode has no line or none was ever recorded. */
    private static LineRow lineRow(Bet bet, GameLookup.Game game, BigDecimal proposed, BigDecimal locked,
            BigDecimal current) {
        if (proposed == null && locked == null && current == null) return null;
        SportsMode mode = SportsModes.of(bet.mode());
        return new LineRow(LINE_LABEL, mode.marketLineDetail(game), mode.marketLineDetail(game) != null, proposed,
                locked, current);
    }

    /** The sportsbook line the bet's line follows, by {@code lookup}; empty for modes without one. */
    private Optional<BigDecimal> marketLine(Bet bet, SportsMode.MarketLookup lookup) {
        if (!SportsModes.has(bet.mode())) return Optional.empty();
        return games.find(bet.gameId()).flatMap(game -> SportsModes.of(bet.mode()).marketLine(bet.sports(), game,
                lookup));
    }

    /** Fresh lines only, as the form suggests them. */
    private SportsMode.MarketLookup fresh() {
        Instant now = clock.instant();
        return new SportsMode.MarketLookup() {
            @Override
            public Optional<BigDecimal> gameLine(GameLookup.Game game, String market) {
                return lines.gameLine(game.id(), market, game.status() == GameStatus.LIVE, now);
            }

            @Override
            public Optional<BigDecimal> propLine(GameLookup.Game game, String playerId, String stat) {
                return lines.propLine(game.id(), playerId, stat, game.status() == GameStatus.LIVE, now);
            }
        };
    }

    /** The last line recorded, however old. */
    private SportsMode.MarketLookup latest() {
        return new SportsMode.MarketLookup() {
            @Override
            public Optional<BigDecimal> gameLine(GameLookup.Game game, String market) {
                return lines.latestGameLine(game.id(), market);
            }

            @Override
            public Optional<BigDecimal> propLine(GameLookup.Game game, String playerId, String stat) {
                return lines.latestPropLine(game.id(), playerId, stat);
            }
        };
    }

    private Optional<Bet> bet(UUID betId) {
        return jdbc.query("""
                SELECT mode, game_id, config::text AS config, includes_overtime, baseline::text AS baseline, status,
                       locked_at
                FROM bets WHERE id = ?
                """, (rs, row) -> new Bet(rs.getString("mode"), rs.getString("game_id"), tree(rs.getString("config")),
                        !Boolean.FALSE.equals(rs.getObject("includes_overtime")),
                        rs.getString("baseline") == null ? null : tree(rs.getString("baseline")),
                        rs.getString("status"),
                        rs.getTimestamp("locked_at") == null ? null : rs.getTimestamp("locked_at").toInstant()), betId)
                .stream().findFirst();
    }

    private JsonNode tree(String serialized) {
        try {
            return json.readTree(serialized);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot read bet", exception);
        }
    }

    private static BigDecimal decimal(JsonNode values, String key) {
        return values == null || !values.hasNonNull(key) ? null : values.get(key).decimalValue();
    }

    private static Integer number(JsonNode values, String key) {
        return values == null || !values.hasNonNull(key) ? null : values.get(key).asInt();
    }
}
