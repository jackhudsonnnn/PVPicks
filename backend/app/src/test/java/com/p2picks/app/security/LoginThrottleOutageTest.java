package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * The sign-in throttle while Redis fails: unreachable (a real client pointed at a port nothing listens on) or timing
 * out. It must keep counting on this server instead of failing open.
 */
class LoginThrottleOutageTest {
    private static final String ADDRESS = "198.51.100.7";
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static LettuceConnectionFactory unreachable;

    @BeforeAll
    static void connectToNothing() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        unreachable = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", port),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(1)).build());
        unreachable.afterPropertiesSet();
        unreachable.start();
    }

    @AfterAll
    static void close() {
        unreachable.destroy();
    }

    private static LoginThrottle throttle(StringRedisTemplate redis, int capacity, AtomicLong now) {
        return new LoginThrottle(redis, 10, 50, 10, 100, WINDOW, new LocalCounters(capacity, now::get), now::get);
    }

    private static LoginThrottle unreachableThrottle() {
        return throttle(new StringRedisTemplate(unreachable), LoginThrottle.LOCAL_CAPACITY, new AtomicLong());
    }

    private static LoginThrottle.CodeSubject player() {
        return LoginThrottle.CodeSubject.of(UUID.randomUUID());
    }

    @Test
    void wrongCodesStillLockAPlayerAndTheAdminCanStillSeeAndUnlockThem() {
        LoginThrottle throttle = unreachableThrottle();
        UUID player = UUID.randomUUID();
        LoginThrottle.CodeSubject subject = LoginThrottle.CodeSubject.of(player);
        for (int i = 0; i < 10; i++) assertThat(throttle.attemptCode(subject, ADDRESS).refused()).isFalse();
        assertThat(throttle.attemptCode(subject, ADDRESS).refused()).as("the 11th try is refused, right code or not")
                .isTrue();
        assertThat(throttle.attemptCode(player(), ADDRESS).refused()).as("other players aren't").isFalse();

        LoginThrottle.CodeLockouts lockouts = throttle.codeLockouts();
        assertThat(lockouts.players()).filteredOn(counter -> counter.player().equals(player)).singleElement()
                .satisfies(counter -> {
                    assertThat(counter.counter().wrongCodes()).isEqualTo(10);
                    assertThat(counter.counter().locked()).isTrue();
                    assertThat(counter.counter().resetsAt()).isNotNull();
                });
        assertThat(lockouts.address().wrongCodes()).as("refused tries aren't counted").isEqualTo(11);

        throttle.clearCodeLockout(player);
        assertThat(throttle.attemptCode(subject, ADDRESS).refused()).as("unlocked by the admin").isFalse();
    }

    @Test
    void aRightCodeClearsThePlayerAndGivesTheAddressItsCountBack() {
        LoginThrottle throttle = unreachableThrottle();
        LoginThrottle.CodeSubject subject = player();
        for (int i = 0; i < 9; i++) throttle.attemptCode(subject, ADDRESS);
        throttle.succeeded(throttle.attemptCode(subject, ADDRESS));
        for (int i = 0; i < 10; i++) assertThat(throttle.attemptCode(subject, ADDRESS).refused()).isFalse();
        assertThat(throttle.attemptCode(subject, ADDRESS).refused()).isTrue();
        assertThat(throttle.codeLockouts().address().wrongCodes()).as("9 + 10 wrong; the right one taken back")
                .isEqualTo(19);
    }

    @Test
    void aFrozenAccountsRightCodeIsNotAGuess() {
        LoginThrottle throttle = unreachableThrottle();
        LoginThrottle.CodeSubject subject = player();
        for (int i = 0; i < 20; i++) {
            LoginThrottle.Attempt attempt = throttle.attemptCode(subject, ADDRESS);
            assertThat(attempt.refused()).isFalse();
            throttle.notAGuess(attempt);
        }
        assertThat(throttle.codeLockouts().address().wrongCodes()).isZero();
    }

    @Test
    void theAddressBackstopHoldsAgainstSprayedNames() {
        LoginThrottle throttle = unreachableThrottle();
        for (int i = 0; i < 100; i++) throttle.attemptCode(LoginThrottle.CodeSubject.named("sprayed" + i), ADDRESS);
        assertThat(throttle.attemptCode(player(), ADDRESS).refused()).isTrue();
        assertThat(throttle.clearCodeLockouts()).as("every live counter cleared").isEqualTo(101);
        assertThat(throttle.attemptCode(player(), ADDRESS).refused()).isFalse();
    }

    @Test
    void wrongPasswordsStillBlockTheAccount() {
        LoginThrottle throttle = unreachableThrottle();
        for (int i = 0; i < 10; i++) assertThat(throttle.attempt("outage_admin", ADDRESS).refused()).isFalse();
        assertThat(throttle.attempt("  OUTAGE_ADMIN ", "203.0.113.9").refused()).as("the account, from anywhere")
                .isTrue();
        assertThat(throttle.attempt("someone_else", "203.0.113.9").refused()).isFalse();
    }

    @Test
    void afterARedisErrorSignInSkipsRedisForAFewSecondsInsteadOfWaitingOnIt() {
        AtomicLong now = new AtomicLong();
        Recovering redis = new Recovering();
        LoginThrottle throttle = throttle(redis, LoginThrottle.LOCAL_CAPACITY, now);
        LoginThrottle.CodeSubject subject = player();
        for (int i = 0; i < 10; i++) throttle.attemptCode(subject, ADDRESS);
        assertThat(redis.failures).as("one timed-out call, then memory only").hasValue(1);
        assertThat(throttle.attemptCode(subject, ADDRESS).refused()).isTrue();
        now.addAndGet(LoginThrottle.REDIS_RETRY.toNanos());
        assertThat(throttle.attemptCode(subject, ADDRESS).refused())
                .as("still locked: the memory count is used up before Redis is asked").isTrue();
        assertThat(throttle.attemptCode(player(), ADDRESS).refused()).isFalse();
        assertThat(redis.failures).as("tried again once the pause was over").hasValue(2);
    }

    @Test
    void redisCountsOnlyWhatTheOutageCountsLeave() {
        AtomicLong now = new AtomicLong();
        Recovering redis = new Recovering();
        LoginThrottle throttle = throttle(redis, LoginThrottle.LOCAL_CAPACITY, now);
        LoginThrottle.CodeSubject subject = player();
        assertThat(throttle.attemptCode(subject, ADDRESS).inRedis()).as("counted in memory").isFalse();
        now.addAndGet(LoginThrottle.REDIS_RETRY.toNanos());
        redis.up = true;
        assertThat(throttle.attemptCode(subject, ADDRESS).inRedis()).isTrue();
        assertThat(redis.attempts.getLast()).as("window, then the limits left for the player and the address")
                .containsExactly(Long.toString(WINDOW.toMillis()), "9", "99");
    }

    @Test
    void anAttemptThatCantBeCountedAnywhereIsRefused() {
        LoginThrottle throttle = throttle(new Recovering(), 2, new AtomicLong());
        assertThat(throttle.attemptCode(player(), ADDRESS).refused()).as("fills the table").isFalse();
        assertThat(throttle.attemptCode(player(), ADDRESS).refused()).as("no room for a new player").isTrue();
    }

    /** Redis that times out until {@code up}, then counts every attempt; it records what it was asked. */
    private static final class Recovering extends StringRedisTemplate {
        volatile boolean up;
        final AtomicInteger failures = new AtomicInteger();
        final List<List<Object>> attempts = new ArrayList<>();

        @Override
        @SuppressWarnings("unchecked")
        public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            if (!up) throw timedOut();
            attempts.add(List.of(args));
            return (T) Long.valueOf(1);
        }

        @Override
        public ValueOperations<String, String> opsForValue() {
            throw timedOut();
        }

        @Override
        public Boolean delete(String key) {
            throw timedOut();
        }

        private QueryTimeoutException timedOut() {
            failures.incrementAndGet();
            return new QueryTimeoutException("Redis command timed out");
        }
    }
}
