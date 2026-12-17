package com.p2picks.app.common;

import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * Fixed-window request limits, shared by every instance through {@link Counters} (Limits and events, item 4). Each
 * call counts one use of a bucket for a subject (an account, or an address before sign-in).
 */
@Component
public class RateLimiter {
    /** Whether the request may go ahead, and if not, how many seconds until the window resets. */
    public record Decision(boolean allowed, long retryAfterSeconds) {
        static final Decision ALLOWED = new Decision(true, 0);
    }

    private final Counters counters;

    RateLimiter(Counters counters) {
        this.counters = counters;
    }

    public Decision acquire(String bucket, String subject, int limit, Duration window) {
        Counters.Window counted = counters.hit("rate:" + bucket + ":" + subject, window);
        if (counted.count() <= limit) return Decision.ALLOWED;
        long remainingMs = Math.max(Duration.between(Instant.now(), counted.expiresAt()).toMillis(), 0);
        return new Decision(false, Math.max(1, (remainingMs + 999) / 1000));
    }
}
