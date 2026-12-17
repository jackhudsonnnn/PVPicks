import type { Bet } from "./api";
import type { BetIntent } from "./actions";
import { statusOf, type BetStatus } from "./statuses";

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

export interface ChoiceTally {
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

/**
 * The viewer's result on a resolved bet: their delta, 0 for a pick that broke even, or null when they had no
 * pick. The server omits zero deltas.
 */
export function myResultCents(bet: Bet, userId: string): number | null {
  if (bet.status !== "SETTLED" || bet.forFun || bet.myParticipation !== "picked") return null;
  return bet.deltasCents?.[userId] ?? 0;
}

/** The line under an active ticket's choices, from the viewer's point of view; `pickReason` is the server's. */
export function activeHint(bet: Bet, pickReason: string | null, wager: string) {
  if (pickReason) return pickReason;
  const stake = bet.forFun
    ? "4fun: no points at stake."
    : `${wager} pts goes in the pot when picks lock.`;
  if (bet.myParticipation === "not_joined") return stake;
  if (bet.myParticipation === "no_guess") return "Tap a choice to get in the pot.";
  return "Tap again to clear your guess.";
}

/**
 * The bet as the viewer just asked: a pick or a cleared pick on its way to the server shows at once, and the server's
 * answer replaces it (a refusal puts the old pick back, with the server's message).
 */
export function withSentPick(bet: Bet, sending: BetIntent | null | undefined): Bet {
  if (!sending || !("betId" in sending) || sending.betId !== bet.id) return bet;
  if (sending.kind === "pick") return { ...bet, myPick: sending.choice, myParticipation: "picked" };
  if (sending.kind === "clear") return { ...bet, myPick: null, myParticipation: "no_guess" };
  return bet;
}
