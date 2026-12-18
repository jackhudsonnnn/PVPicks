package com.p2picks.app.sports;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Each league's and dataset's feed state in {@code sports_feed_status}: last run, success and failure, the failure
 * count and when to retry, and a paged dataset's cursor and refresh cycle. Kept in the database so backoff and
 * cursors survive a restart or the scheduler's lease moving to another instance. The ticker's freshness reads the
 * games row's last success.
 */
@Component
class FeedStatus {
    /** The most of a failure message kept. */
    static final int MAX_FAILURE = 500;

    private final JdbcTemplate jdbc;

    FeedStatus(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One dataset's state; every field is null (and failures 0) before its first run. */
    record Row(Instant lastRunAt, Instant lastSuccessAt, int failures, Instant retryAt, String cursor,
               Instant cycleStartedAt, Instant cycleFinishedAt) {
        static final Row NONE = new Row(null, null, 0, null, null, null, null);
    }

    Map<FeedDataset, Row> load(League league) {
        Map<FeedDataset, Row> rows = new EnumMap<>(FeedDataset.class);
        jdbc.query("SELECT * FROM sports_feed_status WHERE league = ?", rs -> {
            rows.put(FeedDataset.of(rs.getString("dataset")), new Row(instant(rs, "last_run_at"),
                    instant(rs, "last_success_at"), rs.getInt("failures"), instant(rs, "retry_at"),
                    rs.getString("cursor"), instant(rs, "cycle_started_at"), instant(rs, "cycle_finished_at")));
        }, league.name());
        return rows;
    }

    void succeeded(League league, FeedDataset dataset, Instant at) {
        jdbc.update("""
                INSERT INTO sports_feed_status (league, dataset, last_run_at, last_success_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (league, dataset) DO UPDATE SET last_run_at = EXCLUDED.last_run_at,
                    last_success_at = EXCLUDED.last_success_at, failures = 0, retry_at = NULL
                """, league.name(), dataset.key(), Timestamp.from(at), Timestamp.from(at));
    }

    /** Records a failed run without touching the last success, so freshness still decides availability. */
    void failed(League league, FeedDataset dataset, Instant at, String message, int failures, Instant retryAt) {
        String reason = message == null ? "unknown" : message.substring(0, Math.min(MAX_FAILURE, message.length()));
        jdbc.update("""
                INSERT INTO sports_feed_status (league, dataset, last_run_at, last_failure_at, last_failure, failures,
                    retry_at) VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (league, dataset) DO UPDATE SET last_run_at = EXCLUDED.last_run_at,
                    last_failure_at = EXCLUDED.last_failure_at, last_failure = EXCLUDED.last_failure,
                    failures = EXCLUDED.failures, retry_at = EXCLUDED.retry_at
                """, league.name(), dataset.key(), Timestamp.from(at), Timestamp.from(at), reason, failures,
                Timestamp.from(retryAt));
    }

    /** A paged refresh goes on: the next page's cursor and when the cycle started. */
    void continueCycle(League league, FeedDataset dataset, String cursor, Instant startedAt) {
        jdbc.update("""
                INSERT INTO sports_feed_status (league, dataset, cursor, cycle_started_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (league, dataset) DO UPDATE SET cursor = EXCLUDED.cursor,
                    cycle_started_at = EXCLUDED.cycle_started_at
                """, league.name(), dataset.key(), cursor, Timestamp.from(startedAt));
    }

    /** A paged refresh read its last page. */
    void finishCycle(League league, FeedDataset dataset, Instant at) {
        jdbc.update("""
                INSERT INTO sports_feed_status (league, dataset, cycle_finished_at) VALUES (?, ?, ?)
                ON CONFLICT (league, dataset) DO UPDATE SET cursor = NULL, cycle_started_at = NULL,
                    cycle_finished_at = EXCLUDED.cycle_finished_at
                """, league.name(), dataset.key(), Timestamp.from(at));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
