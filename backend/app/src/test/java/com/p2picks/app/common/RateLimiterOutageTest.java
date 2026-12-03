package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** The request limiter while Redis times out: it keeps limiting from memory instead of letting everything through. */
class RateLimiterOutageTest {
    /** Redis that times out on every call, counting how often it's asked. */
    private static final class TimingOut extends StringRedisTemplate {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            calls.incrementAndGet();
            throw new QueryTimeoutException("Redis command timed out");
        }
    }

    @Test
    void limitsStillHoldFromMemoryAndRedisIsntAskedEveryTime() {
        AtomicLong now = new AtomicLong();
        TimingOut redis = new TimingOut();
        RateLimiter limiter = new RateLimiter(redis, now::get);
        Duration minute = Duration.ofMinutes(1);
        for (int i = 0; i < 3; i++) assertThat(limiter.acquire("chat", "user:a", 3, minute).allowed()).isTrue();
        RateLimiter.Decision refused = limiter.acquire("chat", "user:a", 3, minute);
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isEqualTo(60);
        assertThat(limiter.acquire("chat", "user:b", 3, minute).allowed()).as("per subject").isTrue();
        assertThat(redis.calls).as("one timed-out call, then memory for a few seconds").hasValue(1);

        now.addAndGet(RateLimiter.REDIS_RETRY.toNanos());
        assertThat(limiter.acquire("chat", "user:a", 3, minute).allowed()).as("still this window").isFalse();
        assertThat(redis.calls).as("tried Redis again once the pause was over").hasValue(2);
        now.addAndGet(minute.toNanos());
        assertThat(limiter.acquire("chat", "user:a", 3, minute).allowed()).as("a new window").isTrue();
    }
}
