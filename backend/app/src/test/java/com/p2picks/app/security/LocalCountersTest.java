package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** The outage counters on a hand-moved clock (negative, as {@link System#nanoTime} may be). */
class LocalCountersTest {
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private final AtomicLong now = new AtomicLong(-5_000_000_000L);

    @Test
    void countsBothKeysAndRefusesAtEitherLimitWithoutCounting() {
        LocalCounters counters = new LocalCounters(10, now::get);
        for (int i = 0; i < 3; i++) assertThat(counters.tryCount("s", 3, "a", 5, WINDOW)).isTrue();
        assertThat(counters.tryCount("s", 3, "a", 5, WINDOW)).as("the subject is at its limit").isFalse();
        assertThat(counters.count("s")).isEqualTo(3);
        assertThat(counters.count("a")).as("a refused attempt counts nowhere").isEqualTo(3);
        assertThat(counters.tryCount("t", 3, "a", 5, WINDOW)).isTrue();
        assertThat(counters.tryCount("u", 3, "a", 5, WINDOW)).isTrue();
        assertThat(counters.tryCount("v", 3, "a", 5, WINDOW)).as("the address is at its limit").isFalse();
        assertThat(counters.count("v")).isZero();
    }

    @Test
    void aWindowStartsWithItsFirstCountAndEndsOnTime() {
        LocalCounters counters = new LocalCounters(10, now::get);
        counters.tryCount("s", 10, "a", 10, WINDOW);
        now.addAndGet(WINDOW.toNanos() - 1);
        counters.tryCount("s", 10, "a", 10, WINDOW);
        assertThat(counters.count("s")).as("later counts don't extend the window").isEqualTo(2);
        now.addAndGet(1);
        assertThat(counters.count("s")).isZero();
        assertThat(counters.count("a")).isZero();
        counters.tryCount("s", 10, "a", 10, WINDOW);
        assertThat(counters.count("s")).as("a fresh window").isEqualTo(1);
    }

    @Test
    void aRefundTakesOneBackAndNeverGoesBelowZero() {
        LocalCounters counters = new LocalCounters(10, now::get);
        counters.tryCount("s", 10, "a", 10, WINDOW);
        counters.tryCount("s", 10, "a", 10, WINDOW);
        counters.refund("s");
        assertThat(counters.count("s")).isEqualTo(1);
        counters.refund("s");
        counters.refund("s");
        assertThat(counters.count("s")).isZero();
        counters.refund("missing");
        assertThat(counters.count("missing")).isZero();
        assertThat(counters.count("a")).isEqualTo(2);
    }

    @Test
    void anAttemptThatNeedsANewWindowIsRefusedWhileTheTableIsFull() {
        LocalCounters counters = new LocalCounters(3, now::get);
        assertThat(counters.tryCount("s1", 10, "a", 10, WINDOW)).isTrue();
        assertThat(counters.tryCount("s2", 10, "a", 10, WINDOW)).isTrue();
        assertThat(counters.tryCount("s3", 10, "a", 10, WINDOW)).as("no room: refused, not let through uncounted")
                .isFalse();
        assertThat(counters.tryCount("s1", 10, "a", 10, WINDOW)).as("keys with a window still count").isTrue();
        now.addAndGet(WINDOW.toNanos());
        assertThat(counters.tryCount("s3", 10, "a", 10, WINDOW)).as("ended windows are swept to make room").isTrue();
    }

    @Test
    void listsAndClearsByPrefix() {
        LocalCounters counters = new LocalCounters(10, now::get);
        counters.tryCount("code:player:1", 10, "code:address:x", 10, WINDOW);
        counters.tryCount("code:player:1", 10, "code:address:x", 10, WINDOW);
        counters.tryCount("account:y", 10, "address:z", 10, WINDOW);
        Map<String, LocalCounters.Live> live = counters.liveWindows("code:");
        assertThat(live).containsOnlyKeys("code:player:1", "code:address:x");
        assertThat(live.get("code:player:1")).isEqualTo(new LocalCounters.Live(2, WINDOW));
        assertThat(counters.removeAll("code:")).isEqualTo(2);
        assertThat(counters.count("code:player:1")).isZero();
        assertThat(counters.count("account:y")).as("other prefixes stay").isEqualTo(1);
        counters.remove("account:y");
        assertThat(counters.count("account:y")).isZero();
    }

    @Test
    void simultaneousAttemptsCantAllPassTheCheck() throws Exception {
        LocalCounters counters = new LocalCounters(100, System::nanoTime);
        assertThat(race(64, () -> counters.tryCount("s", 10, "a", 100, WINDOW))).isEqualTo(10);
    }

    /** Runs {@code attempts} copies of the call at once; returns how many answered true. */
    static int race(int attempts, Callable<Boolean> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            int passed = 0;
            for (Future<Boolean> result : results) if (result.get(10, TimeUnit.SECONDS)) passed++;
            return passed;
        } finally {
            pool.shutdownNow();
        }
    }
}
