package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Plays, lines, props and injuries as the 1.4 jobs store them, and the season backfill's order. */
class IngestIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private PlaySync plays;
    @Autowired
    private LineSync lines;
    @Autowired
    private InjurySync injuries;
    @Autowired
    private GameSync games;
    @Autowired
    private StatsSync stats;
    @Autowired
    private FeedStatus feedStatus;
    @Autowired
    private SportsPlans plans;
    @Autowired
    private PlayerStatsLookup lookup;

    private final String id = "i" + ThreadLocalRandom.current().nextLong(1L << 40);
    private final Instant at = Instant.parse("2026-11-20T01:00:00Z");

    private String seedGame(GameStatus status, Instant startsAt) {
        games.record(League.NBA, List.of(new FeedGame(League.NBA, id, status, startsAt, null, null,
                new FeedGame.Team("BOS", "Celtics", "Boston", 0), new FeedGame.Team("NYK", "Knicks", "New York", 0))),
                at);
        return "NBA-" + id;
    }

    private void seedPlayer(String providerId) {
        stats.recordActivePlayers(League.NBA, List.of(new FeedPlayer(League.NBA, providerId, "Pat", "Player", "G",
                "BOS")), at, at, false);
    }

    private static FeedPlay play(long order, String text, Integer value, int home, String... participants) {
        return new FeedPlay(League.NBA, "g", "p" + order, order, 1, "Q1 9:00", "Shot", text, value != null, value,
                home, 0, "BOS", List.of(participants), null);
    }

    @Test
    void playsAreStoredOncePerPlayAndRevisedInPlace() {
        String game = seedGame(GameStatus.LIVE, at.minusSeconds(600));
        seedPlayer(id + "p");
        List<FeedPlay> first = List.of(play(1, "Jump ball", null, 0), play(2, "Pat makes a jumper", 2, 2, id + "p"));
        assertThat(plays.record(game, first, at)).isEqualTo(2);
        int announced = eventCount("sports.game.changed.v1", game);
        assertThat(plays.record(game, first, at.plusSeconds(10))).as("unchanged").isZero();
        assertThat(eventCount("sports.game.changed.v1", game)).as("unchanged plays don't announce").isEqualTo(announced);
        // A review turns the jumper into a three.
        List<FeedPlay> revised = List.of(play(1, "Jump ball", null, 0), play(2, "Pat makes a 3-pointer", 3, 3,
                id + "p"), play(3, "Timeout", null, 3));
        assertThat(plays.record(game, revised, at.plusSeconds(20))).isEqualTo(2);
        assertThat(eventCount("sports.game.changed.v1", game)).as("revised plays do").isEqualTo(announced + 1);
        Map<String, Object> jumper = jdbc.queryForMap(
                "SELECT text, revisions, participants::text AS who, first_seen_at, last_seen_at FROM plays "
                        + "WHERE game_id = ? AND play_order = 2", game);
        assertThat(jumper.get("text")).isEqualTo("Pat makes a 3-pointer");
        assertThat(jumper.get("revisions")).isEqualTo(1);
        assertThat(jumper.get("who")).isEqualTo("{NBA-" + id + "p}");
        assertThat(jdbc.queryForObject("SELECT last_seen_at FROM plays WHERE game_id = ? AND play_order = 1",
                java.sql.Timestamp.class, game).toInstant()).isEqualTo(at.plusSeconds(20));
    }

    @Test
    void outcomesReadStoredPlaysInGameOrderAsFirstSeen() {
        String game = seedGame(GameStatus.LIVE, at.minusSeconds(600));
        seedPlayer(id + "p");
        plays.record(game, List.of(play(1, "Jump ball", null, 0)), at);
        plays.record(game, List.of(play(1, "Jump ball", null, 0), play(2, "Pat makes a 3-pointer", 3, 3, id + "p")),
                at.plusSeconds(5));
        assertThat(lookup.plays(game)).containsExactly(
                new GameTimeline.Play(1, at, 1, false, null, 0, 0, List.of(), "Shot", "BOS"),
                new GameTimeline.Play(2, at.plusSeconds(5), 1, true, 3, 3, 0, List.of("NBA-" + id + "p"), "Shot", "BOS"));
        assertThat(jdbc.queryForList("SELECT observed_at FROM game_observations WHERE game_id = ? AND kind = 'plays' "
                + "ORDER BY observed_at", java.sql.Timestamp.class, game).stream().map(java.sql.Timestamp::toInstant))
                .as("each plays fetch is noted").containsExactly(at, at.plusSeconds(5));
    }

    @Test
    void linesKeepAMedianHistoryWithoutSourceNames() {
        assertThat(LineSync.median(List.of(new BigDecimal("-3.5"), new BigDecimal("-4"), new BigDecimal("-3"))))
                .isEqualByComparingTo("-3.5");
        assertThat(LineSync.median(List.of(new BigDecimal("-3.5"), new BigDecimal("-4"))))
                .isEqualByComparingTo("-3.75");
        String game = seedGame(GameStatus.SCHEDULED, at.plusSeconds(7200));
        List<FeedGameLine> books = List.of(
                new FeedGameLine(League.NBA, id, new BigDecimal("-3.5"), new BigDecimal("224.5"), at.minusSeconds(60)),
                new FeedGameLine(League.NBA, id, new BigDecimal("-4.5"), new BigDecimal("225.5"), at.minusSeconds(30)),
                new FeedGameLine(League.NBA, id, new BigDecimal("-3.5"), null, at.minusSeconds(90)),
                new FeedGameLine(League.NBA, "unknown" + id, new BigDecimal("1.5"), null, at));
        assertThat(lines.recordGameLines(League.NBA, books, at)).isEqualTo(2);
        assertThat(lines.recordGameLines(League.NBA, books, at.plusSeconds(60))).as("same medians").isZero();
        assertThat(jdbc.queryForList("""
                SELECT market || ' ' || line || ' x' || sources FROM game_lines WHERE game_id = ? ORDER BY market
                """, String.class, game)).containsExactly("spread -3.50 x3", "total 225.00 x2");
        List<FeedGameLine> moved = List.of(
                new FeedGameLine(League.NBA, id, new BigDecimal("-5.5"), new BigDecimal("225"), at.plusSeconds(100)));
        assertThat(lines.recordGameLines(League.NBA, moved, at.plusSeconds(120))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM game_lines WHERE game_id = ? AND market = 'spread'",
                Integer.class, game)).isEqualTo(2);

        seedPlayer(id + "p");
        assertThat(lines.recordPropLines(League.NBA, game, List.of(
                new FeedPropLine(League.NBA, id, id + "p", "points", new BigDecimal("24.5"), at),
                new FeedPropLine(League.NBA, id, id + "p", "points", new BigDecimal("25.5"), at),
                new FeedPropLine(League.NBA, id, "nobody" + id, "points", new BigDecimal("9.5"), at)), at))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT line FROM player_prop_lines WHERE game_id = ?", BigDecimal.class, game))
                .isEqualByComparingTo("25");
    }

    @Test
    void aFinishedInjuryRefreshDropsPlayersNoLongerListed() {
        seedPlayer(id + "a");
        seedPlayer(id + "b");
        injuries.recordPage(League.NBA, List.of(
                new FeedInjury(League.NBA, id + "a", FeedInjury.Status.OUT, "Knee", LocalDate.of(2026, 12, 1), null),
                new FeedInjury(League.NBA, id + "b", FeedInjury.Status.QUESTIONABLE, "Ankle", null, null),
                new FeedInjury(League.NBA, "nobody" + id, FeedInjury.Status.OUT, null, null, null)), at, at, true);
        injuries.recordPage(League.NBA, List.of(
                new FeedInjury(League.NBA, id + "b", FeedInjury.Status.PROBABLE, "Ankle", null, null)),
                at.plusSeconds(3600), at.plusSeconds(3600), true);
        assertThat(jdbc.queryForList("SELECT player_id || ':' || status FROM player_injuries WHERE player_id LIKE ?",
                String.class, "NBA-" + id + "%")).containsExactly("NBA-" + id + "b:PROBABLE");
    }

    @Test
    void theBackfillWalksBackToTheSeasonsStartThenFillsStatsAndPlays() throws Exception {
        assertThat(BackfillJob.seasonStart(League.NBA, LocalDate.of(2027, 2, 3))).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(BackfillJob.seasonStart(League.NFL, LocalDate.of(2026, 12, 18)))
                .isEqualTo(LocalDate.of(2026, 9, 1));
        List<LocalDate> asked = new ArrayList<>();
        List<String> fetched = new ArrayList<>();
        Instant now = Instant.parse("2026-10-03T16:00:00Z");
        String provider = "bf" + id;
        GameFeed board = (league, dates) -> {
            asked.addAll(dates);
            return dates.getFirst().equals(LocalDate.of(2026, 10, 1)) ? List.of(new FeedGame(League.NBA, provider,
                    GameStatus.FINAL, Instant.parse("2026-10-01T23:00:00Z"), null, null,
                    new FeedGame.Team("BOS", "Celtics", "Boston", 101), new FeedGame.Team("NYK", "Knicks", "", 99)))
                    : List.of();
        };
        PlayerStatsFeed box = (league, ids) -> {
            fetched.add("stats " + ids);
            return Map.of(ids.getFirst(), List.of());
        };
        PlayFeed playFeed = (league, game) -> {
            fetched.add("plays " + game);
            return List.of();
        };
        SportsPlans goat = new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0);
        BackfillJob job = new BackfillJob(board, games, box, stats, playFeed, plays, goat, feedStatus, jdbc);
        // Other tests' games are in the shared database: only follow this test's date walk and game.
        jdbc.update("DELETE FROM sports_feed_status WHERE league = 'NBA' AND dataset = 'backfill'");
        for (int round = 0; round < 2; round++) {
            List<FeedJob.Due> due = job.due(League.NBA, feedStatus.load(League.NBA)
                    .getOrDefault(FeedDataset.BACKFILL, FeedStatus.Row.NONE), now);
            job.run(League.NBA, due.getFirst(), now);
        }
        // Yesterday, then back a day at a time to October 1: then the dates are done.
        assertThat(asked).containsExactly(LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 1));
        FeedStatus.Row row = feedStatus.load(League.NBA).get(FeedDataset.BACKFILL);
        assertThat(row.cursor()).isEqualTo(BackfillJob.DONE);
        // Next, the oldest finished game of the season without stats: ours, from October 1.
        FeedJob.Due next = job.due(League.NBA, row, now).getFirst();
        assertThat(next.work()).isEqualTo(new BackfillJob.Work.Stats("NBA-" + provider, provider));
        job.run(League.NBA, next, now);
        job.run(League.NBA, new FeedJob.Due(now, java.time.Duration.ofMinutes(1),
                new BackfillJob.Work.Plays("NBA-" + provider, provider)), now);
        assertThat(fetched).containsExactly("stats [" + provider + "]", "plays " + provider);
        assertThat(jdbc.queryForObject("""
                SELECT stats_fetched_at IS NOT NULL AND plays_fetched_at IS NOT NULL FROM games WHERE id = ?
                """, Boolean.class, "NBA-" + provider)).isTrue();
        assertThat(job.spareOnly()).isTrue();
    }
}
