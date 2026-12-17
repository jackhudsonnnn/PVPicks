package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class JwtCookieFilterTest {
    /**
     * Reads trust the filter to have checked the session, so a path that skips it must serve nothing private. Adding
     * one here is a review step, not a formality: check that the new path reads no player's data.
     */
    @Test
    void onlyTheWaysInHealthConfigAndDevEndpointsSkipTheSessionCheck() {
        // Google's pending sign-up reads only what its own signed cookie carries (GoogleSignUpController).
        assertThat(JwtCookieFilter.SESSION_FREE).isEqualTo(Set.of("/auth/login", "/auth/code", "/auth/csrf",
                "/actuator/health", "/config", "/auth/google/pending", "/auth/google/sign-up"));
        assertThat(JwtCookieFilter.SESSION_FREE_PREFIXES).isEqualTo(Set.of("/dev/", "/auth/oauth2/"));
        assertThat(JwtCookieFilter.sessionFree("/dev/demo/sign-in")).isTrue();
        assertThat(JwtCookieFilter.sessionFree("/auth/oauth2/callback/google")).isTrue();
        assertThat(JwtCookieFilter.sessionFree("/auth/google")).isFalse();
        assertThat(JwtCookieFilter.sessionFree("/me")).isFalse();
        assertThat(JwtCookieFilter.sessionFree("/configs")).isFalse();
    }
}
