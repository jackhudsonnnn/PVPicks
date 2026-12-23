package com.p2picks.app.demo;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * A demo user's decisions, as pure functions of their {@link DemoProfile}, the situation and a random source: whether
 * they're around, how long they take, and which side they pick. The bot loop ({@link DemoBots}) does the acting.
 */
final class BotMind {
    static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    /** Online status holds for a stretch, so a bot isn't flickering in and out every tick. */
    static final Duration ONLINE_SLOT = Duration.ofMinutes(15);

    private BotMind() {}

    /** Within their active hours, and (stable per 15-minute slot) one of the times they're around. */
    static boolean online(UUID bot, DemoProfile profile, Instant now) {
        LocalTime local = LocalTime.ofInstant(now, NEW_YORK);
        LocalTime from = profile.activeFrom();
        LocalTime until = profile.activeUntil();
        boolean inHours = from.equals(until) || (from.isBefore(until)
                ? !local.isBefore(from) && local.isBefore(until)
                : !local.isBefore(from) || local.isBefore(until));
        if (!inHours) return false;
        long slot = now.getEpochSecond() / ONLINE_SLOT.toSeconds();
        return new Random(bot.getMostSignificantBits() ^ bot.getLeastSignificantBits() ^ slot * 0x9E3779B97F4A7C15L)
                .nextDouble() < profile.onlineChance();
    }

    /** Whether an event with this hourly rate happens within one tick. */
    static boolean happens(Random random, double perHour, Duration tick) {
        return random.nextDouble() < perHour * tick.toMillis() / 3_600_000.0;
    }

    /** How long they take to act, but never past {@code latest} (e.g. a bet's lock, less a margin). */
    static Duration delay(Random random, DemoProfile profile, Duration latest) {
        int span = profile.reactionMaxSeconds() - profile.reactionMinSeconds();
        Duration wanted = Duration.ofSeconds(profile.reactionMinSeconds() + (span == 0 ? 0 : random.nextInt(span + 1)));
        return latest != null && wanted.compareTo(latest) > 0 ? latest : wanted;
    }

    /**
     * Which choice they pick, from the bet's terms alone: like any player, a bot never sees how others picked before
     * lock (fairness rule). Over/under modes list "over" first; Spreads lists away, then home ({@code ScoreMode#wording}); a U2Pick's
     * favorite is its first option and its underdog the last.
     *
     * @param mode the bet's mode id
     * @param line the score line ({@code null} for U2Pick)
     */
    static String pick(Random random, DemoProfile.PickStyle style, String mode, BigDecimal line, List<String> choices) {
        boolean spread = mode.equals("spreads");
        // Over/under modes list "over" first; it plays as the favorite.
        boolean total = mode.equals("totals") || mode.equals("player_props");
        // Spread (away, home): the home side is the favorite when its line is negative. Total: "over" plays as the
        // favorite.
        boolean homeFavored = line != null && line.signum() < 0;
        String favorite = spread ? choices.get(homeFavored ? 1 : 0) : choices.getFirst();
        String underdog = spread ? choices.get(homeFavored ? 0 : 1) : total ? choices.get(1) : choices.getLast();
        return switch (style) {
            case FAVORITE -> favorite;
            case UNDERDOG -> underdog;
            case HOME -> spread ? choices.get(1) : !total ? choices.get(0) : choices.get(random.nextInt(choices.size()));
            case RANDOM -> choices.get(random.nextInt(choices.size()));
        };
    }

    /** A wager in their range, in whole quarter-points. */
    static long wager(Random random, DemoProfile profile) {
        long span = profile.wagerMaxCents() - profile.wagerMinCents();
        long cents = profile.wagerMinCents() + (span == 0 ? 0 : (long) (random.nextDouble() * span));
        return Math.max(10, Math.min(1_000, Math.round(cents / 25.0) * 25));
    }
}
