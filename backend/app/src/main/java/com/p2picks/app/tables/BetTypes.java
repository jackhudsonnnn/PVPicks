package com.p2picks.app.tables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The sports modes and leagues a host can turn off at a table (the Bet types setting), with the names chat uses.
 * The database checks the same ids ({@code tables_sports_modes_off_check}, {@code tables_leagues_off_check}).
 */
final class BetTypes {
    static final Map<String, String> SPORTS_MODES = names(
            "total_disaster", "Total Disaster",
            "give_and_take", "Give And Take",
            "either_or", "Either Or",
            "prop_hunt", "Prop Hunt",
            "king_of_the_hill", "King Of The Hill",
            "scorcerer", "Scorcerer");
    static final List<String> LEAGUES = List.of("NBA", "NFL");

    private BetTypes() {}

    private static Map<String, String> names(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return java.util.Collections.unmodifiableMap(map);
    }

    /** {@code values} in their canonical order (the order above), so equal sets store and compare the same. */
    static List<String> ordered(java.util.Collection<String> values, java.util.Collection<String> order) {
        return order.stream().filter(values::contains).toList();
    }
}
