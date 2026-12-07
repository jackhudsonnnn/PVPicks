import type { Bet } from "./api";
import { statusOf, type BetStatus } from "./statuses";
import { BET_TYPE_SPORTS_MODES, type Table, type TableSummary } from "@/features/tables";

/** What a bet ticket shows, derived only from the server's projection of the bet for this viewer. */

export const ticketStatus = (bet: Bet): BetStatus => statusOf(bet.status);

/**
 * Run it back: the rematch a finished card game's open ticket should move on to, or null. Only one you're in and
 * that's still open to join, so you follow its join window and deal, while reopening the old game later shows its
 * results.
 */
export function rematchToFollow(bet: Bet | undefined): string | null {
  const rematch = bet?.rematch;
  return rematch?.joined && rematch.status === "ACTIVE" ? rematch.id : null;
}

/** Whole seconds until picks lock, never negative. The server locks the bet; the client only counts down. */
export function secondsLeft(bet: Bet, nowMs: number) {
  return Math.max(0, Math.ceil((Date.parse(bet.locksAt) - nowMs) / 1000));
}

/** The last stretch of a countdown, shown in red. */
export const URGENT_SECONDS = 15;

/** The share of the pick window still to run, from 1 when the bet opens to 0 at lock. */
export function windowLeft(bet: Bet, nowMs: number) {
  const opened = Date.parse(bet.createdAt);
  const locks = Date.parse(bet.locksAt);
  if (!(locks > opened)) return 0;
  return Math.min(1, Math.max(0, (locks - nowMs) / (locks - opened)));
}

/** "1:30" under an hour, "2:05:09" under a day, then "3d 4h". */
export function formatClock(seconds: number) {
  const pad = (n: number) => n.toString().padStart(2, "0");
  if (seconds >= 86_400)
    return `${Math.floor(seconds / 86_400)}d ${Math.floor((seconds % 86_400) / 3600)}h`;
  if (seconds >= 3600)
    return `${Math.floor(seconds / 3600)}:${pad(Math.floor((seconds % 3600) / 60))}:${pad(seconds % 60)}`;
  return `${Math.floor(seconds / 60)}:${pad(seconds % 60)}`;
}

interface ChoiceTally {
  choice: string;
  count: number;
  /** Share of the people in the pot, rounded to a whole percent. */
  pct: number;
}

/** Picks per choice once picks are revealed (after lock); null while picks are still private. */
export function choiceTallies(bet: Bet): ChoiceTally[] | null {
  if (!bet.picks) return null;
  const total = bet.picks.length;
  return bet.choices.map((choice) => {
    const count = bet.picks!.filter((pick) => pick.choice === choice).length;
    return { choice, count, pct: total ? Math.round((count / total) * 100) : 0 };
  });
}

/** Points in the pot: one wager per person with a pick. Only known after lock. */
export function potCents(bet: Bet): number | null {
  if (!bet.picks) return null;
  return bet.forFun ? 0 : bet.picks.length * bet.wagerCents;
}

/**
 * The viewer's result on a resolved bet: their delta, 0 for a pick that broke even, or null when they had no
 * pick. The server omits zero deltas.
 */
export function myResultCents(bet: Bet, userId: string): number | null {
  if (bet.status !== "SETTLED" || bet.forFun || bet.myParticipation !== "picked") return null;
  return bet.deltasCents?.[userId] ?? 0;
}

/** The line under an active ticket's choices, from the viewer's point of view. */
export function activeHint(bet: Bet, canBet: boolean, wager: string) {
  if (!canBet) return "A host turned off betting for you at this table.";
  const stake = bet.forFun
    ? "4fun: no points at stake."
    : `${wager} pts goes in the pot when picks lock.`;
  if (bet.myParticipation === "not_joined") return stake;
  if (bet.myParticipation === "no_guess") return "Tap a choice to get in the pot.";
  return "Tap again to clear your guess.";
}

/**
 * Why the viewer can't propose any bet at this table, or null when they can, from the whole table or your summary of
 * it (the game page's table list). The server rechecks.
 */
export function proposeBlock(table: Table | TableSummary, userId: string): string | null {
  const summary = "myDisabledPermissions" in table;
  const off = summary
    ? table.myDisabledPermissions.includes("bets")
    : table.disabledPermissions[userId]?.includes("bets");
  if (off) return "A host turned off betting for you at this table.";
  const host = summary ? table.host : table.hostIds.includes(userId);
  if (table.hostsOnlyBets && !host) return "Only hosts can start bets at this table.";
  return null;
}

/**
 * Why a sports mode can't be proposed at this table, or null: a host turned it off, or turned off every league
 * (Bet types). `name` is the mode's display name.
 */
export function sportsModeBlock(
  table: Table | TableSummary,
  modeId: string,
  name: string,
): string | null {
  if ((table.sportsModesOff as readonly string[]).includes(modeId))
    return `A host turned off ${name} at this table.`;
  // Both leagues off: no game can take a sports bet here.
  if (table.leaguesOff.length >= 2) return "A host turned off sports bets at this table.";
  return null;
}

/** Why a game in `league` can't be bet on at this table, or null (the game page greys the table). */
export function gameBlock(table: Table | TableSummary, league: string): string | null {
  if ((table.leaguesOff as readonly string[]).includes(league))
    return `A host turned off ${league} bets at this table.`;
  // Every sports mode off.
  if (table.sportsModesOff.length >= BET_TYPE_SPORTS_MODES.length)
    return "A host turned off sports bets at this table.";
  return null;
}

/** Why you can't propose Hold'em at this table, or null (hosts choose: hosts only, everyone, or off). */
export function holdemBlock(table: Table, userId: string): string | null {
  if (table.holdemAccess === "off") return "A host turned off Hold'em at this table.";
  if (table.holdemAccess === "hosts" && !table.hostIds.includes(userId))
    return "Only hosts can propose Hold'em at this table.";
  return null;
}

/** Why you can't propose Jackblack at this table, or null (hosts choose: hosts only, everyone, or off). */
export function jackblackBlock(table: Table, userId: string): string | null {
  if (table.jackblackAccess === "off") return "A host turned off Jackblack at this table.";
  if (table.jackblackAccess === "hosts" && !table.hostIds.includes(userId))
    return "Only hosts can propose Jackblack at this table.";
  return null;
}

/** Why U2Pick in particular is off at this table, or null. Sports modes don't depend on it. */
export const u2pickBlock = (table: Table) =>
  table.u2pickEnabled ? null : "A host turned off U2Pick at this table.";
