package com.p2picks.app.sports;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Per-league token buckets for provider requests. Every request the client makes spends a token, even past zero
 * (a paged read finishes), and the scheduler only starts work while a league has a whole token. Tokens refill
 * continuously at the league's budget ({@link SportsPlans#budgetPerMinute}), and a league holds at most five seconds'
 * worth, so a quiet spell can't turn into a burst. A rate-limited response pauses the league. The buckets live in
 * memory and start full: the scheduler runs on the instance holding its lease, so a restart or takeover costs at most
 * one burst.
 */
@Component
class FeedBudget {
    private static final double BURST_SECONDS = 5;

    private final SportsPlans plans;
    private final Clock clock;
    private final Map<League, Bucket> buckets = new EnumMap<>(League.class);

    FeedBudget(SportsPlans plans, Clock clock) {
        this.plans = plans;
        this.clock = clock;
    }

    private static final class Bucket {
        double tokens;
        Instant refilledAt;
        Instant pausedUntil = Instant.MIN;
    }

    synchronized void spend(League league) {
        bucket(league).tokens -= 1;
    }

    synchronized boolean available(League league) {
        Bucket bucket = bucket(league);
        return bucket.tokens >= 1 && !clock.instant().isBefore(bucket.pausedUntil);
    }

    synchronized void pause(League league, Duration duration) {
        Bucket bucket = bucket(league);
        Instant until = clock.instant().plus(duration);
        if (until.isAfter(bucket.pausedUntil)) bucket.pausedUntil = until;
    }

    private Bucket bucket(League league) {
        Instant now = clock.instant();
        double perSecond = plans.budgetPerMinute(league) / 60.0;
        double capacity = Math.max(1, perSecond * BURST_SECONDS);
        Bucket bucket = buckets.computeIfAbsent(league, ignored -> {
            Bucket fresh = new Bucket();
            fresh.tokens = capacity;
            fresh.refilledAt = now;
            return fresh;
        });
        double elapsed = Math.max(0, Duration.between(bucket.refilledAt, now).toMillis() / 1000.0);
        bucket.tokens = Math.min(capacity, bucket.tokens + elapsed * perSecond);
        bucket.refilledAt = now;
        return bucket;
    }
}
