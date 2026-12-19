package com.p2picks.app.sports;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** One dataset's polling: what is due for a league and how to fetch it. The {@link FeedScheduler} runs it. */
interface FeedJob {
    FeedDataset dataset();

    /**
     * The units of work this dataset has for the league, each with when it is due (not yet due is fine: the scheduler
     * skips it). Units are fetched separately, one or more requests each, for example one stats request per batch of
     * live games.
     */
    List<Due> due(League league, FeedStatus.Row status, Instant now);

    /**
     * Whether this dataset only uses budget the others left: at most one of its units runs per round, after every
     * other due unit, while the bucket still has a token (the season backfill).
     */
    default boolean spareOnly() {
        return false;
    }

    /** Fetches and stores one unit. A failure stops the dataset's other units this round and backs it off. */
    void run(League league, Due due, Instant now) throws FeedUnavailable;

    /**
     * A unit of work: due at {@code dueAt}, normally repeated every {@code interval}, with job-specific {@code work}.
     * Units are served most-late first, lateness being how many intervals past due they are, so frequent live work
     * comes before a refresh that can wait, and a refresh that has waited a whole interval competes as equal.
     */
    record Due(Instant dueAt, Duration interval, Object work) {
        /** First runs ({@link Instant#EPOCH}) rank first. */
        double lateness(Instant now) {
            return (double) Duration.between(dueAt, now).toMillis() / Math.max(1, interval.toMillis());
        }
    }

    /** Due one interval after the last run, or at once before the first. */
    static Instant after(Instant lastRunAt, Duration interval) {
        return lastRunAt == null ? Instant.EPOCH : lastRunAt.plus(interval);
    }
}
