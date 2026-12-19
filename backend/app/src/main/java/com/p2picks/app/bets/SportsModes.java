package com.p2picks.app.bets;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Every sports mode by id ({@link SportsMode}). Adding a mode is one class and one line here. */
final class SportsModes {
    private static final Map<String, SportsMode> MODES = new LinkedHashMap<>();

    static {
        for (SportsMode mode : List.of(new TotalsMode(), new SpreadsMode(), new PlayerPropsMode(),
                new KingOfTheHillMode(), new NextScoreMode(), new PredictDriveMode())) {
            MODES.put(mode.id(), mode);
        }
    }

    private SportsModes() {}

    static boolean has(String id) {
        return MODES.containsKey(id);
    }

    /** The mode, or {@link IllegalArgumentException} for an id that isn't a sports mode. */
    static SportsMode of(String id) {
        SportsMode mode = MODES.get(id);
        if (mode == null) throw new IllegalArgumentException("Unsupported sports mode");
        return mode;
    }

    static Set<String> ids() {
        return java.util.Collections.unmodifiableSet(MODES.keySet());
    }
}
