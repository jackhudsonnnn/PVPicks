package com.p2picks.app.betbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * What bet words mean ({@code sports/phrases.json}, beside the nickname table; owner decision, 2026-12-20): a phrase
 * fixes a mode, a stat or a line before any model reads the message ("moneyline" is a 0-point spread, "TD" is over
 * 0.5 touchdowns), and the ignore list holds words that never change a bet. The owner edits the file; code only reads
 * it.
 */
@Component
class Phrases {
    static final String FILE = "sports/phrases.json";

    /** One entry: the words, and what they fix (any part may be absent). {@code modes} in order of preference. */
    record Phrase(List<String> says, List<String> modes, String stat, BigDecimal line, String note) {}

    /** A phrase found in a message: the entry, the words it covered (normalized) and where. */
    record Hit(Phrase phrase, String said, int start, int end) {}

    private final List<Phrase> phrases;
    private final Set<String> ignore;

    @Autowired
    Phrases(ObjectMapper json) throws IOException {
        this(read(json));
    }

    Phrases(JsonNode doc) {
        List<Phrase> out = new ArrayList<>();
        for (JsonNode entry : doc.path("phrases")) {
            List<String> says = new ArrayList<>();
            entry.path("says").forEach(word -> {
                String norm = Names.norm(word.asText(""));
                if (!norm.isEmpty()) says.add(norm);
            });
            List<String> modes = new ArrayList<>();
            entry.path("modes").forEach(mode -> modes.add(mode.asText()));
            out.add(new Phrase(List.copyOf(says), List.copyOf(modes), entry.path("stat").asText(null),
                    entry.hasNonNull("line") ? entry.get("line").decimalValue() : null,
                    entry.path("note").asText(null)));
        }
        this.phrases = List.copyOf(out);
        Set<String> words = new LinkedHashSet<>();
        doc.path("ignore").forEach(word -> words.add(Names.norm(word.asText(""))));
        this.ignore = Set.copyOf(words);
    }

    private static JsonNode read(ObjectMapper json) throws IOException {
        ClassPathResource resource = new ClassPathResource(FILE);
        if (!resource.exists()) return json.createObjectNode();
        try (InputStream in = resource.getInputStream()) {
            return json.readTree(in);
        }
    }

    List<Phrase> all() {
        return phrases;
    }

    boolean ignored(String word) {
        return ignore.contains(word);
    }

    /**
     * The phrases in normalized words, longest first and never overlapping ("to win" before "to"), in message order.
     * {@code taken}: words already read as names, skipped.
     */
    List<Hit> find(List<String> words, boolean[] taken) {
        record Candidate(Phrase phrase, String said, int length) {}
        List<Candidate> candidates = new ArrayList<>();
        for (Phrase phrase : phrases) {
            for (String said : phrase.says()) candidates.add(new Candidate(phrase, said, said.split(" ").length));
        }
        candidates.sort(Comparator.comparingInt(Candidate::length).reversed());
        boolean[] used = taken.clone();
        List<Hit> hits = new ArrayList<>();
        for (Candidate candidate : candidates) {
            String[] parts = candidate.said().split(" ");
            for (int i = 0; i + parts.length <= words.size(); i++) {
                boolean match = true;
                for (int j = 0; j < parts.length && match; j++) {
                    match = !used[i + j] && words.get(i + j).equals(parts[j]);
                }
                if (!match) continue;
                for (int j = 0; j < parts.length; j++) used[i + j] = true;
                hits.add(new Hit(candidate.phrase(), candidate.said(), i, i + parts.length));
            }
        }
        hits.sort(Comparator.comparingInt(Hit::start));
        return List.copyOf(hits);
    }
}
