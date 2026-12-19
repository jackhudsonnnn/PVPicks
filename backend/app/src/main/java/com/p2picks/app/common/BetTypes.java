package com.p2picks.app.common;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The bet modes and leagues, with the names players see. A host can turn sports modes and leagues off at a table (the
 * Bet types setting); the database checks the same ids ({@code tables_sports_modes_off_check},
 * {@code tables_leagues_off_check}).
 */
public final class BetTypes {
    public static final Map<String, String> SPORTS_MODES = names(
            "spreads", "Spreads",
            "totals", "Totals",
            "player_props", "Player Props",
            "king_of_the_hill", "King Of The Hill",
            "next_score", "Next Score",
            "predict_drive", "Predict Drive");
    public static final List<String> LEAGUES = List.of("NBA", "NFL");
    public static final String U2PICK = "u2pick";
    public static final String JACKBLACK = "jackblack";
    public static final String HOLDEM = "holdem";

    /** Every mode, in the order the app lists them, with its name. */
    public static final Map<String, String> MODES;

    static {
        Map<String, String> modes = new LinkedHashMap<>();
        modes.put(U2PICK, "U2Pick");
        modes.putAll(SPORTS_MODES);
        modes.put(JACKBLACK, "Jackblack");
        modes.put(HOLDEM, "Hold'em");
        MODES = Collections.unmodifiableMap(modes);
    }

    private BetTypes() {}

    private static Map<String, String> names(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return Collections.unmodifiableMap(map);
    }

    /** {@code values} in their canonical order (the order above), so equal sets store and compare the same. */
    public static List<String> ordered(Collection<String> values, Collection<String> order) {
        return order.stream().filter(values::contains).toList();
    }
}
