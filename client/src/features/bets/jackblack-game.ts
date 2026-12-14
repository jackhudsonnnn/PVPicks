import { type JackblackGame, type JackblackHand } from "./jackblack";
import type { SeatMarks, SeatMarksOf } from "./seat-marks";

export const RESULT: Record<NonNullable<JackblackHand["result"]>, string> = {
  win: "Win",
  blackjack: "Blackjack!",
  push: "Push",
  lose: "Lose",
  bust: "Bust",
};

/**
 * With a split being played, which hand it is (the server's `current`); undefined for one hand, or once the seat is
 * done. That hand glows and the other dims, wherever a split shows (owner decision, 2026-12-14).
 */
export function playingHand(hands: JackblackHand[]) {
  if (hands.length < 2) return undefined;
  const index = hands.findIndex((hand) => hand.current);
  return index < 0 ? undefined : index;
}

/** The look of a hand in a split being played: the one in play glows, the other waits dimmed. */
export function splitHandLook(index: number, playing: number | undefined) {
  if (playing === undefined) return "";
  return index === playing
    ? "rounded-md ring-2 ring-primary shadow-[0_0_14px_-2px_var(--color-primary)]"
    : "opacity-45";
}

/** A hand's value as a label: "Bust", "Blackjack", "soft 17" or "17". */
export function handLabel(hand: JackblackHand, split: boolean) {
  if (hand.result) return RESULT[hand.result];
  if (hand.total > 21) return "Bust";
  if (hand.cards.length === 2 && hand.total === 21 && !split) return "Blackjack";
  return hand.soft && hand.total < 21 ? `soft ${hand.total}` : String(hand.total);
}

/** The round on the felt: the one being played, or the one just finished during the results beat. */
export function jackblackTable(data: JackblackGame | undefined) {
  if (data?.phase === "play" || data?.phase === "dealer")
    return {
      dealerId: data.dealerId,
      dealer: data.dealer ?? [],
      dealerTotal: data.dealerTotal,
      seats: data.seats ?? [],
    };
  const last = data?.phase === "results" ? data.history?.at(-1) : undefined;
  if (!last) return undefined;
  return { ...last, dealerTotal: last.dealerTotal as number | undefined };
}

/**
 * Each player's marks on the felt for a Jackblack game (`SeatMarks`; owner decision, 2026-12-09): in a round, the turn
 * ring on whoever is acting (the dealer too, when it's theirs), the round's dealer badge, seats with every hand bust
 * dimmed; your own hands under your name with each total on its last card, everyone else's total as a tag (their
 * cards, and the dealer's, show in the middle: `JackblackStage`); a "2x" pill on the felt in front of a seat that a
 * double or the split put above the wager.
 * After a round, and at the end of the game, each player's result floating up. Nothing for anyone not in it, or while
 * the join window is open.
 * `seconds` is the decision timer, `me` the viewer.
 */
export function jackblackSeatMarks(
  data: JackblackGame | undefined,
  seconds: number,
  me?: string,
): SeatMarksOf {
  const table = jackblackTable(data);
  return (userId) => {
    if (!data?.order?.includes(userId)) return {};
    if (data.phase === "done")
      return { result: { key: "done", cents: data.totals?.[userId] ?? 0 } };
    if (!table) return {};
    const dealer = table.dealerId === userId;
    const seat = table.seats.find((s) => s.userId === userId);
    const shared: SeatMarks = dealer ? { dealer } : {};
    if (seat && seat.hands.length > 0) {
      const split = seat.hands.length > 1;
      if (userId === me)
        shared.cards = {
          hands: seat.hands.map((h) => h.cards),
          big: true,
          under: true,
          badges: seat.hands.map((h) => handLabel(h, split)),
          playing: playingHand(seat.hands),
        };
      // A split's totals with a comma ("20, 19"; owner decision, 2026-12-09).
      else shared.tag = seat.hands.map((h) => handLabel(h, split)).join(", ");
      // The wager is the same for everyone, so it shows only as how many wagers a double or the split puts in, under
      // the seat's name with its totals (owner decisions, 2026-12-09).
      const wagers = seat.hands.reduce((n, h) => n + (h.doubled ? 2 : 1), 0);
      if (wagers > 1) shared.pill = `${wagers}x`;
    }
    if (data.phase === "results") {
      const last = data.history!.at(-1)!;
      const cents = dealer ? last.dealerDeltaCents : (seat?.deltaCents ?? 0);
      return { ...shared, result: { key: `round-${last.number}`, cents } };
    }
    const marks: SeatMarks = { ...shared };
    const acting = data.phase === "play" ? data.turnId : data.dealerId;
    if (acting === userId) marks.turn = { deadline: data.deadline, seconds };
    if (seat) marks.out = seat.hands.every((h) => h.result === "bust" || h.total > 21);
    return marks;
  };
}
