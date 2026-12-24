package com.p2picks.app.security;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A deleted account's email must be gone everywhere (owner decision, 2026-12-23), so a sign-up request still filed for
 * its Google account (one made before it became an admin, or a race with an approval) is deleted with it. Runs before
 * the account's Google id is cleared.
 */
@Component
public class SignupRequestAccountCleanup {
    private final JdbcTemplate jdbc;

    SignupRequestAccountCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(UUID userId) {
        jdbc.update("""
                DELETE FROM signup_requests WHERE google_sub = (SELECT google_sub FROM users WHERE id = ?)
                """, userId);
    }
}
