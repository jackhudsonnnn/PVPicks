package com.p2picks.app.sports;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The BallDontLie HTTP core (ADR 0004; https://docs.balldontlie.io, https://nfl.balldontlie.io), shared by one small
 * class per dataset ({@code BallDontLie*}), which own the endpoint, the query and the parsing. Requests carry the API
 * key from {@code PVPICKS_BALLDONTLIE_API_KEY}; without a key every read fails as unavailable. Every request spends
 * one token of the league's {@link FeedBudget}, every response is passed to the {@link FeedRecorder}, and every failure becomes a {@link FeedUnavailable}: a 429 is rate limited, a
 * 401 or 403 means the plan lacks the endpoint.
 */
@Component
class BallDontLieClient {
    /** The most pages one call follows, so a runaway cursor can't spend the request budget. */
    static final int MAX_PAGES = 5;

    /**
     * The most of one response the client reads: about nine times the largest real one (a page of stat lines or
     * props is around 1 MB), so a faulty or hostile provider can't fill the backend's memory.
     */
    static final int MAX_RESPONSE_BYTES = 10 * 1024 * 1024;

    private final String apiKey;
    private final String baseUrl;
    private final ObjectMapper json;
    private final RestClient http;
    private final FeedRecorder recorder;
    private final FeedBudget budget;

    BallDontLieClient(@Value("${pvpicks.sports.balldontlie.api-key:}") String apiKey,
            @Value("${pvpicks.sports.balldontlie.base-url:https://api.balldontlie.io}") String baseUrl,
            ObjectMapper json, FeedRecorder recorder, FeedBudget budget) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl;
        this.json = json;
        this.recorder = recorder;
        this.budget = budget;
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requests.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(requests).build();
    }

    boolean configured() {
        return !apiKey.isEmpty();
    }

    /** One page of a response; {@code nextCursor} is null after the last page or when the endpoint doesn't page. */
    record Page(JsonNode body, String nextCursor) {
        JsonNode data() {
            return body.path("data");
        }
    }

    /**
     * One request. {@code endpoint} names the dataset in recordings (for example {@code games}); {@code query} adds
     * the parameters; {@code cursor}, when not null, asks for a later page.
     */
    Page page(League league, String endpoint, String path, Consumer<UriComponentsBuilder> query, String cursor)
            throws FeedUnavailable {
        if (!configured()) throw new FeedUnavailable("No BallDontLie API key is configured", false, null);
        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(baseUrl).path(path);
        query.accept(uri);
        if (cursor != null) uri.queryParam("cursor", cursor);
        JsonNode body = get(league, endpoint, uri);
        JsonNode next = body.path("meta").path("next_cursor");
        return new Page(body, next.isMissingNode() || next.isNull() ? null : next.asText());
    }

    /** Every page, following the cursor up to {@link #MAX_PAGES} requests; the rows of all pages in order. */
    List<JsonNode> rows(League league, String endpoint, String path, Consumer<UriComponentsBuilder> query)
            throws FeedUnavailable {
        List<JsonNode> rows = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < MAX_PAGES; page++) {
            Page response = page(league, endpoint, path, query, cursor);
            response.data().forEach(rows::add);
            if (response.nextCursor() == null) break;
            cursor = response.nextCursor();
        }
        return rows;
    }

    private JsonNode get(League league, String endpoint, UriComponentsBuilder uri) throws FeedUnavailable {
        var target = uri.encode().build().toUri();
        budget.spend(league);
        try {
            String body = http.get().uri(target).header("Authorization", apiKey).exchange((request, response) -> {
                if (response.getStatusCode().isError()) {
                    throw new RestClientResponseException("BallDontLie returned HTTP " + response.getStatusCode().value(),
                            response.getStatusCode(), response.getStatusText(), response.getHeaders(), null, null);
                }
                return readCapped(response.getBody());
            });
            recorder.record(league, endpoint, target.getRawQuery(), 200, body);
            return json.readTree(body == null ? "{}" : body);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            throw new FeedUnavailable("BallDontLie returned HTTP " + status, status == 429, exception, status);
        } catch (RestClientException | IOException exception) {
            throw new FeedUnavailable("BallDontLie could not be read", false, exception);
        }
    }

    static String readCapped(InputStream body) throws IOException {
        if (body == null) return null;
        byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
        if (bytes.length > MAX_RESPONSE_BYTES) {
            throw new IOException("BallDontLie response is over " + MAX_RESPONSE_BYTES + " bytes");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
