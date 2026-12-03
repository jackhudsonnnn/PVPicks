package com.p2picks.app.common;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-window request limits in Redis, shared by every instance (Kafka & Redis, item 4). Each call counts one use of
 * a bucket for a subject (an account, or an address before sign-in).
 *
 * <p>Redis is disposable (ADR 0003), but the limits don't vanish with it: while Redis fails, each instance counts in
 * its own memory with the same rules, so limits loosen by the number of instances instead of disappearing. After a
 * Redis error, calls skip Redis for {@link #REDIS_RETRY}, so an outage doesn't add a command timeout to every request.
 * The memory table is bounded; if it ever fills with live windows, new subjects are let through (these limits guard
 * load, not credentials; the sign-in throttle fails closed instead).
 */
@Component
public class RateLimiter {
    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    /** Counts the use and starts the window on the first one; returns the count and the window's remaining ms. */
    private static final RedisScript<List> COUNT = RedisScript.of("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return {n, redis.call('PTTL', KEYS[1])}
            """, List.class);
    /** After a Redis error, how long to count in memory without trying Redis. */
    static final Duration REDIS_RETRY = Duration.ofSeconds(5);
    /** Windows kept in memory at most while Redis is down. */
    static final int LOCAL_CAPACITY = 100_000;
    private static final long SWEEP_EVERY = Duration.ofSeconds(1).toNanos();

    /** Whether the request may go ahead, and if not, how many seconds until the window resets. */
    public record Decision(boolean allowed, long retryAfterSeconds) {
        static final Decision ALLOWED = new Decision(true, 0);
    }

    private record Window(int count, long endsAt) {}

    private final StringRedisTemplate redis;
    private final LongSupplier nanos;
    private final Map<String, Window> local = new ConcurrentHashMap<>();
    private volatile long redisDownUntil;
    private volatile long lastSweep;

    @Autowired
    RateLimiter(StringRedisTemplate redis) {
        this(redis, System::nanoTime);
    }

    RateLimiter(StringRedisTemplate redis, LongSupplier nanos) {
        this.redis = redis;
        this.nanos = nanos;
        this.redisDownUntil = nanos.getAsLong();
        this.lastSweep = redisDownUntil - SWEEP_EVERY;
    }

    public Decision acquire(String bucket, String subject, int limit, Duration window) {
        String key = "rate:" + bucket + ":" + subject;
        if (redisDownUntil - nanos.getAsLong() <= 0) {
            try {
                List<?> result = redis.execute(COUNT, List.of(key), Long.toString(window.toMillis()));
                long count = ((Number) result.get(0)).longValue();
                if (count <= limit) return Decision.ALLOWED;
                long remaining = Math.max(((Number) result.get(1)).longValue(), 0);
                return new Decision(false, Math.max(1, (remaining + 999) / 1000));
            } catch (RuntimeException exception) {
                redisDownUntil = nanos.getAsLong() + REDIS_RETRY.toNanos();
                log.warn("Rate limiter: Redis failed; counting on this server for the next {}s: {}",
                        REDIS_RETRY.toSeconds(), exception.getMessage());
            }
        }
        return acquireLocally(key, limit, window);
    }

    private Decision acquireLocally(String key, int limit, Duration window) {
        long now = nanos.getAsLong();
        if (!local.containsKey(key) && local.size() >= LOCAL_CAPACITY) {
            long last = lastSweep;
            if (now - last >= SWEEP_EVERY) {
                lastSweep = now;
                local.values().removeIf(entry -> entry.endsAt() - now <= 0);
            }
            if (local.size() >= LOCAL_CAPACITY) return Decision.ALLOWED;
        }
        Window counted = local.compute(key, (k, current) -> current == null || current.endsAt() - now <= 0
                ? new Window(1, now + window.toNanos()) : new Window(current.count() + 1, current.endsAt()));
        if (counted.count() <= limit) return Decision.ALLOWED;
        long remainingNanos = Math.max(counted.endsAt() - now, 0);
        return new Decision(false, Math.max(1, (remainingNanos + 999_999_999) / 1_000_000_000));
    }
}
