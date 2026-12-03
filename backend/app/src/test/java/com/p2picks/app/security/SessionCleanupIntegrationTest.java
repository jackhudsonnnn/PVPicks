package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Sessions that ended long ago go, except each account's newest (the admin audit's "last sign-in"). */
class SessionCleanupIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private SessionCleanup cleanup;

    private UUID session(UUID user, String createdAgo, boolean revoked) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO auth_sessions (id, user_id, created_at, expires_at, revoked_at)
                VALUES (?, ?, now() - ?::interval, now() - ?::interval + interval '8 hours',
                        CASE WHEN ? THEN now() - ?::interval + interval '1 hour' END)
                """, id, user, createdAgo, createdAgo, revoked, createdAgo);
        return id;
    }

    private UUID user() {
        UUID user = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, username, hue, password_hash, role, status)
                VALUES (?, ?, 1, '!code-only', 'PLAYER', 'ACTIVE')
                """, user, "sess" + UUID.randomUUID().toString().substring(0, 8));
        return user;
    }

    private boolean exists(UUID session) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM auth_sessions WHERE id = ?)",
                Boolean.class, session));
    }

    @Test
    void deletesLongEndedSessionsButKeepsEachAccountsNewest() {
        UUID active = user();
        UUID oldest = session(active, "60 days", false);
        UUID revoked = session(active, "45 days", true);
        UUID recent = session(active, "10 days", false);
        UUID current = session(active, "1 hour", false);
        UUID dormant = user();
        UUID lastSignIn = session(dormant, "90 days", false);

        assertThat(cleanup.deleteEndedBefore(Duration.ofDays(30))).isGreaterThanOrEqualTo(2);
        assertThat(exists(oldest)).isFalse();
        assertThat(exists(revoked)).isFalse();
        assertThat(exists(recent)).as("ended within the retention").isTrue();
        assertThat(exists(current)).isTrue();
        assertThat(exists(lastSignIn)).as("an account's newest stays, however old").isTrue();
    }
}
