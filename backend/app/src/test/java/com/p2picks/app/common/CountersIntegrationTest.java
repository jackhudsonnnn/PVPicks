package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.p2picks.app.IntegrationTestSupport;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class CountersIntegrationTest extends IntegrationTestSupport {
    private static final Duration WINDOW = Duration.ofMinutes(15);

    @Autowired
    private Counters counters;

    @Test
    void aRefusedAttemptWritesNothing() {
        String prefix = "test:" + UUID.randomUUID() + ":";
        String address = prefix + "address";
        assertThat(counters.tryHit(address, 2, prefix + "a", 10, WINDOW)).isTrue();
        assertThat(counters.tryHit(address, 2, prefix + "b", 10, WINDOW)).isTrue();

        // The address is spent: a new name is refused without a row of its own, and the address doesn't move.
        assertThat(counters.tryHit(address, 2, prefix + "c", 10, WINDOW)).isFalse();
        assertThat(counters.tryHit(prefix + "d", 10, address, 2, WINDOW)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM counters WHERE key IN (?, ?)", Integer.class,
                prefix + "c", prefix + "d")).isZero();
        assertThat(counters.live(prefix)).containsOnlyKeys(address, prefix + "a", prefix + "b");
        assertThat(counters.live(prefix).get(address).count()).isEqualTo(2);

        counters.refund(address);
        assertThat(counters.tryHit(address, 2, prefix + "c", 10, WINDOW)).isTrue();
        assertThat(counters.clearPrefix(prefix)).isEqualTo(4);
        assertThat(counters.live(prefix)).isEmpty();
    }

    @Test
    void anExpiredWindowStartsAgainAndIsCleanedUp() {
        String key = "test:" + UUID.randomUUID();
        assertThat(counters.hit(key, WINDOW).count()).isEqualTo(1);
        assertThat(counters.hit(key, WINDOW).count()).isEqualTo(2);
        jdbc.update("UPDATE counters SET expires_at = now() - interval '1 second' WHERE key = ?", key);
        assertThat(counters.hit(key, WINDOW).count()).isEqualTo(1);

        jdbc.update("UPDATE counters SET expires_at = now() - interval '1 second' WHERE key = ?", key);
        counters.deleteExpired();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM counters WHERE key = ?", Integer.class, key)).isZero();
    }

    @Test
    void countersRefuseToJoinACallersTransaction() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(
                status -> counters.hit("test:" + UUID.randomUUID(), WINDOW)))
                .isInstanceOf(IllegalStateException.class);
    }
}
