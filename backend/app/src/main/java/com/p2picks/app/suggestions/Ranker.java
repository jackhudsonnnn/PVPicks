package com.p2picks.app.suggestions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Orders a page of the feed (owner decisions, 2026-12-21):
 * <ul>
 *   <li>the feed's first ticket is the best-scored one (the top slot plays it safe);</li>
 *   <li>live skips: a mode or game scrolled past quickly twice this feed session loses {@link #SKIP_PENALTY} for each
 *       quick skip after the first, for the rest of the session only;</li>
 *   <li>variety: no third ticket in a row of the same mode or the same game, unless it outscores the best one that
 *       keeps the variety by {@link #VARIETY_MARGIN}.</li>
 * </ul>
 * Ties go by the candidate's key, so the same pool always gives the same order.
 */
final class Ranker {
    private Ranker() {}

    static final double SKIP_PENALTY = 0.6;
    static final double VARIETY_MARGIN = 0.5;

    /** A candidate and its score. */
    record Scored(Candidate candidate, double score) {}

    /** A ticket already served this feed session, in order: its mode and game, and whether it was a quick skip. */
    record Served(String mode, String gameId, boolean skipped) {}

    static List<Scored> order(List<Scored> pool, List<Served> before, int count) {
        Map<String, Integer> modeSkips = new HashMap<>();
        Map<String, Integer> gameSkips = new HashMap<>();
        for (Served served : before) {
            if (!served.skipped()) continue;
            modeSkips.merge(served.mode(), 1, Integer::sum);
            if (served.gameId() != null) gameSkips.merge(served.gameId(), 1, Integer::sum);
        }
        Map<Scored, Double> adjusted = new HashMap<>();
        for (Scored scored : pool) {
            Candidate candidate = scored.candidate();
            double penalty = penalty(modeSkips.getOrDefault(candidate.mode(), 0))
                    + (candidate.gameId() == null ? 0 : penalty(gameSkips.getOrDefault(candidate.gameId(), 0)));
            adjusted.put(scored, scored.score() - penalty);
        }
        List<Scored> remaining = new ArrayList<>(pool);
        remaining.sort(Comparator.<Scored>comparingDouble(adjusted::get).reversed()
                .thenComparing(scored -> scored.candidate().key()));
        List<Served> recent = new ArrayList<>(before);
        List<Scored> out = new ArrayList<>();
        while (out.size() < count && !remaining.isEmpty()) {
            Scored pick = remaining.getFirst();
            if (!recent.isEmpty()) {
                Scored varied = remaining.stream().filter(scored -> !third(recent, scored.candidate())).findFirst()
                        .orElse(null);
                if (varied != null && varied != pick
                        && adjusted.get(pick) - adjusted.get(varied) < VARIETY_MARGIN) {
                    pick = varied;
                }
            }
            remaining.remove(pick);
            out.add(pick);
            recent.add(new Served(pick.candidate().mode(), pick.candidate().gameId(), false));
        }
        return out;
    }

    /** Two quick skips start the penalty; each one after adds to it. */
    private static double penalty(int skips) {
        return skips < 2 ? 0 : SKIP_PENALTY * (skips - 1);
    }

    /** Whether the candidate would be the third in a row of one mode or one game. */
    static boolean third(List<Served> recent, Candidate candidate) {
        if (recent.size() < 2) return false;
        Served last = recent.getLast();
        Served before = recent.get(recent.size() - 2);
        boolean sameMode = candidate.mode().equals(last.mode()) && candidate.mode().equals(before.mode());
        boolean sameGame = candidate.gameId() != null && Objects.equals(candidate.gameId(), last.gameId())
                && Objects.equals(candidate.gameId(), before.gameId());
        return sameMode || sameGame;
    }
}
