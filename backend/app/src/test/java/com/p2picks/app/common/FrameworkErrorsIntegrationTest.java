package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Spring's own request errors over a real server (MockMvc never runs the servlet's error dispatch): a signed-in
 * player gets the real status and the API's error body, never the 401 that reads as a signed-out session.
 */
class FrameworkErrorsIntegrationTest extends IntegrationTestSupport {
    private ResponseEntity<String> send(HttpMethod method, String path, Cookie session, Csrf csrf, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Origin", "http://127.0.0.1:8080");
        StringBuilder cookies = new StringBuilder();
        if (session != null) cookies.append(session.getName()).append('=').append(session.getValue());
        if (csrf != null) {
            if (!cookies.isEmpty()) cookies.append("; ");
            cookies.append(csrf.cookie().getName()).append('=').append(csrf.cookie().getValue());
            headers.add("X-CSRF-TOKEN", csrf.token());
            headers.add("Idempotency-Key", UUID.randomUUID().toString());
        }
        if (!cookies.isEmpty()) headers.add(HttpHeaders.COOKIE, cookies.toString());
        if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
        return client.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private void assertError(ResponseEntity<String> response, int status, String code) throws Exception {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(status);
        JsonNode body = json.readTree(response.getBody());
        assertThat(OpenApiSchemas.load("Error").validate(body)).isEmpty();
        assertThat(body.path("code").asText()).isEqualTo(code);
    }

    @Test
    void aSignedInPlayersBadRequestsKeepTheirStatus() throws Exception {
        String username = "fwerr" + Long.toString(System.nanoTime(), 36);
        jdbc.update("""
                INSERT INTO users (id, username, hue, password_hash, role, status)
                VALUES (?, ?, 1, ?, 'PLAYER', 'ACTIVE')
                """, UUID.randomUUID(), username, passwords.encode("a secure test password"));
        Cookie session = loginAs(username);
        Csrf csrf = csrf();

        assertError(send(HttpMethod.GET, "/bets/not-a-uuid", session, null, null), 400, "bad_request");
        assertError(send(HttpMethod.GET, "/tables/" + UUID.randomUUID() + "/members", session, null, null), 400,
                "bad_request");
        assertError(send(HttpMethod.POST, "/feedback", session, csrf, "{not json"), 400, "bad_request");
        assertError(send(HttpMethod.GET, "/no-such-endpoint", session, null, null), 404, "not_found");
        ResponseEntity<String> wrongMethod = send(HttpMethod.DELETE, "/modes", session, csrf, null);
        assertError(wrongMethod, 405, "method_not_allowed");
        assertThat(wrongMethod.getHeaders().getAllow()).contains(HttpMethod.GET);
        assertThat(send(HttpMethod.GET, "/me", session, null, null).getStatusCode().value())
                .as("still signed in").isEqualTo(200);
    }

    @Test
    void signedOutRequestsStillGetTheSessionError() throws Exception {
        assertError(send(HttpMethod.GET, "/no-such-endpoint", null, null, null), 401, "unauthorized");
        assertError(send(HttpMethod.GET, "/bets/not-a-uuid", null, null, null), 401, "unauthorized");
        assertError(send(HttpMethod.GET, "/error", null, null, null), 401, "unauthorized");
    }
}
