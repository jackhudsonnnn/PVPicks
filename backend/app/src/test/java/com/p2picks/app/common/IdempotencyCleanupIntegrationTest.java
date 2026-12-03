package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Retry records past their retention go; recent ones stay. */
class IdempotencyCleanupIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private IdempotencyCleanup cleanup;

    private void record(UUID user, String age) {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        jdbc.update("""
                INSERT INTO http_idempotency (user_id, key_digest, request_digest, operation, response_status, created_at)
                VALUES (?, ?, ?, 'test.v1', 204, now() - ?::interval)
                """, user, key, key, age);
    }

    @Test
    void deletesRecordsOlderThanTheRetentionOnly() {
        UUID user = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, password_hash, role, status)
                VALUES (?, ?, 1, '!code-only', 'PLAYER', 'ACTIVE')
                """, user, "idem" + UUID.randomUUID().toString().substring(0, 8));
        record(user, "8 days");
        record(user, "9 days");
        record(user, "1 day");
        record(user, "1 minute");
        assertThat(cleanup.deleteOlderThan(Duration.ofDays(7))).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM http_idempotency WHERE user_id = ?", Integer.class, user))
                .isEqualTo(2);
    }
}
