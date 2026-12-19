package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Per-player game stats (ADR 0005): each live game at the plan's live stats cadence (NBA: only without live box
 * scores in the plan, {@link BoxScoresJob}), and finished games every
 * {@link #FINAL_REFRESH} for {@link #FINAL_WINDOW} after they end ({@code final_at}, else their start), so late
 * corrections land however long a game ran or was delayed. When each game was
 * last asked for is {@code games.stats_fetched_at}. Due games are batched by start of wait, as many per request as
 * fit one page.
 */
@Component
class StatsJob implements FeedJob {
    static final Duration FINAL_REFRESH = Duration.ofMinutes(15);
    static final Duration FINAL_WINDOW = Duration.ofHours(3);

    private final PlayerStatsFeed feed;
    private final StatsSync sync;
    private final SportsPlans plans;
    private final JdbcTemplate jdbc;

    StatsJob(PlayerStatsFeed feed, StatsSync sync, SportsPlans plans, JdbcTemplate jdbc) {
        this.feed = feed;
        this.sync = sync;
        this.plans = plans;
        this.jdbc = jdbc;
    }

    /**
     * Games per stats request, so one request returns one 100-row page. NBA rows list both rosters (at most 36 a game
     * in the 2026-11 recordings), so two games fit; NFL rows reach about 70 a game, so two would need a second page.
     */
    static int gamesPerRequest(League league) {
        return league == League.NBA ? 2 : 1;
    }

    record Candidate(String id, String providerId, boolean live, Instant fetchedAt) {}

    @Override
    public FeedDataset dataset() {
        return FeedDataset.STATS;
    }

    @Override
    public List<Due> due(League league, FeedStatus.Row status, Instant now) {
        Duration live = plans.plan(league).liveStats();
        if (live == null) return List.of();
        List<Candidate> games = candidates(league, now);
        // Live NBA games come from live box scores when the plan has them (BoxScoresJob).
        if (league == League.NBA && plans.offers(league, FeedDataset.BOX_SCORES)) {
            games = games.stream().filter(game -> !game.live()).toList();
        }
        return batches(league, games, live);
    }

    /** Games in waiting order (longest first, live before finished), cut into one batch per request. */
    static List<Due> batches(League league, List<Candidate> games, Duration live) {
        List<Candidate> ordered = new ArrayList<>(games);
        ordered.sort(Comparator.comparing((Candidate game) -> dueAt(game, live)).thenComparing(game -> !game.live())
                .thenComparing(Candidate::id));
        List<Due> batches = new ArrayList<>();
        for (int start = 0; start < ordered.size(); start += gamesPerRequest(league)) {
            List<Candidate> batch = ordered.subList(start, Math.min(ordered.size(), start + gamesPerRequest(league)));
            boolean anyLive = batch.stream().anyMatch(Candidate::live);
            batches.add(new Due(dueAt(batch.getFirst(), live), anyLive ? live : FINAL_REFRESH, List.copyOf(batch)));
        }
        return batches;
    }

    static Instant dueAt(Candidate game, Duration live) {
        return FeedJob.after(game.fetchedAt(), game.live() ? live : FINAL_REFRESH);
    }

    private List<Candidate> candidates(League league, Instant now) {
        return jdbc.query("""
                SELECT id, provider_id, status, stats_fetched_at FROM games
                WHERE league = ? AND provider_id NOT LIKE 'DEV-%'
                  AND (status = 'LIVE' OR (status = 'FINAL' AND COALESCE(final_at, starts_at) > ?))
                """, (rs, row) -> {
                    Timestamp fetched = rs.getTimestamp("stats_fetched_at");
                    return new Candidate(rs.getString("id"), rs.getString("provider_id"),
                            rs.getString("status").equals("LIVE"), fetched == null ? null : fetched.toInstant());
                }, league.name(), Timestamp.from(now.minus(FINAL_WINDOW)));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(League league, Due due, Instant now) throws FeedUnavailable {
        List<Candidate> games = (List<Candidate>) due.work();
        // Marked first: a game whose request fails waits its turn again rather than retrying at once.
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("UPDATE games SET stats_fetched_at = ? WHERE id = ANY(?)");
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setArray(2, connection.createArrayOf("text", games.stream().map(Candidate::id).toArray()));
            return statement;
        });
        Map<String, List<StatLine>> lines = feed.playerStats(league,
                games.stream().map(Candidate::providerId).toList());
        for (Candidate game : games) sync.recordGame(game.id(), lines.get(game.providerId()), now);
    }
}
