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

    /**
     * The fastest league's {@link #liveRefresh(League)} for these plans and budget: the shortest window after lock,
     * for checks made before the context starts.
     */
    public static Duration fastestLiveRefresh(SportsPlan nba, SportsPlan nfl, int budgetOverride) {
        SportsPlans plans = new SportsPlans(nba, nfl, budgetOverride);
        Duration fastest = null;
        for (League league : League.values()) {
            Duration refresh = plans.liveRefresh(league);
            if (fastest == null || refresh.compareTo(fastest) < 0) fastest = refresh;
        }
        return fastest;
    }

    /**
     * How far the league's stored scores and stats can trail a live game: its live scoreboard or stats cadence, or
     * two requests' worth of its budget when that is slower (a scoreboard and a stats request per round). Its sports
     * bets start counting this long after lock, times the lock-delay multiplier. Per league, so the NFL on a lower
     * plan in its off-season doesn't slow NBA bets.
     */
    public Duration liveRefresh(League league) {
        SportsPlan plan = plan(league);
        Duration refresh = plan.liveGames();
        if (plan.liveStats() != null && plan.liveStats().compareTo(refresh) > 0) refresh = plan.liveStats();
        Duration budgeted = Duration.ofMillis(Math.round(120_000.0 / budgetPerMinute(league)));
        return budgeted.compareTo(refresh) > 0 ? budgeted : refresh;
    }
}
