package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.common.AppMode;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class SessionCookiesTest {
    /** Behind HTTPS, cookies carry the __Host- prefix, so a sibling subdomain can't plant one (login CSRF). */
    @Test
    void secureCookiesAreHostOnly() {
        String cookie = new SessionCookies(true).session("token", Duration.ofDays(30));
        assertThat(cookie).startsWith("__Host-session=token").contains("Path=/").contains("Secure")
                .doesNotContain("Domain");
        assertThat(new SessionCookies(true).name("google_request")).isEqualTo("__Host-google_request");
        assertThat(new SessionCookies(false).name("session")).isEqualTo("session");
    }

    /** Production admins sign in with Google only; passwords and codes are for dev and the LAN. */
    @Test
    void onlyDevAndLanTakePasswordsOrCodes() {
        assertThat(SessionSecurity.passwordSignIn(AppMode.PROD)).isFalse();
        assertThat(SessionSecurity.codeSignIn(AppMode.PROD)).isFalse();
        assertThat(SessionSecurity.passwordSignIn(AppMode.LAN)).isTrue();
        assertThat(SessionSecurity.passwordSignIn(AppMode.DEV)).isTrue();
    }
}
