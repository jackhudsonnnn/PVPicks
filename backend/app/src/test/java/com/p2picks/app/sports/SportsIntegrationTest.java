package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.IntegrationTestSupport;
import com.p2picks.app.OpenApiSchemas;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SportsIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private GameSync sync;
    @Autowired
    private TickerCache tickerCache;
    @Autowired
    private FeedStatus feedStatus;

    /** The scripted feed (ADR 0004): only automated tests use it. */
    private static final class ScriptedFeed implements GameFeed {
        final Map<League, List<FeedGame>> games = new EnumMap<>(League.class);
        boolean down;

        @Override
        public List<FeedGame> games(League league, List<LocalDate> dates) throws FeedUnavailable {
            if (down) throw new FeedUnavailable("scripted outage", false, null);
            return games.getOrDefault(league, List.of());
        }
    }

    @Test
    void pollingStoresSnapshotsAndRecordsOneEventPerChangingPoll() {
        String suffix = Long.toString(ThreadLocalRandom.current().nextLong(1L << 40));
        Instant now = Instant.parse("2026-11-13T01:00:00Z");
        jdbc.update("DELETE FROM sports_feed_status WHERE league = 'NBA'");
        ScriptedFeed feed = new ScriptedFeed();
        FeedGame game = game(League.NBA, "p" + suffix, GameStatus.LIVE, now.minusSeconds(3600), 3, "5:32", 71, 68);
        feed.games.put(League.NBA, List.of(game));
        MutableClock clock = new MutableClock(now);
        SportsPlans plans = new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0);
        FeedScheduler scheduler = new FeedScheduler(List.of(new GamesJob(feed, sync, plans, jdbc)), plans,
                new FeedBudget(plans, clock), feedStatus, clock);
        int before = events();

        scheduler.tick();
        assertThat(jdbc.queryForObject("SELECT home_score FROM games WHERE id = ?", Integer.class, game.id()))
                .isEqualTo(71);
        assertThat(events()).isEqualTo(before + 1);
        assertThat(eventCount("sports.game.changed.v1", game.id(), Map.of("gameId", game.id())))
                .as("one per changed game, too").isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT last_success_at FROM sports_feed_status WHERE league = 'NBA' AND dataset = 'games'
                """, java.sql.Timestamp.class).toInstant()).isEqualTo(now);
        clock.advance(Duration.ofSeconds(60));
        scheduler.tick();
        assertThat(events()).as("unchanged poll").isEqualTo(before + 1);
        assertThat(eventCount("sports.game.changed.v1", game.id())).as("unchanged game").isEqualTo(1);

        feed.games.put(League.NBA, List.of(game(League.NBA, "p" + suffix, GameStatus.FINAL, now.minusSeconds(3600),
                null, null, 99, 98)));
        clock.advance(Duration.ofSeconds(2));
        scheduler.tick();
        assertThat(events()).as("not due yet: a live game polls every 5 s on GOAT").isEqualTo(before + 1);
        clock.advance(Duration.ofSeconds(3));
        scheduler.tick();
        assertThat(jdbc.queryForObject("SELECT status FROM games WHERE id = ?", String.class, game.id()))
                .isEqualTo("FINAL");
        assertThat(events()).isEqualTo(before + 2);

        feed.down = true;
        clock.advance(Duration.ofSeconds(60));
        scheduler.tick();
        Map<String, Object> failed = jdbc.queryForMap("""
                SELECT last_failure, failures, retry_at, last_success_at FROM sports_feed_status
                WHERE league = 'NBA' AND dataset = 'games'
                """);
        assertThat(failed.get("last_failure")).isEqualTo("scripted outage");
        assertThat(failed.get("failures")).isEqualTo(1);
        assertThat(((java.sql.Timestamp) failed.get("retry_at")).toInstant()).isAfter(clock.instant());
        assertThat(((java.sql.Timestamp) failed.get("last_success_at")).toInstant())
                .as("a failure keeps the last success, so freshness still decides").isEqualTo(now.plusSeconds(65));

        feed.down = false;
        clock.advance(Duration.ofMinutes(10));
        scheduler.tick();
        assertThat(jdbc.queryForObject("""
                SELECT failures FROM sports_feed_status WHERE league = 'NBA' AND dataset = 'games'
                """, Integer.class)).as("recovered").isZero();
    }

    @Test
    void aPlayersRefreshResumesFromItsStoredCursorAndFinishesTheCycle() throws Exception {
        jdbc.update("DELETE FROM sports_feed_status WHERE league = 'NFL'");
        String id = "c" + ThreadLocalRandom.current().nextLong(1L << 40);
        FeedPlayer first = new FeedPlayer(League.NFL, "a" + id, "First", "Page", "WR", "NYG");
        FeedPlayer second = new FeedPlayer(League.NFL, "b" + id, "Second", "Page", "RB", "NYG");
        List<String> cursors = new ArrayList<>();
        PlayerFeed feed = (league, cursor) -> {
            cursors.add(cursor);
            return cursor == null ? new PlayerFeed.PlayerPage(List.of(first), "page2")
                    : new PlayerFeed.PlayerPage(List.of(second), null);
        };
        Instant now = Instant.parse("2026-11-20T12:00:00Z");
        PlayersJob job = new PlayersJob(feed, stats, feedStatus, Duration.ofMinutes(10));

        FeedJob.Due start = job.due(League.NFL, FeedStatus.Row.NONE, now).getFirst();
        assertThat(start.dueAt()).isEqualTo(Instant.EPOCH);
        job.run(League.NFL, start, now);
        FeedStatus.Row midway = feedStatus.load(League.NFL).get(FeedDataset.PLAYERS);
        assertThat(midway.cursor()).isEqualTo("page2");
        assertThat(midway.cycleStartedAt()).isEqualTo(now);

        // A restart in between: the next run reads the cursor back from the database.
        FeedJob.Due next = job.due(League.NFL, midway, now.plusSeconds(5)).getFirst();
        job.run(League.NFL, next, now.plusSeconds(5));
        assertThat(cursors).containsExactly(null, "page2");
        FeedStatus.Row done = feedStatus.load(League.NFL).get(FeedDataset.PLAYERS);
        assertThat(done.cursor()).isNull();
        assertThat(done.cycleFinishedAt()).isEqualTo(now.plusSeconds(5));
        assertThat(job.due(League.NFL, done, now).getFirst().dueAt()).isEqualTo(now.plusSeconds(5).plusSeconds(600));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM players WHERE id IN (?, ?) AND active", Integer.class,
                first.id(), second.id())).isEqualTo(2);
        // A refresh whose cursor never ends is dropped after an hour and backs off as a failure.
        feedStatus.continueCycle(League.NFL, FeedDataset.PLAYERS, "loop", now);
        FeedJob.Due stuck = job.due(League.NFL, feedStatus.load(League.NFL).get(FeedDataset.PLAYERS),
                now.plus(PlayersJob.MAX_CYCLE)).getFirst();
        Instant late = now.plus(PlayersJob.MAX_CYCLE).plusSeconds(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> job.run(League.NFL, stuck, late))
                .isInstanceOf(IllegalStateException.class);
        assertThat(feedStatus.load(League.NFL).get(FeedDataset.PLAYERS).cursor()).isNull();
        assertThat(cursors).as("no request").hasSize(2);
    }

    /** Records games as a successful scoreboard poll would: stored, and the league's feed marked fresh. */
    private void recordFresh(League league, List<FeedGame> games, Instant at) {
        sync.record(league, games, at);
        feedStatus.succeeded(league, FeedDataset.GAMES, at);
    }

    /** A clock the test moves by hand. */
    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }

    @Test
    void tickerShowsTodaysNewYorkGamesAndEarlierLiveGamesAcrossDaylightSaving() {
        // 23:30 EDT on Sunday 8 March 2026, the day clocks moved forward.
        Instant now = Instant.parse("2026-03-09T03:30:00Z");
        String suffix = Long.toString(ThreadLocalRandom.current().nextLong(1L << 40));
        FeedGame today = game(League.NBA, "today" + suffix, GameStatus.SCHEDULED,
                Instant.parse("2026-03-08T23:00:00Z"), null, null, null, null);
        FeedGame tomorrow = game(League.NBA, "tomorrow" + suffix, GameStatus.SCHEDULED,
                Instant.parse("2026-03-09T04:30:00Z"), null, null, null, null);
        FeedGame lateLive = game(League.NFL, "late" + suffix, GameStatus.LIVE,
                Instant.parse("2026-03-08T03:00:00Z"), 4, "1:02", 20, 17);
        FeedGame oldFinal = game(League.NFL, "old" + suffix, GameStatus.FINAL,
                Instant.parse("2026-03-07T20:00:00Z"), null, null, 3, 0);
        recordFresh(League.NBA, List.of(today, tomorrow), now);
        recordFresh(League.NFL, List.of(lateLive, oldFinal), now);

        TickerService ticker = new TickerService(jdbc, Clock.fixed(now, ZoneOffset.UTC), Duration.ofMinutes(3));
        List<String> mine = ticker.ticker().orElseThrow().stream().map(TickerService.TickerGame::id)
                .filter(id -> id.endsWith(suffix)).toList();
        assertThat(mine).containsExactly(lateLive.id(), today.id());

        TickerService stale = new TickerService(jdbc, Clock.fixed(now.plus(Duration.ofMinutes(4)), ZoneOffset.UTC),
                Duration.ofMinutes(3));
        assertThat(stale.ticker()).as("an outage is not an empty ticker").isEmpty();
    }

    @Test
    void tickerEndpointMatchesTheContractAndReportsAnUnavailableFeed() throws Exception {
        UUID user = UUID.randomUUID();
        String name = "tk" + Long.toString(ThreadLocalRandom.current().nextLong(1L << 30), 36);
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')",
                user, name);
        Cookie session = loginAs(name);

        jdbc.update("UPDATE sports_feed_status SET last_success_at = now() - interval '1 hour'");
        tickerCache.invalidate(); // A raw write bypasses GameSync, which is what normally invalidates.
        JsonNode unavailable = json.readTree(mvc.perform(get("/ticker").cookie(session))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse().getContentAsString());
        assertThat(unavailable.path("code").asText()).isEqualTo("feed_unavailable");

        Instant now = Instant.now();
        List<FeedGame> games = new ArrayList<>();
        games.add(game(League.NBA, "now" + name, GameStatus.LIVE, now.minusSeconds(1800), 2, "8:00", 40, 38));
        recordFresh(League.NBA, games, now);
        recordFresh(League.NFL, List.of(), now);
        committedEvents(); // As a client does: it refetches when told the games changed.
        JsonNode snapshot = json.readTree(mvc.perform(get("/ticker").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(OpenApiSchemas.load("TickerSnapshot").validate(snapshot)).isEmpty();
        assertThat(snapshot.path("games").toString()).contains("NBA-now" + name);
        mvc.perform(get("/ticker")).andExpect(status().isUnauthorized());
    }

    @Test
    void tickerIsServedFromTheCacheUntilTheNextCommittedFeedChange() throws Exception {
        UUID user = UUID.randomUUID();
        String name = "tc" + Long.toString(ThreadLocalRandom.current().nextLong(1L << 30), 36);
        jdbc.update("INSERT INTO users (id, username, hue, role, status) VALUES (?, ?, 1, 'PLAYER', 'ACTIVE')",
                user, name);
        Cookie session = loginAs(name);
        Instant now = Instant.now();
        FeedGame live = game(League.NBA, "cache" + name, GameStatus.LIVE, now.minusSeconds(1800), 2, "8:00", 40, 38);
        recordFresh(League.NBA, List.of(live), now);
        recordFresh(League.NFL, List.of(), now);
        committedEvents(); // Clients refetch only after these are heard, so the entry below is the current one.
        assertThat(tickerScore(session, live.id())).isEqualTo(40);

        // A write that bypasses GameSync is not seen while the entry lives: the read came from the cache.
        jdbc.update("UPDATE games SET home_score = 41 WHERE id = ?", live.id());
        assertThat(tickerScore(session, live.id())).isEqualTo(40);

        // A committed feed change starts a new generation once it's heard (as before clients are told), so the
        // next read is current.
        recordFresh(League.NBA, List.of(game(League.NBA, "cache" + name, GameStatus.LIVE, now.minusSeconds(1800), 2,
                "7:00", 44, 38)), now);
        committedEvents();
        assertThat(tickerScore(session, live.id())).isEqualTo(44);
    }

    private int tickerScore(Cookie session, String gameId) throws Exception {
        JsonNode snapshot = json.readTree(mvc.perform(get("/ticker").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        for (JsonNode game : snapshot.path("games")) {
            if (game.path("id").asText().equals(gameId)) return game.path("home").path("score").asInt();
        }
        throw new AssertionError("Game " + gameId + " is not on the ticker");
    }

    @Test
    void historyKeepsOneSnapshotPerChangeAndFinalAtStartsTheGracePeriod() {
        String id = "h" + ThreadLocalRandom.current().nextLong(1L << 40);
        Instant start = Instant.parse("2026-11-13T00:00:00Z");
        Instant t1 = start.plusSeconds(3600);
        FeedGame live = new FeedGame(League.NFL, id, GameStatus.LIVE, start, 4, "4th", team("HOM", 17,
                List.of(7, 3, 7)), team("AWY", 14, List.of(0, 7, 7)), "in_progress");
        recordFresh(League.NFL, List.of(live), t1);
        recordFresh(League.NFL, List.of(live), t1.plusSeconds(60));
        FeedGame overtime = new FeedGame(League.NFL, id, GameStatus.FINAL, start, null, null,
                team("HOM", 23, List.of(7, 3, 7, 0, 6)), team("AWY", 17, List.of(0, 7, 7, 3, 0)), "final");
        recordFresh(League.NFL, List.of(overtime), t1.plusSeconds(120));
        recordFresh(League.NFL, List.of(overtime), t1.plusSeconds(180));
        String gameId = "NFL-" + id;
        assertThat(jdbc.queryForObject("SELECT count(*) FROM game_snapshots WHERE game_id = ?", Integer.class, gameId))
                .as("only changes are kept").isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT final_at FROM games WHERE id = ?", java.sql.Timestamp.class, gameId)
                .toInstant()).as("first Final, not the latest poll").isEqualTo(t1.plusSeconds(120));
        assertThat(jdbc.queryForObject("SELECT provider_state || array_to_string(home_periods, ',') FROM games "
                + "WHERE id = ?", String.class, gameId)).isEqualTo("final7,3,7,0,6");
        assertThat(overtime.home().regulationScore()).isEqualTo(17);

        // A correction back out of Final clears final_at, so the grace period restarts.
        recordFresh(League.NFL, List.of(live), t1.plusSeconds(240));
        assertThat(jdbc.queryForObject("SELECT final_at FROM games WHERE id = ?", java.sql.Timestamp.class, gameId))
                .isNull();
        assertThat(jdbc.queryForObject("""
                SELECT string_agg(status || ':' || provider_state, ',' ORDER BY observed_at, id)
                FROM game_snapshots WHERE game_id = ?
                """, String.class, gameId)).isEqualTo("LIVE:in_progress,FINAL:final,LIVE:in_progress");
    }

    @Autowired
    private StatsSync stats;

    @Test
    void playerLinesKeepCurrentTotalsAndAHistoryOfChanges() {
        String id = "s" + ThreadLocalRandom.current().nextLong(1L << 40);
        Instant start = Instant.parse("2026-11-13T00:00:00Z");
        recordFresh(League.NBA, List.of(new FeedGame(League.NBA, id, GameStatus.LIVE, start, 1, "Q1 5:00",
                team("HOM", 10, List.of(10)), team("AWY", 8, List.of(8)), "in_progress")), start);
        String gameId = "NBA-" + id;
        FeedPlayer star = new FeedPlayer(League.NBA, "p" + id, "Star", "Player", "G", "HOM");
        FeedPlayer bench = new FeedPlayer(League.NBA, "b" + id, "Bench", "Player", "C", "HOM");
        StatLine early = new StatLine(League.NBA, id, star, true, Map.of("points", 4, "rebounds", 1));
        StatLine sitting = new StatLine(League.NBA, id, bench, false, Map.of("points", 0, "rebounds", 0));
        int announced = eventCount("sports.game.changed.v1", gameId);
        assertThat(stats.recordGame(gameId, List.of(early, sitting), start.plusSeconds(60))).isEqualTo(2);
        assertThat(eventCount("sports.game.changed.v1", gameId)).as("changed lines announce the game")
                .isEqualTo(announced + 1);
        assertThat(stats.recordGame(gameId, List.of(early, sitting), start.plusSeconds(80))).as("unchanged").isZero();
        assertThat(eventCount("sports.game.changed.v1", gameId)).as("unchanged lines don't")
                .isEqualTo(announced + 1);
        StatLine later = new StatLine(League.NBA, id, star, true, Map.of("points", 9, "rebounds", 1));
        assertThat(stats.recordGame(gameId, List.of(later, sitting), start.plusSeconds(100))).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT (stats ->> 'points')::int FROM player_game_stats WHERE game_id = ? AND player_id = ?
                """, Integer.class, gameId, star.id())).isEqualTo(9);
        assertThat(jdbc.queryForObject("""
                SELECT string_agg((stats ->> 'points') || '@' || extract(epoch FROM observed_at)::bigint, ','
                                  ORDER BY observed_at, id)
                FROM player_stat_snapshots WHERE game_id = ? AND player_id = ?
                """, String.class, gameId, star.id()))
                .isEqualTo("4@" + start.plusSeconds(60).getEpochSecond() + ",9@" + start.plusSeconds(100).getEpochSecond());
        assertThat(jdbc.queryForObject("SELECT played FROM player_game_stats WHERE player_id = ?", Boolean.class,
                bench.id())).isFalse();
    }

    @Autowired
    private PlayerStatsLookup lookup;

    @Test
    void teamScoringTotalsSumEachTeamsPlayersAfterEveryObservation() {
        String id = "t" + ThreadLocalRandom.current().nextLong(1L << 40);
        Instant start = Instant.parse("2026-11-15T18:00:00Z");
        recordFresh(League.NFL, List.of(new FeedGame(League.NFL, id, GameStatus.LIVE, start, 2, "5:00",
                team("DET", 10, List.of(7, 3)), team("GB", 7, List.of(7, 0)), "in_progress")), start);
        String gameId = "NFL-" + id;
        FeedPlayer back = new FeedPlayer(League.NFL, "rb" + id, "Dev", "Back", "RB", "DET");
        FeedPlayer kicker = new FeedPlayer(League.NFL, "k" + id, "Dev", "Kicker", "K", "DET");
        FeedPlayer receiver = new FeedPlayer(League.NFL, "wr" + id, "Dev", "Wideout", "WR", "GB");
        FeedPlayer boot = new FeedPlayer(League.NFL, "kb" + id, "Dev", "Boot", "K", "GB");
        stats.recordGame(gameId, List.of(
                new StatLine(League.NFL, id, back, true, Map.of("touchdowns", 1)),
                new StatLine(League.NFL, id, kicker, true, Map.of("field_goals", 1, "extra_points", 1)),
                new StatLine(League.NFL, id, receiver, true, Map.of("touchdowns", 1)),
                new StatLine(League.NFL, id, boot, true, Map.of("extra_points", 1))), start.plusSeconds(60));
        stats.recordGame(gameId, List.of(
                new StatLine(League.NFL, id, back, true, Map.of("touchdowns", 2)),
                new StatLine(League.NFL, id, kicker, true, Map.of("field_goals", 1, "extra_points", 2))),
                start.plusSeconds(120));

        List<PlayerStatsLookup.ScoringTotals> totals = lookup.scoringTotals(gameId, League.NFL, "DET", "GB");
        assertThat(totals).containsExactly(
                new PlayerStatsLookup.ScoringTotals(start.plusSeconds(60), new PlayerStatsLookup.TeamScoring(1, 1, 1),
                        new PlayerStatsLookup.TeamScoring(1, 0, 1)),
                new PlayerStatsLookup.ScoringTotals(start.plusSeconds(120), new PlayerStatsLookup.TeamScoring(2, 1, 2),
                        new PlayerStatsLookup.TeamScoring(1, 0, 1)));
        assertThat(totals.getLast().home().points(League.NFL)).isEqualTo(17);
    }

    @Test
    void anActiveListRefreshRetiresPlayersItNoLongerLists() {
        String id = "r" + ThreadLocalRandom.current().nextLong(1L << 40);
        Instant first = Instant.parse("2026-11-10T00:00:00Z");
        FeedPlayer stays = new FeedPlayer(League.NFL, "a" + id, "Stays", "Here", "WR", "NYG");
        FeedPlayer leaves = new FeedPlayer(League.NFL, "b" + id, "Leaves", "Soon", "RB", "NYG");
        stats.recordActivePlayers(League.NFL, List.of(stays, leaves), first, first, true);
        Instant second = first.plus(Duration.ofDays(1));
        stats.recordActivePlayers(League.NFL, List.of(stays), second, second, false);
        assertThat(jdbc.queryForObject("SELECT active FROM players WHERE id = ?", Boolean.class, leaves.id()))
                .as("not retired until the refresh finishes").isTrue();
        stats.recordActivePlayers(League.NFL, List.of(), second, second.plusSeconds(20), true);
        assertThat(jdbc.queryForObject("SELECT active FROM players WHERE id = ?", Boolean.class, leaves.id())).isFalse();
        assertThat(jdbc.queryForObject("SELECT active FROM players WHERE id = ?", Boolean.class, stays.id())).isTrue();
    }

    @Autowired
    private GameLookup games;
    @Autowired
    private ObservationCleanup observationCleanup;

    private List<String> fetchesOf(String gameId) {
        return jdbc.queryForList("""
                SELECT kind || '@' || extract(epoch FROM observed_at)::bigint FROM game_observations
                WHERE game_id = ? ORDER BY observed_at, kind
                """, String.class, gameId);
    }

    @Test
    void fetchesAreNotedWhileAGameCanMoveAndCleanedAfterAWeek() {
        String id = "o" + ThreadLocalRandom.current().nextLong(1L << 40);
        Instant at = Instant.parse("2026-11-13T00:00:00Z");
        List<FeedGame> board = List.of(
                game(League.NBA, id + "live", GameStatus.LIVE, at.minusSeconds(3600), 2, "Q2", 30, 28),
                game(League.NBA, id + "soon", GameStatus.SCHEDULED, at.plusSeconds(600), null, null, null, null),
                game(League.NBA, id + "later", GameStatus.SCHEDULED, at.plusSeconds(5 * 3600), null, null, null, null),
                game(League.NBA, id + "done", GameStatus.FINAL, at.minusSeconds(3 * 3600), null, null, 101, 99),
                game(League.NBA, id + "old", GameStatus.FINAL, at.minusSeconds(20 * 3600), null, null, 90, 80));
        sync.record(League.NBA, board, at);
        sync.record(League.NBA, board, at.plusSeconds(5));
        long first = at.getEpochSecond();
        long second = first + 5;
        // A fetch is noted when the game is new or changed, and at every fetch while it can still move.
        assertThat(fetchesOf("NBA-" + id + "live")).containsExactly("game@" + first, "game@" + second);
        assertThat(fetchesOf("NBA-" + id + "soon")).containsExactly("game@" + first, "game@" + second);
        assertThat(fetchesOf("NBA-" + id + "done")).as("just over").containsExactly("game@" + first, "game@" + second);
        assertThat(fetchesOf("NBA-" + id + "later")).as("hours away").containsExactly("game@" + first);
        assertThat(fetchesOf("NBA-" + id + "old")).as("long over").containsExactly("game@" + first);

        // A stats fetch is noted even when no player has a line yet.
        stats.recordGame("NBA-" + id + "live", List.of(), at.plusSeconds(6));
        assertThat(games.firstObservation("NBA-" + id + "live", GameLookup.Observed.GAME, at.plusSeconds(1)))
                .contains(new GameLookup.Observation(at.plusSeconds(5), GameStatus.LIVE));
        assertThat(games.firstObservation("NBA-" + id + "live", GameLookup.Observed.STATS, at))
                .contains(new GameLookup.Observation(at.plusSeconds(6), null));
        assertThat(games.firstObservation("NBA-" + id + "live", GameLookup.Observed.STATS, at.plusSeconds(7)))
                .isEmpty();

        // These are weeks old now: the daily cleanup keeps 7 days.
        observationCleanup.deleteOlderThan(ObservationCleanup.RETENTION);
        assertThat(fetchesOf("NBA-" + id + "live")).isEmpty();
    }

    private static FeedGame.Team team(String abbreviation, int score, List<Integer> periods) {
        return new FeedGame.Team(abbreviation, abbreviation, abbreviation, score, periods);
    }

    private int events() {
        return eventCount("sports.games.changed.v1", null);
    }

    private static FeedGame game(League league, String id, GameStatus status, Instant startsAt, Integer period,
            String clock, Integer home, Integer away) {
        return new FeedGame(league, id, status, startsAt, period, clock,
                new FeedGame.Team("HOM", "Home", "Home City", home),
                new FeedGame.Team("AWY", "Away", "Away City", away));
    }
}
