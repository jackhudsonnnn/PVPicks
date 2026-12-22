package com.p2picks.app.betbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The stat a typed bet assumes for a player named without one ({@code sports/headline-stats.json}; owner decision,
 * 2026-12-20): by league and position, best first; {@code *} is every other position. The pipeline takes the first
 * with a sportsbook line, else the first with any suggestion, else the first.
 */
@Component
public class HeadlineStats {
    static final String FILE = "sports/headline-stats.json";

    private final Map<String, Map<String, List<String>>> byLeague;

    @Autowired
    HeadlineStats(ObjectMapper json) throws IOException {
        this(read(json));
    }

    HeadlineStats(JsonNode doc) {
        Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();
        doc.properties().forEach(league -> {
            if (league.getKey().startsWith("_")) return;
            Map<String, List<String>> positions = new LinkedHashMap<>();
            league.getValue().properties().forEach(position -> {
                List<String> stats = new ArrayList<>();
                position.getValue().forEach(stat -> stats.add(stat.asText()));
                positions.put(position.getKey(), List.copyOf(stats));
            });
            out.put(league.getKey(), Map.copyOf(positions));
        });
        this.byLeague = Map.copyOf(out);
    }

    private static JsonNode read(ObjectMapper json) throws IOException {
        ClassPathResource resource = new ClassPathResource(FILE);
        if (!resource.exists()) return json.createObjectNode();
        try (InputStream in = resource.getInputStream()) {
            return json.readTree(in);
        }
    }

    /** The stats to try for a player, best first; empty when the league has none listed. */
    public List<String> order(String league, String position) {
        Map<String, List<String>> positions = byLeague.getOrDefault(league, Map.of());
        List<String> stats = position == null ? null : positions.get(position);
        return stats != null ? stats : positions.getOrDefault("*", List.of());
    }

    Map<String, Map<String, List<String>>> all() {
        return byLeague;
    }
}
