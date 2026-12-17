package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FeedGameTest {

    @Test
    void putsTheQuarterBesideTheTimeLeft() {
        assertThat(FeedGame.liveClock(3, "4:00")).isEqualTo("Q3 4:00");
        assertThat(FeedGame.liveClock(1, "11:58")).isEqualTo("Q1 11:58");
        assertThat(FeedGame.liveClock(5, "2:10")).isEqualTo("OT 2:10");
        assertThat(FeedGame.liveClock(6, "0:45")).isEqualTo("OT2 0:45");
        assertThat(FeedGame.liveClock(3, "3rd Qtr 5:32")).as("time inside a provider label").isEqualTo("Q3 5:32");
    }

    @Test
    void namesTheBreaksAndFallsBackToTheQuarter() {
        assertThat(FeedGame.liveClock(2, "Halftime")).isEqualTo("Half");
        assertThat(FeedGame.liveClock(3, "End of 3rd")).isEqualTo("End Q3");
        assertThat(FeedGame.liveClock(2, "In Progress")).isEqualTo("Q2");
        assertThat(FeedGame.liveClock(4, null)).isEqualTo("Q4");
        assertThat(FeedGame.liveClock(null, "5:32")).isEqualTo("5:32");
        assertThat(FeedGame.liveClock(null, "In Progress")).isEqualTo("In Progress");
        assertThat(FeedGame.liveClock(null, " ")).isNull();
    }

    @Test
    void leavesALabelItBuiltAsItIs() {
        Map.of("Q3 4:00", 3, "OT 2:10", 5, "OT2 0:45", 6, "Half", 2, "End Q3", 3, "Q2", 2)
                .forEach((label, period) -> assertThat(FeedGame.liveClock(period, label)).isEqualTo(label));
    }

    @Test
    void onlyALiveGameGetsTheLabel() {
        FeedGame.Team team = new FeedGame.Team("BOS", "Celtics", "Boston", 10, List.of());
        Instant start = Instant.parse("2026-11-13T00:00:00Z");
        assertThat(new FeedGame(League.NBA, "1", GameStatus.LIVE, start, 3, "4:00", team, team).clock())
                .isEqualTo("Q3 4:00");
        assertThat(new FeedGame(League.NBA, "2", GameStatus.FINAL, start, 4, null, team, team).clock()).isNull();
    }
}
