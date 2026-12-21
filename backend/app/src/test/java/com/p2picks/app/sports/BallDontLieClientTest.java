package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The shared BallDontLie HTTP core: auth, paging, recording and error mapping, against a local stand-in server. */
class BallDontLieClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-13T02:00:00Z"), ZoneOffset.UTC);

    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void anIdenticalRepeatResponseIsRecordedOnce() throws Exception {
        server.createContext("/v1/games", exchange -> respond(exchange, 200, """
                {"data": [], "meta": {"next_cursor": null}}
                """));
        Path recordings = Files.createTempDirectory("feed-recordings");
        BallDontLieGames games = new BallDontLieGames(client("test-key", recordings.toString()));
        List<LocalDate> dates = List.of(LocalDate.parse("2026-11-12"));

        games.games(League.NBA, dates);
        games.games(League.NBA, dates);

        try (var files = Files.walk(recordings)) {
            assertThat(files.filter(Files::isRegularFile)).hasSize(1);
        }
    }

    @Test
    void asksForEveryDateInOneRequestRecordsResponsesWithoutTheKeyAndReportsRateLimits() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> query = new AtomicReference<>();
        server.createContext("/v1/games", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            query.set(exchange.getRequestURI().getQuery());
            respond(exchange, 200, """
                    {"data": [{"id": 5, "datetime": "2026-11-13T00:30:00Z", "status": "Final",
                      "home_team_score": 1, "visitor_team_score": 2,
                      "home_team": {"abbreviation": "BOS"}, "visitor_team": {"abbreviation": "NYK"}}],
                     "meta": {"next_cursor": null}}
                    """);
        });
        server.createContext("/nfl/v1/games", exchange -> respond(exchange, 429, null));
        Path recordings = Files.createTempDirectory("feed-recordings");
        BallDontLieGames games = new BallDontLieGames(client("test-key", recordings.toString()));
        List<LocalDate> dates = List.of(LocalDate.parse("2026-11-11"), LocalDate.parse("2026-11-12"),
                LocalDate.parse("2026-11-13"));

        assertThat(games.games(League.NBA, dates)).extracting(FeedGame::id).containsExactly("NBA-5");
        assertThat(authorization.get()).isEqualTo("test-key");
        assertThat(URLDecoder.decode(query.get(), StandardCharsets.UTF_8))
                .contains("dates[]=2026-11-11", "dates[]=2026-11-12", "dates[]=2026-11-13");
        Path recorded = recordings.resolve("nba/2026-11-12/2026-11-13T02-00-00Z_games.json");
        assertThat(Files.readString(recorded)).contains("\"league\" : \"NBA\"", "\"endpoint\" : \"games\"",
                "\"status\" : 200", "\"id\" : 5").doesNotContain("test-key");
        assertThatThrownBy(() -> games.games(League.NFL, dates))
                .isInstanceOfSatisfying(FeedUnavailable.class, exception -> {
                    assertThat(exception.rateLimited()).isTrue();
                    assertThat(exception.notInPlan()).isFalse();
                });
    }

    @Test
    void linesForOneGameAskForAGameIdsArray() throws Exception {
        // Like BallDontLie: a bare game_ids (one value) is a 400; only game_ids[] is read as the list.
        AtomicReference<String> query = new AtomicReference<>();
        server.createContext("/nfl/v1/odds", exchange -> {
            query.set(URLDecoder.decode(exchange.getRequestURI().getQuery(), StandardCharsets.UTF_8));
            boolean array = Arrays.stream(query.get().split("&")).anyMatch(p -> p.startsWith("game_ids[]="));
            respond(exchange, array ? 200 : 400, array ? """
                    {"data": [], "meta": {"next_cursor": null}}
                    """ : """
                    {"errors": [{"param": "game_ids", "error": "game_ids must be an array"}]}
                    """);
        });
        BallDontLieLines lines = new BallDontLieLines(client("test-key", ""));

        assertThat(lines.lines(League.NFL, List.of("1392438"))).isEmpty();
        assertThat(query.get()).contains("game_ids[]=1392438").doesNotContain("game_ids=");
    }

    @Test
    void withoutAKeyEveryDatasetIsUnavailableWithoutARequest() {
        server.createContext("/", exchange -> {
            throw new AssertionError("no request expected");
        });
        BallDontLieClient client = client("", "");
        assertThat(client.configured()).isFalse();
        assertThatThrownBy(() -> new BallDontLieGames(client).games(League.NBA, List.of(LocalDate.now(CLOCK))))
                .isInstanceOf(FeedUnavailable.class).hasMessageContaining("No BallDontLie API key");
        assertThatThrownBy(() -> new BallDontLiePlays(client).plays(League.NBA, "1"))
                .isInstanceOf(FeedUnavailable.class).hasMessageContaining("No BallDontLie API key");
    }

    @Test
    void aPlanWithoutTheEndpointIsReportedAsNotInPlan() {
        server.createContext("/nba/v1/box_scores/live", exchange -> respond(exchange, 403, null));
        assertThatThrownBy(() -> new BallDontLieBoxScores(client("test-key", "")).liveBoxScores())
                .isInstanceOfSatisfying(FeedUnavailable.class, exception -> {
                    assertThat(exception.notInPlan()).isTrue();
                    assertThat(exception.rateLimited()).isFalse();
                });
    }

    @Test
    void followsTheCursorButStopsAtThePageCap() throws Exception {
        List<String> cursors = new ArrayList<>();
        server.createContext("/nfl/v1/plays", exchange -> {
            String query = URLDecoder.decode(exchange.getRequestURI().getQuery(), StandardCharsets.UTF_8);
            String cursor = query.contains("cursor=") ? query.replaceAll(".*cursor=(\\d+).*", "$1") : "0";
            cursors.add(cursor);
            int page = Integer.parseInt(cursor);
            respond(exchange, 200, """
                    {"data": [{"id": "1000%d", "game": {"id": 9}, "period": 1}], "meta": {"next_cursor": %d}}
                    """.formatted(page, page + 1));
        });
        List<FeedPlay> plays = new BallDontLiePlays(client("test-key", "")).plays(League.NFL, "9");
        assertThat(cursors).containsExactly("0", "1", "2", "3", "4");
        assertThat(plays).hasSize(BallDontLieClient.MAX_PAGES);
    }

    @Test
    void readsAResponseOnlyUpToItsCap() throws Exception {
        byte[] atCap = new byte[BallDontLieClient.MAX_RESPONSE_BYTES];
        Arrays.fill(atCap, (byte) ' ');
        assertThat(BallDontLieClient.readCapped(new ByteArrayInputStream(atCap))).hasSize(atCap.length);
        byte[] over = Arrays.copyOf(atCap, atCap.length + 1);
        assertThatThrownBy(() -> BallDontLieClient.readCapped(new ByteArrayInputStream(over)))
                .isInstanceOf(IOException.class).hasMessageContaining("over");
    }

    private BallDontLieClient client(String key, String recordings) {
        return new BallDontLieClient(key, base, JSON, new FeedRecorder(recordings, CLOCK, JSON),
                new FeedBudget(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0), CLOCK));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        if (body == null) {
            exchange.sendResponseHeaders(status, -1);
        } else {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
        exchange.close();
    }
}
