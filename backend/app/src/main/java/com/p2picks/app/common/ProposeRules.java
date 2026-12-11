package com.p2picks.app.common;

import java.util.List;
import java.util.Optional;

/**
 * Who may pick in and propose which bets at a table, and the sentence that says why not. The proposal writer refuses
 * with these sentences and the table reads send them ({@link Betting}), so the app shows the server's own reason
 * instead of working it out.
 */
public final class ProposeRules {
    private ProposeRules() {}

    /** The table's Bet types and access settings. */
    public record Settings(boolean hostsOnlyBets, boolean u2pickEnabled, String jackblackAccess, String holdemAccess,
            List<String> sportsModesOff, List<String> leaguesOff) {}

    /** The viewer at that table: a host, and whether a host left betting on for them. */
    public record Viewer(boolean host, boolean canBet) {}

    /** A mode or league, whether the viewer can use it now, and why not (null when they can). */
    public record Choice(String id, boolean available, String reason) {
        static Choice of(String id, Optional<String> block) {
            return new Choice(id, block.isEmpty(), block.orElse(null));
        }
    }

    /**
     * What the viewer may do at the table: pick in bets ({@code pickReason} null), propose at all ({@code proposeReason}
     * null), and each mode and league.
     */
    public record Betting(String pickReason, String proposeReason, List<Choice> modes, List<Choice> leagues) {}

    public static Betting betting(Settings settings, Viewer viewer) {
        return new Betting(pickBlock(viewer).orElse(null), proposeBlock(settings, viewer).orElse(null),
                BetTypes.MODES.keySet().stream().map(mode -> Choice.of(mode, modeBlock(mode, settings, viewer)))
                        .toList(),
                BetTypes.LEAGUES.stream().map(league -> Choice.of(league, leagueBlock(league, settings))).toList());
    }

    /** Why the viewer can't pick in bets here. */
    public static Optional<String> pickBlock(Viewer viewer) {
        return viewer.canBet() ? Optional.empty() : Optional.of("A host turned off betting for you at this table.");
    }

    /** Why the viewer can't propose any bet here. */
    public static Optional<String> proposeBlock(Settings settings, Viewer viewer) {
        Optional<String> pick = pickBlock(viewer);
        if (pick.isPresent()) return pick;
        if (settings.hostsOnlyBets() && !viewer.host()) return Optional.of("Only hosts can start bets at this table.");
        return Optional.empty();
    }

    /** Why the viewer can't propose this mode here. */
    public static Optional<String> modeBlock(String mode, Settings settings, Viewer viewer) {
        Optional<String> table = proposeBlock(settings, viewer);
        if (table.isPresent()) return table;
        String name = BetTypes.MODES.getOrDefault(mode, mode);
        return switch (mode) {
            case BetTypes.U2PICK -> settings.u2pickEnabled() ? Optional.empty()
                    : Optional.of("A host turned off U2Pick at this table.");
            case BetTypes.JACKBLACK -> accessBlock(settings.jackblackAccess(), name, viewer);
            case BetTypes.HOLDEM -> accessBlock(settings.holdemAccess(), name, viewer);
            default -> {
                if (settings.sportsModesOff().contains(mode)) {
                    yield Optional.of("A host turned off " + name + " at this table.");
                }
                // Every league off: no game can take a sports bet here.
                yield settings.leaguesOff().containsAll(BetTypes.LEAGUES)
                        ? Optional.of("A host turned off sports bets at this table.") : Optional.empty();
            }
        };
    }

    /** Why a game in this league can't take a bet here (the viewer's own block aside). */
    public static Optional<String> leagueBlock(String league, Settings settings) {
        if (settings.leaguesOff().contains(league)) {
            return Optional.of("A host turned off " + league + " bets at this table.");
        }
        // Every sports mode off.
        return settings.sportsModesOff().containsAll(BetTypes.SPORTS_MODES.keySet())
                ? Optional.of("A host turned off sports bets at this table.") : Optional.empty();
    }

    private static Optional<String> accessBlock(String access, String name, Viewer viewer) {
        if (access.equals("off")) return Optional.of("A host turned off " + name + " at this table.");
        if (access.equals("hosts") && !viewer.host()) {
            return Optional.of("Only hosts can propose " + name + " at this table.");
        }
        return Optional.empty();
    }
}
