package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

/**
 * The request body cap against the running server (real Tomcat, so declared lengths and chunked bodies behave as
 * they do behind Caddy). The sign-in code endpoint is the target because anyone can reach it signed out.
 */
class RequestBodyLimitIntegrationTest extends IntegrationTestSupport {
    private static final String ORIGIN = "http://127.0.0.1:8080";
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Value("${pvpicks.request-body-limit}")
    private DataSize limit;

    @Test
    void aDeclaredBodyOverTheLimitIsRefusedBeforeAnyOtherCheck() throws Exception {
        HttpResponse<String> refused = post(BodyPublishers.ofByteArray(filler(limit.toBytes() + 1)));
        assertThat(refused.statusCode()).isEqualTo(413);
        assertThat(json.readTree(refused.body()).path("code").asText()).isEqualTo("payload_too_large");
        assertThat(refused.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");

        assertThat(post(BodyPublishers.ofByteArray(filler(limit.toBytes()))).statusCode())
                .as("a body of exactly the limit goes on (to the CSRF check, which refuses it)").isEqualTo(403);
    }

    @Test
    void aChunkedBodyOverTheLimitIsRefused() throws Exception {
        byte[] body = filler(limit.toBytes() + 1);
        HttpResponse<String> refused = post(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)));
        assertThat(refused.statusCode()).isEqualTo(413);
        assertThat(json.readTree(refused.body()).path("code").asText()).isEqualTo("payload_too_large");
    }

    @Test
    void aBodyThatDeclaresNoLengthAndIsNotChunkedIsCappedToo() throws Exception {
        // How an HTTP/2 body arrives: no Content-Length and no Transfer-Encoding. The test server speaks only HTTP/1.1,
        // so the filter is called directly.
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/code") {
            @Override
            public int getContentLength() {
                return -1;
            }

            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(filler(limit.toBytes() + 1));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new RequestBodyLimit(limit).doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).as("nothing after the filter saw the request").isNull();
    }

    @Test
    void aChunkedBodyWithinTheLimitStillReachesTheEndpoint() throws Exception {
        HttpResponse<String> csrf = http.send(HttpRequest.newBuilder(uri("/auth/csrf")).GET().build(),
                BodyHandlers.ofString());
        String cookie = csrf.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("XSRF-TOKEN=")).findFirst().orElseThrow().split(";", 2)[0];
        String token = json.readTree(csrf.body()).path("token").asText();
        byte[] body = ("{\"player\":\"" + UUID.randomUUID() + "\",\"code\":\"ABCD\"}").getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> answered = http.send(HttpRequest.newBuilder(uri("/auth/code"))
                .header("Content-Type", "application/json").header("Origin", ORIGIN)
                .header("Cookie", cookie).header("X-CSRF-TOKEN", token)
                .POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build(),
                BodyHandlers.ofString());
        assertThat(answered.statusCode()).as("the replayed body was parsed: a wrong code, not a bad request")
                .isEqualTo(401);
        assertThat(json.readTree(answered.body()).path("code").asText()).isEqualTo("invalid_code");
    }

    private HttpResponse<String> post(BodyPublisher body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri("/auth/code"))
                .header("Content-Type", "application/json").header("Origin", ORIGIN).POST(body).build(),
                BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + serverPort + path);
    }

    private static byte[] filler(long size) {
        byte[] bytes = new byte[Math.toIntExact(size)];
        Arrays.fill(bytes, (byte) ' ');
        return bytes;
    }
}
