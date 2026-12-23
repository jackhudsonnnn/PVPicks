package com.p2picks.app.points;

/** The starting points a table can have (domain rules, "Starting points"): whole points from 1 to 100,000. */
public final class StartingPoints {
    public static final int MIN_CENTS = 100;
    public static final int MAX_CENTS = 10_000_000;
    public static final String MESSAGE = "Starting points are a whole number from 1 to 100,000.";

    private StartingPoints() {}

    public static boolean valid(Integer cents) {
        return cents != null && cents >= MIN_CENTS && cents <= MAX_CENTS && cents % 100 == 0;
    }
}
