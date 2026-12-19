package com.p2picks.app.bets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameStatus;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.MarketLines;
import com.p2picks.app.sports.PlayerStatsLookup;
import com.p2picks.app.sports.SportsPlans;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A league whose data plan lacks what a mode is settled from doesn't offer it (the NFL on Free in its off-season). */
class SportsDraftPlanTest {
    private static final Instant NOW = Instant.parse("2027-03-01T01:00:00Z");

    private final GameLookup games = mock(GameLookup.class);
    private final SportsPlans plans = mock(SportsPlans.class);
    private final SportsDraftService drafts = new SportsDraftService(games, mock(PlayerStatsLookup.class),
            mock(MarketLines.class), mock(BetLiveStats.class), new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
            plans);

    SportsDraftPlanTest() {
        // GOAT NBA; the NFL on Free: scoreboard only.
        for (FeedDataset dataset : FeedDataset.values()) {
            when(plans.offers(League.NBA, dataset)).thenReturn(true);
            when(plans.offers(League.NFL, dataset)).thenReturn(dataset == FeedDataset.GAMES);
        }
        when(games.find("NFL-1")).thenReturn(Optional.of(new GameLookup.Game("NFL-1", League.NFL, GameStatus.SCHEDULED,
                null, NOW.plusSeconds(3600), null, new GameLookup.Team("PHI", null, List.of()),
                new GameLookup.Team("DAL", null, List.of()))));
    }

    private SportsDraftService.Draft draft(String mode) {
        return drafts.draft(new SportsDraftService.Terms(mode, "NFL-1", null, true, null, null, null, null));
    }

    @Test
    void modesSettledFromPlayerStatsSkipALeagueWithoutThem() {
        assertThat(drafts.leagues("totals")).containsExactly("NBA", "NFL");
        assertThat(drafts.leagues("spreads")).containsExactly("NBA", "NFL");
        assertThat(drafts.leagues("player_props")).containsExactly("NBA");
        assertThat(drafts.leagues("king_of_the_hill")).containsExactly("NBA");
        assertThat(drafts.leagues("next_score")).containsExactly("NBA");
        assertThat(drafts.leagues("predict_drive")).as("NFL only, and this NFL plan has no plays").isEmpty();
    }

    @Test
    void theDraftAndSoTheProposalRefuseSuchAGame() {
        for (String mode : List.of("player_props", "king_of_the_hill", "next_score", "predict_drive")) {
            assertThat(draft(mode).problems()).as(mode).contains(new SportsDraftService.Problem("game",
                    "NFL games don't offer this mode right now. Pick another game or mode."));
        }
        assertThat(draft("totals").problems()).extracting(SportsDraftService.Problem::field).doesNotContain("game");
    }

    @Test
    void predictDriveIsNflOnlyAndNeedsPlays() {
        when(plans.offers(League.NFL, FeedDataset.PLAYS)).thenReturn(true);
        assertThat(drafts.leagues("predict_drive")).containsExactly("NFL");
        SportsDraftService.Draft draft = draft("predict_drive");
        assertThat(draft.problems()).isEmpty();
        assertThat(draft.question()).isEqualTo("DAL @ PHI: how does the next drive end?");
        assertThat(draft.choices()).containsExactly("Touchdown", "Field goal", "Punt", "Turnover");
    }
}
