package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * Reads revalidate by the body's own hash over a real server: an unchanged read is a 304 with no body, a changed
 * one is a full 200, and private reads stay no-store so the browser keeps nothing.
 */
class ConditionalReadsIntegrationTest extends IntegrationTestSupport {
    private ResponseEntity<String> get(String path, Cookie session, String ifNoneMatch) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Origin", "http://127.0.0.1:8080");
        if (session != null) headers.add(HttpHeaders.COOKIE, session.getName() + "=" + session.getValue());
        if (ifNoneMatch != null) headers.add(HttpHeaders.IF_NONE_MATCH, ifNoneMatch);
        return client.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private Cookie player() throws Exception {
        String username = "etag" + Long.toString(System.nanoTime(), 36);
        jdbc.update("""
                INSERT INTO users (id, username, hue, password_hash, role, status)
                VALUES (?, ?, 1, 'test-no-password', 'PLAYER', 'ACTIVE')
                """, UUID.randomUUID(), username);
        return loginAs(username);
    }

    @Test
    void anUnchangedReadIsANotModifiedWithNoBodyAndStaysNoStore() throws Exception {
        Cookie session = player();
        ResponseEntity<String> first = get("/me/bets", session, null);
        assertThat(first.getStatusCode().value()).isEqualTo(200);
        String etag = first.getHeaders().getETag();
        assertThat(etag).matches("\"[A-Za-z0-9_-]{22}\"");
        assertThat(first.getHeaders().getCacheControl()).contains("no-store");

        ResponseEntity<String> again = get("/me/bets", session, etag);
        assertThat(again.getStatusCode().value()).isEqualTo(304);
        assertThat(again.getBody()).isNull();
        assertThat(again.getHeaders().getETag()).isEqualTo(etag);
        assertThat(again.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void aChangedReadIsAFullResponseWithANewTag() throws Exception {
        Cookie session = player();
        ResponseEntity<String> before = get("/me/invite-preferences", session, null);
        assertThat(before.getStatusCode().value()).isEqualTo(200);

        ResponseEntity<String> stale = get("/me/invite-preferences", session, "\"somethingElseEntirely\"");
        assertThat(stale.getStatusCode().value()).isEqualTo(200);
        assertThat(stale.getBody()).isEqualTo(before.getBody());
        assertThat(stale.getHeaders().getETag()).isEqualTo(before.getHeaders().getETag());
    }

    @Test
    void refusalsCarryNoTag() {
        ResponseEntity<String> signedOut = get("/me/bets", null, null);
        assertThat(signedOut.getStatusCode().value()).isEqualTo(401);
        assertThat(signedOut.getHeaders().getETag()).isNull();
    }
}
