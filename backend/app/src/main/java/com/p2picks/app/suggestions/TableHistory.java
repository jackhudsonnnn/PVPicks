package com.p2picks.app.suggestions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A table's recent bets, newest first, as the ranking reads them: what the table plays, on which games, teams and
 * players, and what's still open. Only this table's bets: each table's feed learns from its own play (owner decision,
 * 2026-12-21).
 */
record TableHistory(List<Bet> bets) {
    /** How many of the newest bets the ranking reads. */
    static final int DEPTH = 200;

    TableHistory {
        bets = List.copyOf(bets);
    }

    /**
     * One past bet. {@code league} and {@code teams} come from its game (none for U2Pick and card games);
     * {@code windowSec} is how long it took picks or joins, as proposed or as cut short by its game's start.
     */
    record Bet(String mode, String gameId, String league, List<String> teams, List<String> players, String stat,
               Instant createdAt, boolean open, long wagerCents, int windowSec) {
        Bet {
            teams = List.copyOf(teams);
            players = List.copyOf(players);
        }

        String key() {
            return Candidate.key(mode, gameId, players, stat);
        }

        boolean cardGame() {
            return Candidates.CARD_GAMES.contains(mode);
        }
    }

    static TableHistory load(JdbcTemplate jdbc, ObjectMapper json, UUID tableId) {
        return new TableHistory(jdbc.query("""
                SELECT b.mode, b.game_id, g.league, g.away_abbreviation, g.home_abbreviation, b.config::text AS config,
                       b.created_at, b.status IN ('ACTIVE', 'PENDING') AS open, b.wager_cents,
                       greatest(0, round(extract(epoch FROM b.locks_at - b.created_at)))::int AS window_sec
                FROM bets b LEFT JOIN games g ON g.id = b.game_id
                WHERE b.table_id = ?
                ORDER BY b.created_at DESC, b.id
                LIMIT ?
                """, (rs, row) -> {
            JsonNode config = read(json, rs.getString("config"));
            List<String> players = new ArrayList<>();
            config.path("players").forEach(player -> {
                if (player.isTextual()) players.add(player.textValue());
            });
            String stat = config.path("stat").isTextual() ? config.path("stat").textValue() : null;
            List<String> teams = rs.getString("away_abbreviation") == null ? List.of()
                    : List.of(rs.getString("away_abbreviation"), rs.getString("home_abbreviation"));
            return new Bet(rs.getString("mode"), rs.getString("game_id"), rs.getString("league"), teams, players,
                    stat, rs.getTimestamp("created_at").toInstant(), rs.getBoolean("open"),
                    rs.getLong("wager_cents"), rs.getInt("window_sec"));
        }, tableId, DEPTH));
    }

    private static JsonNode read(ObjectMapper json, String text) {
        try {
            return json.readTree(text);
        } catch (com.fasterxml.jackson.core.JsonProcessingException unreadable) {
            return json.createObjectNode();
        }
    }
}
