package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.common.AppMode;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Known-device cookies, and the rule that only dev and LAN take sign-in codes. */
class KnownDevicesTest {
    private static final String SECRET = Base64.getEncoder().encodeToString(new byte[32]);
    private static final Instant NOW = Instant.parse("2026-12-02T20:00:00Z");

    private static KnownDevices devices(String secret, Instant now) {
        return devices(secret, now, "code rotated 1");
    }

    private static KnownDevices devices(String secret, Instant now, String credential) {
        return new KnownDevices(secret, true, Clock.fixed(now, ZoneOffset.UTC), account -> credential);
    }

    private static MockHttpServletRequest carrying(String setCookie) {
        String name = setCookie.substring(0, setCookie.indexOf('='));
        String value = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
        // Secure (as in production and on the LAN), so host-only: __Host-known_device.
        assertThat(name).isEqualTo("__Host-" + KnownDevices.COOKIE);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(name, value));
        return request;
    }

    @Test
    void aCookieNamesOneAccountsDeviceUntilItExpires() {
        UUID account = UUID.randomUUID();
        String setCookie = devices(SECRET, NOW).issue(account);
        assertThat(setCookie).contains("HttpOnly", "Secure", "SameSite=Strict", "Max-Age=7776000");
        MockHttpServletRequest request = carrying(setCookie);
        assertThat(devices(SECRET, NOW).device(request, account)).isPresent();
        assertThat(devices(SECRET, NOW).device(request, UUID.randomUUID())).as("another account's").isEmpty();
        assertThat(devices(SECRET, NOW.plus(KnownDevices.LIFETIME).plusSeconds(1)).device(request, account))
                .as("expired").isEmpty();
        String otherSecret = Base64.getEncoder().encodeToString(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13,
                14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32});
        assertThat(devices(otherSecret, NOW).device(request, account)).as("signed with another key").isEmpty();
        assertThat(devices(SECRET, NOW).device(new MockHttpServletRequest(), account)).isEmpty();
    }

    @Test
    void aNewCodeOrPasswordVoidsEveryEarlierCookie() {
        UUID account = UUID.randomUUID();
        MockHttpServletRequest request = carrying(devices(SECRET, NOW, "code rotated 1").issue(account));
        assertThat(devices(SECRET, NOW, "code rotated 1").device(request, account)).isPresent();
        assertThat(devices(SECRET, NOW, "code rotated 2").device(request, account)).isEmpty();
    }

    @Test
    void eachSignInGetsItsOwnDevice() {
        UUID account = UUID.randomUUID();
        KnownDevices devices = devices(SECRET, NOW);
        assertThat(devices.device(carrying(devices.issue(account)), account))
                .isNotEqualTo(devices.device(carrying(devices.issue(account)), account));
    }

    @Test
    void onlyDevAndLanTakeSignInCodes() throws Exception {
        assertThat(SessionSecurity.codeSignIn(AppMode.DEV)).isTrue();
        assertThat(SessionSecurity.codeSignIn(AppMode.LAN)).isTrue();
        assertThat(SessionSecurity.codeSignIn(AppMode.PROD)).as("never on the internet-facing host").isFalse();
        AuthenticationController production =
                new AuthenticationController(null, null, null, null, null, null, AppMode.PROD, null);
        var answer = production.code(new ObjectMapper().readTree("{\"username\":\"anyone\",\"code\":\"ABCD\"}"),
                new MockHttpServletRequest(), new MockHttpServletResponse());
        assertThat(answer.getStatusCode().value()).isEqualTo(404);
    }
}
