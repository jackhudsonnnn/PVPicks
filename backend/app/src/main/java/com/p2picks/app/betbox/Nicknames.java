package com.p2picks.app.betbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * What fans type besides real names ("Joker", "SGA", "Niners"): {@code sports/nicknames.json}, next to the roster,
 * keyed by {@code players.id} and {@code LEAGUE:ABBR}. The owner refreshes it about twice a season by pasting
 * {@code sports/nicknames-prompt.md} and the roster ({@code scripts/nickname-roster.sh}) into a chatbot (docs: Player
 * stats, "Nicknames"). Sloppy answers are harmless: an alias two players share is skipped, and one that only repeats
 * a real name adds nothing ({@link #player}).
 */
@Component
class Nicknames {
    static final String FILE = "sports/nicknames.json";

    private final Map<String, Set<String>> players;
    private final Map<String, Set<String>> teams;

    @Autowired
    Nicknames(ObjectMapper json) throws IOException {
        this(read(json));
    }

    Nicknames(JsonNode doc) {
        Map<String, Set<String>> raw = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        doc.path("players").properties().forEach(entry -> {
            Set<String> aliases = new LinkedHashSet<>();
            entry.getValue().forEach(alias -> {
                String norm = Names.norm(alias.asText(""));
                if (!norm.isEmpty()) aliases.add(norm);
            });
            aliases.forEach(alias -> counts.merge(alias, 1, Integer::sum));
            raw.put(entry.getKey(), aliases);
        });
        Map<String, Set<String>> unique = new HashMap<>();
        raw.forEach((id, aliases) -> {
            Set<String> kept = new LinkedHashSet<>();
            for (String alias : aliases) if (counts.get(alias) == 1) kept.add(alias);
            unique.put(id, Set.copyOf(kept));
        });
        this.players = Map.copyOf(unique);
        Map<String, Set<String>> teamAliases = new HashMap<>();
        doc.path("teams").properties().forEach(entry -> {
            Set<String> aliases = new HashSet<>();
            entry.getValue().forEach(alias -> {
                String norm = Names.norm(alias.asText(""));
                if (!norm.isEmpty()) aliases.add(norm);
            });
            teamAliases.put(entry.getKey(), Set.copyOf(aliases));
        });
        this.teams = Map.copyOf(teamAliases);
    }

    private static JsonNode read(ObjectMapper json) throws IOException {
        ClassPathResource resource = new ClassPathResource(FILE);
        if (!resource.exists()) return json.createObjectNode();
        try (InputStream in = resource.getInputStream()) {
            return json.readTree(in);
        }
    }

    /** A player's aliases (normalized), less any that only repeat their real name or a part of it. */
    Set<String> player(String playerId, String realName) {
        Set<String> aliases = players.getOrDefault(playerId, Set.of());
        if (aliases.isEmpty()) return aliases;
        String real = Names.norm(realName);
        Set<String> parts = new HashSet<>(java.util.List.of(real.split(" ")));
        parts.add(real);
        Set<String> out = new LinkedHashSet<>(aliases);
        out.removeAll(parts);
        return out;
    }

    /** A team's aliases (normalized) by {@code LEAGUE:ABBR}. */
    Set<String> team(String key) {
        return teams.getOrDefault(key, Set.of());
    }

    int playerCount() {
        return players.size();
    }
}
