package com.p2picks.app.bets;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.p2picks.app.sports.FeedDataset;
import com.p2picks.app.sports.GameLookup;
import com.p2picks.app.sports.GameTimeline;
import com.p2picks.app.sports.League;
import com.p2picks.app.sports.PlayerStatsLookup;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * One sports mode, as every part of the app sees it (like {@link CardGameMode} for card games): what a proposal
 * carries, how the form words it and checks its numbers, what its live stats follow, and how it's decided. The shared
 * parts (games, lock, the window after lock, interruptions, the no-result wash, the ledger) stay in the services; a
 * mode supplies only what's its own. {@link SportsModes} lists them.
 */
interface SportsMode {
    String id();

    /** The leagues the mode exists for (each league's data plan can still leave it out: {@link #settledFrom}). */
    default Set<League> leagues() {
        return EnumSet.allOf(League.class);
    }

    /** The feed data the mode is settled from; a league whose plan lacks it doesn't offer the mode. */
    FeedDataset settledFrom();

    /** The proposal fields the mode takes. */
    Shape shape();

    /** Whether "Overtime counts" applies (Next Score counts every score, so it has no such setting). */
    default boolean overtimeSetting() {
        return true;
    }

    /** How the bet's start waits for the feed after lock ({@link SportsResolutionService}). */
    default Counting counting() {
        return Counting.SCOREBOARD;
    }

    /**
     * The form's wording, number rules and stored config for terms on {@code game}, adding what's wrong to
     * {@code problems}. Question and choices are null and empty until the terms are complete enough to word.
     */
    Worded draft(Drafting drafting, SportsDraftService.Terms terms, GameLookup.Game game,
            List<SportsDraftService.Problem> problems);

    /** What the bet's live stats follow, in display order. */
    List<Tracked> tracked(SportsBet bet, GameLookup.Game game, PlayerStatsLookup players);

    /** The followed numbers right now, by {@link Tracked#key}. */
    Map<String, Integer> values(SportsBet bet, GameLookup.Game game, GameTimeline timeline);

    /**
     * One line on what the bet follows that isn't a number (Predict Drive: its drive), the same for every viewer;
     * null for modes without one. {@code bet.lockedAt()} is null before lock; {@code countingFrom} gives where a
     * locked bet counts from as its result is decided (null until the feed has shown it), and is asked only by a
     * mode that needs it.
     */
    default State state(SportsBet bet, Supplier<Instant> countingFrom, GameLookup.Game game, GameTimeline timeline) {
        return null;
    }

    /** The automatic result, counting from {@code bet.lockedAt()} (the bet's start). */
    SportsOutcome.Result decide(SportsBet bet, GameLookup.Game game, Instant suspendedSince, Instant now,
            GameTimeline timeline);

    /**
     * The wash for a line or target the feed shows reached by the bet's start {@code from}: it may have been reached a
     * moment before lock. Empty for modes without a line to reach early.
     */
    default Optional<String> reachedAroundLock(SportsBet bet, Instant from, GameTimeline timeline) {
        return Optional.empty();
    }

    /**
     * The sportsbook line the bet's own line follows (Live stats' "Suggested line"), as {@code lines} finds it, on
     * the bet's 0.5 grid; a spread's is the home team's. Empty for modes without one.
     */
    default Optional<BigDecimal> marketLine(SportsBet bet, GameLookup.Game game, MarketLookup lines) {
        return Optional.empty();
    }

    /** The Suggested line row's detail: which side a spread is (then shown signed); null for none. */
    default String marketLineDetail(GameLookup.Game game) {
        return null;
    }

    /** Sportsbook lines (the median), as the form or the live stats read them. */
    interface MarketLookup {
        Optional<BigDecimal> gameLine(GameLookup.Game game, String market);

        Optional<BigDecimal> propLine(GameLookup.Game game, String playerId, String stat);
    }

    /**
     * Proposal fields: how many players, whether it takes a line, one stat for the bet ({@code stat}) or one per
     * player ({@code stats}), and one target per player ({@code targets}).
     */
    record Shape(int players, boolean line, boolean stat, boolean stats, boolean targets) {
        static final Shape NONE = new Shape(0, false, false, false, false);
    }

    /** How the bet's start waits for the feed after lock. */
    enum Counting {
        /** The first scoreboard fetch at or after the start. */
        SCOREBOARD,
        /** Also the first stats fetch whose team totals match the score (the player modes). */
        MATCHING_STATS,
        /** Also the first stats fetch at all; the mode lets lagging stats catch up itself (Next Score). */
        ANY_STATS,
        /** Also the first plays fetch whose plays have caught up with the score (Predict Drive). */
        PLAYS
    }

    /** What the form needs from the server to word and check a mode's terms. */
    interface Drafting extends MarketLookup {
        Optional<PlayerStatsLookup.GamePlayer> player(String gameId, String playerId);

        ObjectNode object();
    }

    /**
     * The question and choices (when complete), the number rules, the config the bet would store, and notes the form
     * shows as toasts (such as a player with no line to start from).
     */
    record Worded(String question, List<String> choices, SportsDraftService.NumberRule line,
                  List<SportsDraftService.NumberRule> targets, ObjectNode config, List<String> notes) {
        Worded(String question, List<String> choices, SportsDraftService.NumberRule line,
                List<SportsDraftService.NumberRule> targets, ObjectNode config) {
            this(question, choices, line, targets, config, List.of());
        }

        static Worded incomplete(SportsDraftService.NumberRule line, List<SportsDraftService.NumberRule> targets) {
            return new Worded(null, List.of(), line, List.copyOf(targets), null, List.of());
        }
    }

    /** A line of live stats that isn't a number: what it's about ({@code label}) and where it stands. */
    record State(String label, String text) {}

    /** One followed number. {@code target} is the line or target it's measured against, when the mode has one. */
    record Tracked(String key, String label, String detail, BigDecimal target, String targetLabel) {}
}
