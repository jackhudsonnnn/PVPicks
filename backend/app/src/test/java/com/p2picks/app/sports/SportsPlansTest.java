package com.p2picks.app.sports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Plan profiles, budgets, the live refresh behind the lock delay, and the token bucket. */
class SportsPlansTest {
    @Test
    void theBudgetIsHalfThePlansCapUnlessSetAndNeverAboveTheCap() {
        assertThat(new SportsPlans(SportsPlan.GOAT, SportsPlan.ALL_STAR, 0).budgetPerMinute(League.NBA))
                .isEqualTo(300);
        assertThat(new SportsPlans(SportsPlan.GOAT, SportsPlan.ALL_STAR, 0).budgetPerMinute(League.NFL))
                .isEqualTo(30);
        assertThat(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 5).budgetPerMinute(League.NBA)).isEqualTo(5);
        assertThat(new SportsPlans(SportsPlan.FREE, SportsPlan.FREE, 50).budgetPerMinute(League.NBA)).isEqualTo(5);
        assertThatThrownBy(() -> new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void plansDecideTheDatasets() {
        SportsPlans plans = new SportsPlans(SportsPlan.GOAT, SportsPlan.ALL_STAR, 0);
        assertThat(plans.offers(League.NBA, FeedDataset.PLAYS)).isTrue();
        assertThat(plans.offers(League.NFL, FeedDataset.PLAYS)).isFalse();
        assertThat(plans.offers(League.NFL, FeedDataset.INJURIES)).isTrue();
        assertThat(SportsPlan.FREE.includes(FeedDataset.STATS)).isFalse();
    }

    @Test
    void theLiveRefreshIsEachLeaguesCadenceOrItsBudget() {
        assertThat(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 0).liveRefresh(League.NBA)).hasSeconds(5);
        SportsPlans offSeason = new SportsPlans(SportsPlan.GOAT, SportsPlan.FREE, 0);
        assertThat(offSeason.liveRefresh(League.NBA)).as("the NFL on Free doesn't slow the NBA").hasSeconds(5);
        assertThat(offSeason.liveRefresh(League.NFL)).as("Free: 2 requests a minute for the NFL").hasSeconds(60);
        assertThat(new SportsPlans(SportsPlan.GOAT, SportsPlan.ALL_STAR, 0).liveRefresh(League.NFL)).hasSeconds(15);
        assertThat(new SportsPlans(SportsPlan.GOAT, SportsPlan.GOAT, 5).liveRefresh(League.NBA))
                .as("dev's 5 a minute: two requests a round").hasSeconds(24);
        assertThat(SportsPlans.fastestLiveRefresh(SportsPlan.GOAT, SportsPlan.FREE, 0)).hasSeconds(5);
    }

    @Test
    void theBucketRefillsAtTheBudgetHoldsFiveSecondsAndPauses() {
        SportsIntegrationTest.MutableClock clock =
                new SportsIntegrationTest.MutableClock(Instant.parse("2026-12-18T23:00:00Z"));
        // 60 a minute: one a second, five held.
        FeedBudget budget = new FeedBudget(new SportsPlans(SportsPlan.ALL_STAR, SportsPlan.ALL_STAR, 60), clock);
        for (int i = 0; i < 5; i++) {
            assertThat(budget.available(League.NBA)).isTrue();
            budget.spend(League.NBA);
        }
        assertThat(budget.available(League.NBA)).as("five spent").isFalse();
        assertThat(budget.available(League.NFL)).as("leagues are apart").isTrue();
        budget.spend(League.NBA);
        clock.advance(Duration.ofSeconds(1));
        assertThat(budget.available(League.NBA)).as("a debt is paid back first").isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(budget.available(League.NBA)).isTrue();
        clock.advance(Duration.ofMinutes(5));
        for (int i = 0; i < 5; i++) budget.spend(League.NBA);
        assertThat(budget.available(League.NBA)).as("a quiet spell refills only five").isFalse();
        clock.advance(Duration.ofSeconds(10));
        budget.pause(League.NBA, Duration.ofMinutes(1));
        assertThat(budget.available(League.NBA)).isFalse();
        clock.advance(Duration.ofMinutes(1));
        assertThat(budget.available(League.NBA)).isTrue();
    }
}
