package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import com.p2picks.app.IntegrationTestSupport;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Finished games' stats are re-read for a while after they end, however late that is. */
class StatsJobIntegrationTest extends IntegrationTestSupport {
    @Autowired
    private StatsJob job;

    private String finishedGame(String startedAgo, String endedAgo) {
        String id = "NFL-sj" + ThreadLocalRandom.current().nextLong(1L << 40);
        jdbc.update("""
                INSERT INTO games (id, league, provider_id, status, starts_at, final_at, home_abbreviation, home_name,
                                   home_city, away_abbreviation, away_name, away_city, observed_at)
                VALUES (?, 'NFL', ?, 'FINAL', now() - ?::interval, now() - ?::interval, 'PHI', 'Eagles',
                        'Philadelphia', 'DAL', 'Cowboys', 'Dallas', now())
                """, id, id.substring(4), startedAgo, endedAgo);
        return id;
    }

    private List<String> dueIds() {
        return job.due(League.NFL, null, Instant.now()).stream()
                .flatMap(due -> ((List<?>) due.work()).stream())
                .map(game -> ((StatsJob.Candidate) game).id())
                .toList();
    }

    @Test
    void aLongDelayedGameIsStillReReadAfterItEnds() {
        // Started 9 hours ago (a long weather delay) and ended an hour ago: still due.
        String delayed = finishedGame("9 hours", "1 hour");
        // Ended 4 hours ago: past the window.
        String done = finishedGame("7 hours", "4 hours");

        assertThat(dueIds()).contains(delayed).doesNotContain(done);
    }
}
