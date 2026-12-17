package com.p2picks.app.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Production's transport rules: its one HTTPS origin and Secure cookies; dev keeps HTTP loopback. */
class TransportSecurityTest {
    @Test
    void productionRequiresTheHttpsOriginPlayersUse() {
        new OriginFilter("https://p2picks.example.com", true);
        assertThatThrownBy(() -> new OriginFilter("http://p2picks.example.com", true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OriginFilter("https://p2picks.example.com/path", true))
                .isInstanceOf(IllegalArgumentException.class);
        new OriginFilter("http://127.0.0.1:5173", false);
        assertThatThrownBy(() -> new OriginFilter("https://p2picks.example.com", false))
                .as("dev stays on loopback").isInstanceOf(IllegalArgumentException.class);
    }

    private static int post(OriginFilter filter, String origin) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/logout");
        if (origin != null) request.addHeader("Origin", origin);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    private static int get(OriginFilter filter, String origin, boolean websocket) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", websocket ? "/ws" : "/tables");
        if (origin != null) request.addHeader("Origin", origin);
        if (websocket) request.addHeader("Upgrade", "websocket");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void webSocketHandshakesNeedTheOriginToo() throws Exception {
        OriginFilter production = new OriginFilter("https://p2picks.com", true);
        assertThat(get(production, "https://p2picks.com", true)).isEqualTo(200);
        assertThat(get(production, "https://evil.example.com", true)).isEqualTo(403);
        assertThat(get(production, "https://evil.example yes", true)).as("malformed, refused before Spring parses it")
                .isEqualTo(403);
        assertThat(get(production, null, true)).isEqualTo(403);
        assertThat(get(production, "https://evil.example.com", false)).as("plain reads are unaffected").isEqualTo(200);
    }

    @Test
    void devAcceptsBothLoopbackNamesOnItsPortAndProductionOnlyItsOrigin() throws Exception {
        OriginFilter dev = new OriginFilter("http://127.0.0.1:5173", false);
        assertThat(post(dev, "http://127.0.0.1:5173")).isEqualTo(200);
        assertThat(post(dev, "http://localhost:5173")).as("Vite prints this one").isEqualTo(200);
        assertThat(post(dev, "http://localhost:5174")).isEqualTo(403);
        assertThat(post(dev, "https://evil.example.com")).isEqualTo(403);
        assertThat(post(dev, null)).isEqualTo(403);
        OriginFilter production = new OriginFilter("https://p2picks.com", true);
        assertThat(post(production, "https://p2picks.com")).isEqualTo(200);
        assertThat(post(production, "http://localhost:5173")).isEqualTo(403);
    }

    @Test
    void cookiesAreSecureOnlyWhenConfigured() {
        assertThat(new SessionCookies(true).session("token", Duration.ofHours(8)))
                .contains("Secure", "HttpOnly", "SameSite=Strict");
        assertThat(new SessionCookies(false).session("token", Duration.ofHours(8))).doesNotContain("Secure");
        assertThat(new SessionCookies(true).cleared()).contains("Max-Age=0", "Secure");
    }
}
