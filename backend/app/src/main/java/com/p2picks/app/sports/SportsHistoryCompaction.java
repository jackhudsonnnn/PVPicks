package com.p2picks.app.sports;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Compacts finished games from before the previous season (owner decision, 2026-12-20: keep the current and previous
 * season in full). Such a game keeps its row (the final score), its final player stats ({@code player_game_stats}),
 * its last scoreboard snapshot and the closing line of each market and prop; its plays, other scoreboard snapshots,
 * stats snapshots and earlier lines go. Daily, {@link #GAMES_PER_RUN} games a run, each in its own transaction, so a
 * first run over a long history doesn't hold one long transaction. Safe on every instance (idempotent).
 */
@Component
class SportsHistoryCompaction {
    static final int GAMES_PER_RUN = 500;
    private static final ZoneId NEW_YORK = ZoneId.of(GameSync.NEW_YORK);
    private static final Logger log = LoggerFactory.getLogger(SportsHistoryCompaction.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    SportsHistoryCompaction(JdbcTemplate jdbc, TransactionTemplate transaction, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
    }

    @Scheduled(cron = "0 5 5 * * *")
    void clean() {
        try {
            int games = compact();
            if (games > 0) log.info("Compacted the feed history of {} games from before the previous season", games);
        } catch (RuntimeException exception) {
            log.warn("Sports history compaction failed; it will run again tomorrow", exception);
        }
    }

    /** The first day kept in full: the start of the season before the current one. */
    static LocalDate keepFrom(League league, LocalDate today) {
        return BackfillJob.seasonStart(league, today).minusYears(1);
    }

    /** Compacts up to {@link #GAMES_PER_RUN} games that still have detail to drop; returns how many. */
    int compact() {
        LocalDate today = LocalDate.now(clock.withZone(NEW_YORK));
        int compacted = 0;
        for (League league : League.values()) {
            Timestamp before = Timestamp.from(keepFrom(league, today).atStartOfDay(NEW_YORK).toInstant());
            List<String> games = jdbc.queryForList("""
                    SELECT g.id FROM games g
                    WHERE g.league = ? AND g.status = 'FINAL' AND g.starts_at < ?
                      AND (EXISTS (SELECT 1 FROM plays p WHERE p.game_id = g.id)
                           OR EXISTS (SELECT 1 FROM player_stat_snapshots s WHERE s.game_id = g.id)
                           OR (SELECT count(*) FROM game_snapshots s WHERE s.game_id = g.id) > 1
                           OR EXISTS (SELECT 1 FROM game_lines l WHERE l.game_id = g.id GROUP BY l.market
                                      HAVING count(*) > 1)
                           OR EXISTS (SELECT 1 FROM player_prop_lines l WHERE l.game_id = g.id
                                      GROUP BY l.player_id, l.stat HAVING count(*) > 1))
                    ORDER BY g.starts_at LIMIT ?
                    """, String.class, league.name(), before, GAMES_PER_RUN - compacted);
            for (String game : games) {
                transaction.executeWithoutResult(status -> compactGame(game));
                compacted++;
            }
        }
        return compacted;
    }

    private void compactGame(String game) {
        jdbc.update("DELETE FROM plays WHERE game_id = ?", game);
        jdbc.update("DELETE FROM player_stat_snapshots WHERE game_id = ?", game);
        jdbc.update("""
                DELETE FROM game_snapshots WHERE game_id = ? AND id <> (
                    SELECT id FROM game_snapshots WHERE game_id = ? ORDER BY observed_at DESC, id DESC LIMIT 1)
                """, game, game);
        jdbc.update("""
                DELETE FROM game_lines l WHERE l.game_id = ? AND l.id <> (
                    SELECT k.id FROM game_lines k WHERE k.game_id = l.game_id AND k.market = l.market
                    ORDER BY k.observed_at DESC, k.id DESC LIMIT 1)
                """, game);
        jdbc.update("""
                DELETE FROM player_prop_lines l WHERE l.game_id = ? AND l.id <> (
                    SELECT k.id FROM player_prop_lines k
                    WHERE k.game_id = l.game_id AND k.player_id = l.player_id AND k.stat = l.stat
                    ORDER BY k.observed_at DESC, k.id DESC LIMIT 1)
                """, game);
    }
}
