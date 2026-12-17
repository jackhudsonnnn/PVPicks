import type { Bet } from "./api";
import { useUser } from "@/features/people";
import { cardRules, gameOf } from "./card-game";
import { useCardGame } from "./use-card-game";
import { holdemSeatMarks } from "./holdem-game";
import { jackblackSeatMarks } from "./jackblack-game";

/**
 * What a seat on the table's felt shows about the focused bet, as data (owner decisions, 2026-12-08 and 2026-12-09).
 * The felt draws the same marks the same way for every mode; each mode only says which ones a player gets. A pick
 * shows on its seat only once the bet locks, as its `side` (`docs/site/frontend.md`, "Table page").
 */
export interface SeatMarks {
  /** It's their move: the ring around their picture drains toward `deadline` over `seconds` (none: no timer). */
  turn?: { deadline: string | undefined; seconds: number };
  /** Out of the hand (folded, or every hand bust): the seat dims. */
  out?: boolean;
  /** Deals this round, or holds the button: a "D" badge. */
  dealer?: boolean;
  /** What they have in right now (Hold'em's points this betting round), as a chip under their name. */
  betCents?: number;
  /**
   * A result to show once, when `key` is new: `cents` floats up from the seat as +/− and fades (card games); `won`
   * alone gives the seat a short win glow (picks).
   */
  result?: { key: string; cents?: number; won?: boolean };
  /**
   * The seat's cards, one list per hand ("??" face down): in front of the seat, between it and the middle, or `under`
   * its name beside the points chip (your own Hold'em hole cards and Jackblack hands; everyone's at a Hold'em
   * showdown). `big` for yours; `label` (what they make) under them, or `badges`, one per hand, on each hand's
   * last card (your Jackblack totals).
   */
  cards?: {
    hands: string[][];
    big?: boolean;
    under?: boolean;
    label?: string | undefined;
    badges?: string[];
    /** With a split being played (your Jackblack hands), the hand in play: it glows and the other dims. */
    playing?: number | undefined;
  };
  /** A word under the name when the seat shows no cards: a Jackblack total, Hold'em's "Fold" or "All in". */
  tag?: string;
  /**
   * A locked pick's side, under the name: shorter at the felt's compact look, left off at the tight one (the win glow
   * still shows who won).
   */
  side?: string;
  /** A pill under the seat's name (beside your picture at the bottom seat): Jackblack's "2x" once a double or the split raises the stake. */
  pill?: string;
}

/** The marks for one player of the focused bet. */
export type SeatMarksOf = (userId: string) => SeatMarks;

const NONE: SeatMarks = {};

/**
 * Each player's marks for the focused bet: a card game's from its game (the same cache as its ticket; idle for a
 * pick bet), a pick bet's from the bet. A new card game adds its marks here; a new pick mode needs nothing.
 */
export function useSeatMarks(bet: Bet | undefined): SeatMarksOf {
  const user = useUser();
  const live = !!bet && (bet.status === "ACTIVE" || bet.status === "PENDING");
  const game = useCardGame(bet, live).data;
  if (!bet) return () => NONE;
  const seconds = cardRules(bet).decisionSec;
  if (bet.modeId === "jackblack")
    return jackblackSeatMarks(gameOf(game, "jackblack"), seconds, user.id);
  if (bet.modeId === "holdem") return holdemSeatMarks(gameOf(game, "holdem"), seconds, user.id);
  return (userId) => pickSeatMarks(bet, userId);
}

/**
 * U2Pick and the sports modes: nothing while the bet is open (picks stay hidden), then each player's `side` once
 * it locks (the server sends `picks` from then on), and a win glow for everyone on the winning side once it resolves.
 */
export function pickSeatMarks(bet: Bet, userId: string): SeatMarks {
  if (bet.status !== "PENDING" && bet.status !== "SETTLED") return NONE;
  const pick = bet.picks?.find((p) => p.userId === userId);
  if (!pick) return NONE;
  const won = bet.status === "SETTLED" && pick.choice === bet.winningChoice;
  return won ? { side: pick.choice, result: { key: bet.id, won: true } } : { side: pick.choice };
}
