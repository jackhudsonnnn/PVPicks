package com.p2picks.app.security;

import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** Starts a session for a test account directly, as Google sign-in or the dev picker would after their own checks. */
public final class TestSessions {
    private TestSessions() {}

    /** A session token for an active account; it doesn't end the account's other sessions. */
    public static String token(ApplicationContext context, UUID accountId) {
        String token = context.getBean(Sessions.class).signInAs(accountId, null);
        if (token == null) throw new IllegalArgumentException("No active account " + accountId);
        return token;
    }
}
