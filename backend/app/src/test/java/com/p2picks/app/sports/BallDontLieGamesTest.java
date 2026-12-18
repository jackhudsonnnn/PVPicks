package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Maps provider samples into the canonical schema (ADR 0004). */
class BallDontLieGamesTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void mapsNbaScheduledLiveAndFinalGames() throws Exception {
        FeedGame scheduled = BallDontLieGames.nba(json("""
                {"id": 101, "datetime": "2026-11-13T00:30:00Z", "status": "2026-11-13T00:30:00Z", "period": 0,
                 "time": null, "home_team_score": 0, "visitor_team_score": 0,
                 "home_team": {"abbreviation": "BOS", "city": "Boston", "name": "Celtics"},
                 "visitor_team": {"abbreviation": "NYK", "city": "New York", "name": "Knicks"}}
                """));
        assertThat(scheduled.status()).isEqualTo(GameStatus.SCHEDULED);
        assertThat(scheduled.id()).isEqualTo("NBA-101");
        assertThat(scheduled.startsAt()).isEqualTo(Instant.parse("2026-11-13T00:30:00Z"));
        assertThat(scheduled.home().score()).isNull();
        assertThat(scheduled.period()).isNull();

        FeedGame live = BallDontLieGames.nba(json("""
                {"id": 102, "datetime": "2026-11-13T00:00:00Z", "status": "3rd Qtr", "period": 3, "time": "5:32",
                 "home_team_score": 71, "visitor_team_score": 68,
                 "home_team": {"abbreviation": "LAL", "city": "Los Angeles", "name": "Lakers"},
                 "visitor_team": {"abbreviation": "GSW", "city": "Golden State", "name": "Warriors"}}
                """));
        assertThat(live.status()).isEqualTo(GameStatus.LIVE);
        assertThat(live.period()).isEqualTo(3);
        assertThat(live.clock()).isEqualTo("Q3 5:32");
        assertThat(live.home().score()).isEqualTo(71);

        FeedGame finished = BallDontLieGames.nba(json("""
                {"id": 103, "datetime": "2026-11-12T23:00:00Z", "status": "Final", "period": 4, "time": "Final",
                 "home_team_score": 110, "visitor_team_score": 99,
                 "home_team": {"abbreviation": "MIA"}, "visitor_team": {"abbreviation": "ORL"}}
                """));
        assertThat(finished.status()).isEqualTo(GameStatus.FINAL);
        assertThat(finished.clock()).isNull();
        assertThat(finished.away().score()).isEqualTo(99);
    }

    @Test
    void usesStatusStateForTheLifecycleAndSkipsUnknownGames() throws Exception {
        assertThat(BallDontLieGames.state("in_progress", "7:00 pm ET", 0)).isEqualTo(GameStatus.LIVE);
        assertThat(BallDontLieGames.state("final", "4th Qtr", 4)).isEqualTo(GameStatus.FINAL);
        assertThat(BallDontLieGames.state("delayed", "Delayed", 0)).isEqualTo(GameStatus.SCHEDULED);
        assertThat(BallDontLieGames.state("canceled", "Canceled", 0)).isEqualTo(GameStatus.POSTPONED);
        assertThat(BallDontLieGames.state("unknown", "Final", 4)).isNull();
        assertThat(BallDontLieGames.state(null, "Final", 4)).as("label fallback").isEqualTo(GameStatus.FINAL);
        // Some historical overtime finals report period 4; the state still decides.
        FeedGame overtimeFinal = BallDontLieGames.nba(json("""
                {"id": 9, "datetime": "2026-11-12T23:00:00Z", "status": "Final/OT", "status_state": "final",
                 "period": 4, "time": " ", "home_team_score": 120, "visitor_team_score": 118,
                 "home_team": {"abbreviation": "DEN"}, "visitor_team": {"abbreviation": "PHX"}}
                """));
        assertThat(overtimeFinal.status()).isEqualTo(GameStatus.FINAL);
        assertThat(BallDontLieGames.nba(json("""
                {"id": 10, "datetime": "2026-11-12T23:00:00Z", "status": "??", "status_state": "unknown",
                 "home_team": {"abbreviation": "DEN"}, "visitor_team": {"abbreviation": "PHX"}}
                """))).isNull();
    }

    @Test
    void takesTheNflPeriodFromQuarterScoresBecauseThereIsNoClock() throws Exception {
        FeedGame live = BallDontLieGames.nfl(json("""
                {"id": 7, "date": "2026-11-15T18:00:00.000Z", "status": "In Progress", "status_state": "in_progress",
                 "home_team_q1": 3, "home_team_q2": 7, "visitor_team_q1": 7, "visitor_team_q2": null,
                 "home_team_score": 10, "visitor_team_score": 7,
                 "home_team": {"abbreviation": "KC", "location": "Kansas City", "name": "Chiefs"},
                 "visitor_team": {"abbreviation": "BUF", "location": "Buffalo", "name": "Bills"}}
                """));
        assertThat(live.status()).isEqualTo(GameStatus.LIVE);
        assertThat(live.period()).isEqualTo(2);
        assertThat(live.clock()).as("no time from the NFL feed: the quarter alone").isEqualTo("Q2");
        assertThat(live.home().city()).isEqualTo("Kansas City");
        FeedGame scheduled = BallDontLieGames.nfl(json("""
                {"id": 8, "date": "2026-11-16T01:20:00Z", "status": "Scheduled", "status_state": "scheduled",
                 "home_team": {"abbreviation": "DAL"}, "visitor_team": {"abbreviation": "PHI"}}
                """));
        assertThat(scheduled.status()).isEqualTo(GameStatus.SCHEDULED);
        assertThat(scheduled.home().score()).isNull();
        assertThat(BallDontLieGames.scoredPeriod(json("{\"home_team_ot\": 3, \"home_team_q4\": 7}"))).isEqualTo(5);
    }

    @Test
    void skipsGamesItCannotReadAndClassifiesConservatively() throws Exception {
        assertThat(BallDontLieGames.nba(json("{\"id\": 1, \"status\": \"Final\"}"))).as("no start or teams").isNull();
        assertThat(BallDontLieGames.classify("not started", 0)).isEqualTo(GameStatus.SCHEDULED);
        assertThat(BallDontLieGames.classify("7:30 pm ET", 0)).isEqualTo(GameStatus.SCHEDULED);
        assertThat(BallDontLieGames.classify("OT", 5)).isEqualTo(GameStatus.LIVE);
        assertThat(BallDontLieGames.classify("Halftime", 2)).isEqualTo(GameStatus.LIVE);
        assertThat(BallDontLieGames.classify("Postponed", 0)).isEqualTo(GameStatus.POSTPONED);
        assertThat(BallDontLieGames.classify("Final/OT", 5)).isEqualTo(GameStatus.FINAL);
    }

    private static JsonNode json(String value) throws Exception {
        return JSON.readTree(value);
    }
}
