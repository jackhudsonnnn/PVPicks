package com.p2picks.app.bets;

import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Next Score: which team scores next after the bet's start, and how ({@link NextScoreOutcome}). It counts every
 * score, so "Overtime counts" doesn't apply; settled from each team's scoring totals in player stats.
 */
final class NextScoreMode implements SportsMode {
    @Override
    public String id() {
        return "next_score";
    }

    @Override
    public FeedDataset settledFrom() {
        return FeedDataset.STATS;
    }

    @Override
    public Shape shape() {
        return Shape.NONE;
    }

    @Override
    public boolean overtimeSetting() {
        return false;
    }

    @Override
    public Counting counting() {
        return Counting.ANY_STATS;
    }

    @Override
    public Worded draft(Drafting drafting, SportsDraftService.Terms terms, GameLookup.Game game,
            List<SportsDraftService.Problem> problems) {
        String home = game.home().abbreviation();
        String away = game.away().abbreviation();
        return new Worded(away + " @ " + home + ": "
                + (game.league() == League.NFL ? "next touchdown or field goal?" : "next basket?"),
                NextScoreOutcome.choices(game.league(), away, home), null, List.of(), drafting.object());
    }

    @Override
    public List<Tracked> tracked(SportsBet bet, GameLookup.Game game, PlayerStatsLookup players) {
        String home = game.home().abbreviation();
        String away = game.away().abbreviation();
        String big = game.league() == League.NFL ? "touchdowns" : "threes made";
        String small = game.league() == League.NFL ? "field goals" : "twos made";
        return List.of(
                new Tracked("away_big", away + " " + big, null, null, null),
                new Tracked("away_small", away + " " + small, null, null, null),
                new Tracked("home_big", home + " " + big, null, null, null),
                new Tracked("home_small", home + " " + small, null, null, null));
    }

    @Override
    public Map<String, Integer> values(SportsBet bet, GameLookup.Game game, GameTimeline timeline) {
        var totals = timeline.scoringTotals();
        var last = totals.isEmpty() ? null : totals.getLast();
        Map<String, Integer> values = new LinkedHashMap<>();
        values.put("away_big", last == null ? 0 : last.away().big());
        values.put("away_small", last == null ? 0 : last.away().small());
        values.put("home_big", last == null ? 0 : last.home().big());
        values.put("home_small", last == null ? 0 : last.home().small());
        return values;
    }

    @Override
    public SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline) {
        return NextScoreOutcome.decide(bet, game, suspendedSince, now, timeline);
    }
}
