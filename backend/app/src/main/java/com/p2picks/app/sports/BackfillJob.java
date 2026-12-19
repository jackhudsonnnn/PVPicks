package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The current season so far, in the budget the live jobs leave ({@link #spareOnly}): first every date's games, from
 * yesterday back to the season's start (the stored cursor is the next date, so a restart resumes), then each finished
 * game's player stats and plays where the plan has them and they're missing. One request a run. The season starts
 * October 1 (NBA) or September 1 (NFL) of the year it began, in New York.
 */
@Component
class BackfillJob implements FeedJob {
    static final String DONE = "done";
    private static final ZoneId NEW_YORK = ZoneId.of(GameSync.NEW_YORK);
    private static final Duration INTERVAL = Duration.ofMinutes(1);

    private final GameFeed games;
    private final GameSync gameSync;
    private final PlayerStatsFeed stats;
    private final StatsSync statsSync;
    private final PlayFeed plays;
    private final PlaySync playSync;
    private final SportsPlans plans;
    private final FeedStatus status;
    private final JdbcTemplate jdbc;

    BackfillJob(GameFeed games, GameSync gameSync, PlayerStatsFeed stats, StatsSync statsSync, PlayFeed plays,
            PlaySync playSync, SportsPlans plans, FeedStatus status, JdbcTemplate jdbc) {
        this.games = games;
        this.gameSync = gameSync;
        this.stats = stats;
        this.statsSync = statsSync;
        this.plays = plays;
        this.playSync = playSync;
        this.plans = plans;
        this.status = status;
        this.jdbc = jdbc;
    }

    /** A date's games, or one finished game's stats or plays. */
    sealed interface Work {
        record Date(LocalDate date) implements Work {}

        record Stats(String gameId, String providerId) implements Work {}

        record Plays(String gameId, String providerId) implements Work {}
    }

    static LocalDate seasonStart(League league, LocalDate today) {
        Month month = league == League.NBA ? Month.OCTOBER : Month.SEPTEMBER;
        int year = today.getMonthValue() >= month.getValue() ? today.getYear() : today.getYear() - 1;
        return LocalDate.of(year, month, 1);
    }

    @Override
    public FeedDataset dataset() {
        return FeedDataset.BACKFILL;
    }

    @Override
    public boolean spareOnly() {
        return true;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row row, Instant now) {
        LocalDate today = LocalDate.ofInstant(now, NEW_YORK);
        LocalDate start = seasonStart(league, today);
        if (!DONE.equals(row.cursor())) {
            LocalDate next = row.cursor() == null ? today.minusDays(1) : LocalDate.parse(row.cursor());
            if (!next.isBefore(start)) return List.of(new Due(now, INTERVAL, new Work.Date(next)));
        }
        Timestamp since = Timestamp.from(start.atStartOfDay(NEW_YORK).toInstant());
        if (plans.offers(league, FeedDataset.STATS)) {
            List<Work> missing = finished(league, "stats_fetched_at", since).stream()
                    .map(ids -> (Work) new Work.Stats(ids[0], ids[1])).toList();
            if (!missing.isEmpty()) return List.of(new Due(now, INTERVAL, missing.getFirst()));
        }
        if (plans.offers(league, FeedDataset.PLAYS)) {
            List<Work> missing = finished(league, "plays_fetched_at", since).stream()
                    .map(ids -> (Work) new Work.Plays(ids[0], ids[1])).toList();
            if (!missing.isEmpty()) return List.of(new Due(now, INTERVAL, missing.getFirst()));
        }
        return List.of();
    }

    /** The oldest finished real game of the season never fetched for {@code column}. */
    private List<String[]> finished(League league, String column, Timestamp since) {
        return jdbc.query("SELECT id, provider_id FROM games WHERE league = ? AND status = 'FINAL' "
                + "AND provider_id NOT LIKE 'DEV-%' AND starts_at >= ? AND " + column + " IS NULL "
                + "ORDER BY starts_at, id LIMIT 1", (rs, row) -> new String[] {rs.getString(1), rs.getString(2)},
                league.name(), since);
    }

    @Override
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        switch ((Work) due.work()) {
            case Work.Date date -> {
                gameSync.record(league, GamesJob.dedupe(games.games(league, List.of(date.date()))), now);
                LocalDate next = date.date().minusDays(1);
                String cursor = next.isBefore(seasonStart(league, LocalDate.ofInstant(now, NEW_YORK))) ? DONE
                        : next.toString();
                status.continueCycle(league, FeedDataset.BACKFILL, cursor, now);
            }
            case Work.Stats game -> {
                jdbc.update("UPDATE games SET stats_fetched_at = ? WHERE id = ?", Timestamp.from(now), game.gameId());
                List<StatLine> lines = stats.playerStats(league, List.of(game.providerId())).get(game.providerId());
                statsSync.recordGame(game.gameId(), lines == null ? List.of() : lines, now);
            }
            case Work.Plays game -> {
                jdbc.update("UPDATE games SET plays_fetched_at = ? WHERE id = ?", Timestamp.from(now), game.gameId());
                playSync.record(game.gameId(), plays.plays(league, game.providerId()), now);
            }
        }
    }
}
