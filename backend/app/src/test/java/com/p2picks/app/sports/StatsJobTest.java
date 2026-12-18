package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Which games' stats are due when, and how they're batched into requests. */
class StatsJobTest {
    private static final Instant NOW = Instant.parse("2026-11-14T02:00:00Z");
    private static final Duration LIVE = Duration.ofSeconds(5);

    @Test
    void liveGamesAreDueEveryLiveIntervalAndFinishedOnesEveryFifteenMinutes() {
        assertThat(StatsJob.dueAt(new StatsJob.Candidate("NBA-1", "1", true, null), LIVE)).isEqualTo(Instant.EPOCH);
        assertThat(StatsJob.dueAt(new StatsJob.Candidate("NBA-1", "1", true, NOW), LIVE)).isEqualTo(NOW.plus(LIVE));
        assertThat(StatsJob.dueAt(new StatsJob.Candidate("NBA-3", "3", false, NOW), LIVE))
                .isEqualTo(NOW.plus(StatsJob.FINAL_REFRESH));
    }

    @Test
    void nbaGamesGoTwoARequestLongestWaitingFirstAndNflOneAtATime() {
        StatsJob.Candidate fresh = new StatsJob.Candidate("NBA-1", "1", true, NOW.minusSeconds(2));
        StatsJob.Candidate waiting = new StatsJob.Candidate("NBA-2", "2", true, NOW.minusSeconds(20));
        StatsJob.Candidate never = new StatsJob.Candidate("NBA-3", "3", false, null);
        List<FeedJob.Due> nba = StatsJob.batches(League.NBA, List.of(fresh, waiting, never), LIVE);
        assertThat(nba).hasSize(2);
        assertThat(nba.getFirst().work()).isEqualTo(List.of(never, waiting));
        assertThat(nba.getFirst().dueAt()).isEqualTo(Instant.EPOCH);
        assertThat(nba.getFirst().interval()).as("a batch with a live game").isEqualTo(LIVE);
        assertThat(nba.get(1).work()).isEqualTo(List.of(fresh));
        assertThat(nba.get(1).dueAt()).isAfter(NOW);

        // NFL games reach about 70 rows, so two would spill onto a second page (a second request).
        StatsJob.Candidate first = new StatsJob.Candidate("NFL-1", "1", true, null);
        StatsJob.Candidate second = new StatsJob.Candidate("NFL-2", "2", true, null);
        assertThat(StatsJob.batches(League.NFL, List.of(first, second), LIVE)).hasSize(2);
    }

    @Test
    void finishedGamesAloneWaitLikeRefreshes() {
        StatsJob.Candidate done = new StatsJob.Candidate("NBA-3", "3", false, NOW.minus(Duration.ofMinutes(20)));
        FeedJob.Due due = StatsJob.batches(League.NBA, List.of(done), LIVE).getFirst();
        assertThat(due.interval()).isEqualTo(StatsJob.FINAL_REFRESH);
        assertThat(due.lateness(NOW)).isLessThan(1);
    }
}
