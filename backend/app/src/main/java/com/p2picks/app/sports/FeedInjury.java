package com.p2picks.app.sports;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * A player's current injury report. {@code note} is the provider's text, capped at {@link #MAX_NOTE} characters;
 * {@code returnDate} (NBA) and {@code reportedAt} (NFL) are null when the provider doesn't give them.
 */
public record FeedInjury(League league, String playerProviderId, Status status, String note, LocalDate returnDate,
                         Instant reportedAt) {
    public static final int MAX_NOTE = 500;

    /** The statuses the player picker can tag; "available" and unknown labels aren't reports. */
    public enum Status { OUT, DOUBTFUL, QUESTIONABLE, PROBABLE }

    public FeedInjury {
        Objects.requireNonNull(league, "league");
        Objects.requireNonNull(playerProviderId, "playerProviderId");
        Objects.requireNonNull(status, "status");
        if (note != null && note.length() > MAX_NOTE) note = note.substring(0, MAX_NOTE);
    }
}
