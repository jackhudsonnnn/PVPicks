package com.p2picks.app.sports;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Each league's plan and request budget. The feed scheduler spends at most the budget per league and minute: half
 * the plan's cap by default (owner, 2026-12-18), leaving room for manual checks and a dev stack on the same key.
 * {@code PVPICKS_SPORTS_BUDGET_PER_MINUTE} sets it outright (dev keeps it low), never above the cap. The cap is per
 * league.
 */
@Component
public class SportsPlans {
    private final Map<League, SportsPlan> plans = new EnumMap<>(League.class);
    private final int budgetOverride;

    SportsPlans(@Value("${pvpicks.sports.balldontlie.plan.nba:ALL_STAR}") SportsPlan nba,
            @Value("${pvpicks.sports.balldontlie.plan.nfl:ALL_STAR}") SportsPlan nfl,
            @Value("${pvpicks.sports.budget-per-minute:0}") int budgetOverride) {
        if (budgetOverride < 0) throw new IllegalArgumentException("pvpicks.sports.budget-per-minute must be 0 or more");
        plans.put(League.NBA, nba);
        plans.put(League.NFL, nfl);
        this.budgetOverride = budgetOverride;
    }

    public SportsPlan plan(League league) {
        return plans.get(league);
    }

    /** Whether the league's plan includes the dataset, so modes that need it can be offered. */
    public boolean offers(League league, FeedDataset dataset) {
        return plan(league).includes(dataset);
    }

    /** Requests the scheduler may spend per minute on the league. */
    int budgetPerMinute(League league) {
        int cap = plan(league).requestsPerMinute();
        int budget = budgetOverride > 0 ? Math.min(budgetOverride, cap) : cap / 2;
        return Math.max(1, budget);
    }

    /** {@link #liveRefresh()} for these plans and budget, for checks made before the context starts. */
    public static Duration liveRefresh(SportsPlan nba, SportsPlan nfl, int budgetOverride) {
        return new SportsPlans(nba, nfl, budgetOverride).liveRefresh();
    }

    /**
     * How far the stored scores and stats can trail a live game: the slowest league's live scoreboard or stats
     * cadence, or two requests' worth of its budget when that is slower (a scoreboard and a stats request per
     * round). Sports bets start counting this long after lock, times the lock-delay multiplier.
     */
    public Duration liveRefresh() {
        Duration slowest = Duration.ZERO;
        for (League league : League.values()) {
            SportsPlan plan = plan(league);
            Duration refresh = plan.liveGames();
            if (plan.liveStats() != null && plan.liveStats().compareTo(refresh) > 0) refresh = plan.liveStats();
            Duration budgeted = Duration.ofMillis(Math.round(120_000.0 / budgetPerMinute(league)));
            if (budgeted.compareTo(refresh) > 0) refresh = budgeted;
            if (refresh.compareTo(slowest) > 0) slowest = refresh;
        }
        return slowest;
    }
}
