import type { Bet } from "./api";
import type { User } from "@/features/people";
import { useHoldemSeatMarks } from "./holdem-game";
import { useJackblackSeatMarks } from "./jackblack-game";

/**
 * What a seat on the table's felt shows about the focused bet, as data (owner decision, 2026-12-08). The felt draws
 * the same marks the same way for every mode; each mode only says which ones a player gets. Under the name there's
 * nothing: no pick, status or stack text.
 */
export interface SeatMarks {
  /** It's their move: the ring around their picture drains toward `deadline` over `seconds` (none: no timer). */
  turn?: { deadline: string | undefined; seconds: number };
  /** Out of the hand (folded, or every hand bust): the seat dims. */
  out?: boolean;
  /** Deals this round, or holds the button: a "D" badge. */
  dealer?: boolean;
  /** What they have in front of them right now, as a chip between the seat and the middle. */
  betCents?: number;
  /**
   * A result to show once, when `key` is new: `cents` floats up from the seat as +/− and fades (card games); `won`
   * alone gives the seat a short win glow (picks).
   */
  result?: { key: string; cents?: number; won?: boolean };
  /**
   * The seat's cards ("??" face down): in front of it, between it and the middle (the Jackblack dealer's hand), or
   * `under` its name, off the felt, where the middle has no room for them (Hold'em hole cards: yours face up, everyone
   * else's backs until a showdown). `big` for the ones you read; `label` under them.
   */
  cards?: { codes: string[]; big?: boolean; under?: boolean; label?: string | undefined };
  /** Their cards can be shown in the middle of the felt: tapping the seat shows them (tapping again opens the profile). */
  viewable?: boolean;
  /** Their cards are the ones in the middle right now. */
  viewed?: boolean;
}

/** The marks for one player of the focused bet. */
export type SeatMarksOf = (userId: string) => SeatMarks;

const NONE: SeatMarks = {};

/**
 * Each player's marks for the focused bet. Every mode's hook is called on every render (hooks can't be picked by
 * mode), each one idle unless the bet is its mode, and the bet's own mode answers. A new card game adds its hook
 * here; a new pick mode needs nothing.
 */
export function useSeatMarks(
  bet: Bet | undefined,
  user: User,
  /** The seat picked to show in the middle, when the mode shows one player's cards there. */
  viewing?: string,
): SeatMarksOf {
  const jackblack = useJackblackSeatMarks(
    bet?.modeId === "jackblack" ? bet : undefined,
    user,
    viewing,
  );
  const holdem = useHoldemSeatMarks(bet?.modeId === "holdem" ? bet : undefined, user);
  if (!bet) return () => NONE;
  if (bet.modeId === "jackblack") return jackblack;
  if (bet.modeId === "holdem") return holdem;
  return (userId) => pickSeatMarks(bet, userId);
}

/**
 * U2Pick and the sports modes: nothing while the bet is open or locked (picks stay off the seats), then a win glow
 * for everyone who picked the winning choice once it resolves.
 */
export function pickSeatMarks(bet: Bet, userId: string): SeatMarks {
  if (bet.status !== "SETTLED" || !bet.winningChoice) return NONE;
  const pick = bet.picks?.find((p) => p.userId === userId);
  return pick?.choice === bet.winningChoice ? { result: { key: bet.id, won: true } } : NONE;
}
