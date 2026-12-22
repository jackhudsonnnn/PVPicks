package com.p2picks.app.suggestions;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Predicate;

/**
 * What the ranking knows about a candidate at a table, as numbers (each 0 to 1 unless noted): its mode and league, its
 * game's timing and closeness, how much this table plays its game, teams, league, mode and players (newest bets
 * weigh most), whether the table has been moving toward its mode, whether it just played the same bet, and whether its
 * line is the sportsbooks'. {@link HandWeights} scores them; a learned ranking reads the same vector
 * ({@link #VERSION}).
 */
final class Features {
    private Features() {}

    /** Bumped whenever a feature is added, removed or redefined, so stored vectors are never misread. */
    static final int VERSION = 1;

    static final List<String> MODES = List.of("spreads", "totals", "player_props", "king_of_the_hill", "next_score",
            "predict_drive", "jackblack", "holdem");
    static final int LEAGUE_NBA = 8, LEAGUE_NFL = 9, LIVE = 10, STARTS_SOON = 11, CLOSE_GAME = 12, FOCUS_GAME = 13,
            TEAM_AFFINITY = 14, LEAGUE_AFFINITY = 15, MODE_AFFINITY = 16, MODE_DRIFT = 17, PLAYER_AFFINITY = 18,
            RECENT_REPEAT = 19, MARKET_LINE = 20, HOUR_SIN = 21, HOUR_COS = 22;
    static final int SIZE = 23;

    /** How much each older bet counts against the one after it, in the affinity shares. */
    static final double RECENCY = 0.9;
    /** A scheduled game counts as starting soon over this long before its start, most at the start. */
    static final Duration SOON = Duration.ofHours(3);
    /** A live game within this many points counts as close (more the closer), per league. */
    static final int CLOSE_NBA = 15, CLOSE_NFL = 14;
    /** The newest bets that count as "lately", against all of {@link TableHistory#DEPTH}, for mode drift. */
    static final int LATELY = 20;
    /** The same kind of bet within this long counts as just played. */
    static final Duration REPEAT_WINDOW = Duration.ofHours(6);
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    static double[] of(Candidate candidate, TableHistory history, Instant now) {
        double[] x = new double[SIZE];
        int mode = MODES.indexOf(candidate.mode());
        if (mode >= 0) x[mode] = 1;
        if ("NBA".equals(candidate.league())) x[LEAGUE_NBA] = 1;
        if ("NFL".equals(candidate.league())) x[LEAGUE_NFL] = 1;
        Candidate.Facts facts = candidate.facts();
        x[LIVE] = facts.live() ? 1 : 0;
        x[STARTS_SOON] = startsSoon(facts, now);
        x[CLOSE_GAME] = close(candidate.league(), facts);
        x[FOCUS_GAME] = candidate.gameId() != null && candidate.gameId().equals(focusGame(history)) ? 1 : 0;
        List<TableHistory.Bet> bets = history.bets();
        List<TableHistory.Bet> sports = bets.stream().filter(bet -> bet.gameId() != null).toList();
        x[TEAM_AFFINITY] = facts.teams().isEmpty() ? 0
                : share(sports, bet -> bet.teams().stream().anyMatch(facts.teams()::contains));
        x[LEAGUE_AFFINITY] = share(bets, bet -> candidate.league().equals(leagueOf(bet)));
        x[MODE_AFFINITY] = share(bets, bet -> bet.mode().equals(candidate.mode()));
        x[MODE_DRIFT] = drift(bets, candidate.mode());
        x[PLAYER_AFFINITY] = facts.players().isEmpty() ? 0
                : share(sports, bet -> bet.players().stream().anyMatch(facts.players()::contains));
        x[RECENT_REPEAT] = bets.stream().anyMatch(bet -> bet.key().equals(candidate.key())
                && Duration.between(bet.createdAt(), now).compareTo(REPEAT_WINDOW) < 0) ? 1 : 0;
        x[MARKET_LINE] = facts.marketLine() ? 1 : 0;
        double hour = now.atZone(NEW_YORK).getHour() + now.atZone(NEW_YORK).getMinute() / 60.0;
        x[HOUR_SIN] = Math.sin(2 * Math.PI * hour / 24);
        x[HOUR_COS] = Math.cos(2 * Math.PI * hour / 24);
        return x;
    }

    /** The game the table is on now: its newest open sports bet's, else its newest sports bet's. */
    static String focusGame(TableHistory history) {
        return history.bets().stream().filter(bet -> bet.gameId() != null && bet.open()).map(TableHistory.Bet::gameId)
                .findFirst()
                .orElseGet(() -> history.bets().stream().map(TableHistory.Bet::gameId).filter(id -> id != null)
                        .findFirst().orElse(null));
    }

    /** A bet's league as the feed's filters name it: NBA, NFL, CARD_GAMES, or CUSTOM for U2Pick. */
    static String leagueOf(TableHistory.Bet bet) {
        if (bet.league() != null) return bet.league();
        return bet.cardGame() ? "CARD_GAMES" : "CUSTOM";
    }

    /** The newest-weighted share of {@code bets} that match: each older bet counts {@link #RECENCY} of the one after. */
    static double share(List<TableHistory.Bet> bets, Predicate<TableHistory.Bet> matches) {
        double weight = 1, total = 0, matched = 0;
        for (TableHistory.Bet bet : bets) {
            total += weight;
            if (matches.test(bet)) matched += weight;
            weight *= RECENCY;
        }
        return total == 0 ? 0 : matched / total;
    }

    /** The mode's share of the newest {@link #LATELY} bets less its share of them all: -1 to 1. */
    static double drift(List<TableHistory.Bet> bets, String mode) {
        if (bets.isEmpty()) return 0;
        List<TableHistory.Bet> lately = bets.subList(0, Math.min(LATELY, bets.size()));
        return plain(lately, mode) - plain(bets, mode);
    }

    private static double plain(List<TableHistory.Bet> bets, String mode) {
        return (double) bets.stream().filter(bet -> bet.mode().equals(mode)).count() / bets.size();
    }

    private static double startsSoon(Candidate.Facts facts, Instant now) {
        if (facts.live() || facts.startsAt() == null) return 0;
        long until = Duration.between(now, facts.startsAt()).toMinutes();
        if (until < 0) return 1;
        return Math.max(0, 1 - (double) until / SOON.toMinutes());
    }

    private static double close(String league, Candidate.Facts facts) {
        if (!facts.live() || facts.margin() == null) return 0;
        int scale = "NFL".equals(league) ? CLOSE_NFL : CLOSE_NBA;
        return 1 - (double) Math.min(facts.margin(), scale) / scale;
    }
}
