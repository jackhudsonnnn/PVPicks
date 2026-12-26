package com.p2picks.app.betbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the bet box does with a provider's reply, against a local server. */
class OpenRouterModelsTest {
    private HttpServer server;
    private OpenRouterModels models;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        models = new OpenRouterModels("key", "http://127.0.0.1:" + server.getAddress().getPort(), "jev", "words", "",
                new ObjectMapper());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private Map<String, BetBoxModels.Answer> ask() throws BetBoxModels.Unavailable {
        return models.decide("state", Map.of("mode", new BetBoxModels.Question("choice", null, Map.of("a", "A"))));
    }

    private void answer(int status, String body) {
        server.createContext("/decisions", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    @Test
    void readsAnAnswer() throws Exception {
        answer(200, "{\"answers\":{\"mode\":{\"choice\":\"a\",\"confidence\":0.9}}}");
        assertThat(ask().get("mode").choice()).isEqualTo("a");
    }

    @Test
    void aFailedOrEmptyAnswerIsUnavailable() {
        answer(503, "busy");
        assertThatThrownBy(this::ask).isInstanceOf(BetBoxModels.Unavailable.class).hasMessageContaining("503");
        server.removeContext("/decisions");
        answer(200, "");
        assertThatThrownBy(this::ask).isInstanceOf(BetBoxModels.Unavailable.class).hasMessageContaining("unusably");
    }

    @Test
    void stopsReadingAReplyPastTheLimit() throws Exception {
        long offered = 64L * 1024 * 1024;
        CompletableFuture<Long> sent = new CompletableFuture<>();
        server.createContext("/decisions", exchange -> {
            long written = 0;
            try (OutputStream out = exchange.getResponseBody()) {
                exchange.sendResponseHeaders(200, 0);
                byte[] chunk = new byte[64 * 1024];
                while (written < offered) {
                    out.write(chunk);
                    written += chunk.length;
                }
            } catch (IOException hungUp) {
                // The client stopped listening, as it should.
            } finally {
                sent.complete(written);
            }
        });
        assertThatThrownBy(this::ask).isInstanceOf(BetBoxModels.Unavailable.class).hasMessageContaining("unusably");
        assertThat(sent.get(10, TimeUnit.SECONDS)).as("bytes sent before the client hung up").isLessThan(offered / 2);
    }
}
