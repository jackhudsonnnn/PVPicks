package com.p2picks.app.sports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores sportsbook lines as one median per game and market ({@code game_lines}) and per game, player and stat
 * ({@code player_prop_lines}). A new row is added only when the median changes; otherwise the latest row's source
 * count and newest source time are refreshed, so the staleness rule sees current sources. Sources are anonymous:
 * only how many there were survives. Lines for games or players we don't store are skipped.
 */
@Service
public class LineSync {
    private final JdbcTemplate jdbc;

    LineSync(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The middle value, or the mean of the two middle ones (to the cent); null for none. */
    static BigDecimal median(List<BigDecimal> values) {
        List<BigDecimal> sorted = values.stream().filter(Objects::nonNull).sorted().toList();
        if (sorted.isEmpty()) return null;
        int middle = sorted.size() / 2;
        BigDecimal median = sorted.size() % 2 == 1 ? sorted.get(middle)
                : sorted.get(middle - 1).add(sorted.get(middle)).divide(BigDecimal.TWO, 2, RoundingMode.HALF_EVEN);
        return median.setScale(2, RoundingMode.HALF_EVEN);
    }

    private static Instant newest(List<Instant> times) {
        return times.stream().filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }

    /** Each source's current spread and total for some games; returns how many medians changed. */
    @Transactional
    public int recordGameLines(League league, List<FeedGameLine> lines, Instant observedAt) {
        Map<String, List<FeedGameLine>> byGame = new LinkedHashMap<>();
        for (FeedGameLine line : lines) {
            byGame.computeIfAbsent(league.name() + "-" + line.gameProviderId(), id -> new ArrayList<>()).add(line);
        }
        int changed = 0;
        for (var entry : byGame.entrySet()) {
            if (!exists("games", entry.getKey())) continue;
            List<FeedGameLine> sources = entry.getValue();
            changed += market(entry.getKey(), "spread", sources.stream().map(FeedGameLine::homeSpread).toList(),
                    sources.stream().filter(l -> l.homeSpread() != null).map(FeedGameLine::updatedAt).toList(),
                    observedAt);
            changed += market(entry.getKey(), "total", sources.stream().map(FeedGameLine::total).toList(),
                    sources.stream().filter(l -> l.total() != null).map(FeedGameLine::updatedAt).toList(),
                    observedAt);
        }
        return changed;
    }

    private int market(String gameId, String market, List<BigDecimal> values, List<Instant> times, Instant at) {
        BigDecimal median = median(values);
        if (median == null) return 0;
        if ("total".equals(market) && median.signum() <= 0) return 0;
        int sources = (int) values.stream().filter(Objects::nonNull).count();
        List<Map<String, Object>> latest = jdbc.queryForList("""
                SELECT id, line FROM game_lines WHERE game_id = ? AND market = ? ORDER BY observed_at DESC, id DESC
                LIMIT 1
                """, gameId, market);
        Timestamp newest = timestamp(newest(times));
        if (!latest.isEmpty() && ((BigDecimal) latest.getFirst().get("line")).compareTo(median) == 0) {
            jdbc.update("UPDATE game_lines SET sources = ?, newest_source_at = ? WHERE id = ?", sources, newest,
                    latest.getFirst().get("id"));
            return 0;
        }
        jdbc.update("""
                INSERT INTO game_lines (game_id, market, line, sources, newest_source_at, observed_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, gameId, market, median, sources, newest, Timestamp.from(at));
        return 1;
    }

    /** Each source's current over/under lines for one game's players; returns how many medians changed. */
    @Transactional
    public int recordPropLines(League league, String gameId, List<FeedPropLine> lines, Instant observedAt) {
        if (!exists("games", gameId)) return 0;
        Map<List<String>, List<FeedPropLine>> byPlayerStat = new LinkedHashMap<>();
        for (FeedPropLine line : lines) {
            byPlayerStat.computeIfAbsent(List.of(league.name() + "-" + line.playerProviderId(), line.stat()),
                    key -> new ArrayList<>()).add(line);
        }
        int changed = 0;
        for (var entry : byPlayerStat.entrySet()) {
            String player = entry.getKey().get(0);
            String stat = entry.getKey().get(1);
            if (!exists("players", player)) continue;
            List<FeedPropLine> sources = entry.getValue();
            BigDecimal median = median(sources.stream().map(FeedPropLine::line).toList());
            if (median == null || median.signum() < 0) continue;
            Timestamp newest = timestamp(newest(sources.stream().map(FeedPropLine::updatedAt).toList()));
            List<Map<String, Object>> latest = jdbc.queryForList("""
                    SELECT id, line FROM player_prop_lines WHERE game_id = ? AND player_id = ? AND stat = ?
                    ORDER BY observed_at DESC, id DESC LIMIT 1
                    """, gameId, player, stat);
            if (!latest.isEmpty() && ((BigDecimal) latest.getFirst().get("line")).compareTo(median) == 0) {
                jdbc.update("UPDATE player_prop_lines SET sources = ?, newest_source_at = ? WHERE id = ?",
                        sources.size(), newest, latest.getFirst().get("id"));
                continue;
            }
            jdbc.update("""
                    INSERT INTO player_prop_lines (game_id, player_id, stat, line, sources, newest_source_at,
                                                   observed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, gameId, player, stat, median, sources.size(), newest, Timestamp.from(observedAt));
            changed++;
        }
        return changed;
    }

    private boolean exists(String table, String id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM " + table + " WHERE id = ?)", Boolean.class, id));
    }

    private static Timestamp timestamp(Instant at) {
        return at == null ? null : Timestamp.from(at);
    }
}
