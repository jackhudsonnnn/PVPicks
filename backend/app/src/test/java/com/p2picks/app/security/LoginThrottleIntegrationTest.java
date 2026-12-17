package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.common.Counters;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The throttle against the test database, with small limits (3 per player, 5 per address) and a fresh address per
 * test: an attempt is counted in the same atomic step that checks the limit, and settled afterwards.
 */
class LoginThrottleIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private Counters counters;

    private LoginThrottle throttle() {
        return new LoginThrottle(counters, 3, 5, 3, 5, Duration.ofMinutes(15));
    }

    /** Runs the call {@code attempts} times at once; returns how many returned true. */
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

    private static String address() {
        return "test-" + UUID.randomUUID();
    }

    private static LoginThrottle.CodeSubject player() {
        return LoginThrottle.CodeSubject.of(UUID.randomUUID());
    }

    @Test
    void simultaneousAttemptsCantAllSlipPastTheCheck() throws Exception {
        LoginThrottle throttle = throttle();
        LoginThrottle.CodeSubject subject = player();
        String address = address();
        assertThat(race(64, () -> !throttle.attemptCode(subject, address).refused()))
                .as("exactly the player's limit").isEqualTo(3);
        assertThat(race(64, () -> !throttle.attemptCode(player(), address).refused()))
                .as("then only what's left of the address's").isEqualTo(2);
    }

    @Test
    void aSpentAddressNeverStopsARealPlayerSigningIn() {
        LoginThrottle throttle = throttle();
        String address = address();
        for (int i = 0; i < 5; i++) throttle.attemptCode(LoginThrottle.CodeSubject.named("nobody-" + i), address);
        assertThat(throttle.attemptCode(LoginThrottle.CodeSubject.named("nobody-x"), address).refused())
                .as("the address backstop still refuses unknown names").isTrue();
        UUID player = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            assertThat(throttle.attemptPlayerCode(player, address).refused()).as("a real player is not refused").isFalse();
        }
        assertThat(throttle.attemptPlayerCode(player, address).refused()).as("the player's own limit holds").isTrue();
    }

    @Test
    void aRightAttemptIsTakenBack() {
        LoginThrottle throttle = throttle();
        LoginThrottle.CodeSubject subject = player();
        String address = address();
        throttle.attemptCode(subject, address);
        throttle.attemptCode(subject, address);
        throttle.succeeded(throttle.attemptCode(subject, address));
        for (int i = 0; i < 3; i++) {
            assertThat(throttle.attemptCode(subject, address).refused()).as("the player's count was cleared").isFalse();
        }
        assertThat(throttle.attemptCode(subject, address).refused()).isTrue();
        assertThat(throttle.attemptCode(player(), address).refused())
                .as("2 + 3 wrong reach the address's 5; the right one was given back").isTrue();
    }

    @Test
    void anAttemptThatWasntAGuessCostsNothing() {
        LoginThrottle throttle = throttle();
        LoginThrottle.CodeSubject subject = player();
        String address = address();
        for (int i = 0; i < 10; i++) {
            LoginThrottle.Attempt attempt = throttle.attemptCode(subject, address);
            assertThat(attempt.refused()).isFalse();
            throttle.notAGuess(attempt);
        }
        assertThat(throttle.attempt("frozen_admin", address).refused()).isFalse();
    }

    @Test
    void passwordAttemptsCountPerAccountName() {
        LoginThrottle throttle = throttle();
        String name = "admin_" + UUID.randomUUID().toString().substring(0, 8);
        String address = address();
        for (int i = 0; i < 3; i++) assertThat(throttle.attempt(name, address).refused()).isFalse();
        assertThat(throttle.attempt(" " + name.toUpperCase() + " ", address()).refused())
                .as("the name, from anywhere").isTrue();
        assertThat(throttle.attempt("someone_else", address()).refused()).isFalse();
    }
}
