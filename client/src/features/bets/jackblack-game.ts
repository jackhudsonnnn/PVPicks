import { useQuery, useQueryClient } from "@tanstack/react-query";
import { userKey } from "@/lib/query-keys";
import { useBetChanges } from "./bet-feed";
import type { Bet } from "./api";
import type { User } from "@/features/people";
import {
  getJackblackGame,
  rulesFromConfig,
  type JackblackGame,
  type JackblackHand,
} from "./jackblack";
import type { SeatMarks, SeatMarksOf } from "./seat-marks";

/**
 * The game as the viewer sees it, shared by the ticket, the felt and Details (one cache entry). Refreshes with the
 * bet's changes on the personal feed, and every few seconds while it's live and realtime is down.
 */
export function useJackblackGame(bet: Bet, user: User, live: boolean, enabled = true) {
  const key = userKey(user.id, "jackblack", bet.id);
  const queryClient = useQueryClient();
  const poll = useBetChanges(bet, live && enabled, () => {
    void queryClient.invalidateQueries({ queryKey: key });
  });
  return useQuery({
    queryKey: key,
    queryFn: ({ signal }) => getJackblackGame(bet.id, signal),
    enabled,
    refetchInterval: poll,
    retry: false,
  });
}

export const RESULT: Record<NonNullable<JackblackHand["result"]>, string> = {
  win: "Win",
  blackjack: "Blackjack!",
  push: "Push",
  lose: "Lose",
  bust: "Bust",
};

/** A hand's value as a label: "Bust", "Blackjack", "soft 17" or "17". */
export function handLabel(hand: JackblackHand, split: boolean) {
  if (hand.result) return RESULT[hand.result];
  if (hand.total > 21) return "Bust";
  if (hand.cards.length === 2 && hand.total === 21 && !split) return "Blackjack";
  return hand.soft && hand.total < 21 ? `soft ${hand.total}` : String(hand.total);
}

/**
 * Each player's marks on the felt for a Jackblack game (`SeatMarks`): in a round, the turn ring on whoever is acting
 * (the dealer too, when it's theirs), the round's dealer, seats with every hand bust dimmed and each seat's stake as a
 * chip; everyone's cards (owner decision, 2026-12-08): the dealer's hand in front of the dealer, each player's hands
 * under their name with their totals (yours bigger); after a round, and at the end of the game, each player's result
 * floating up. Nothing for anyone not in it, or while the join window is open.
 */
export function useJackblackSeatMarks(bet: Bet | undefined, user: User): SeatMarksOf {
  const live = !!bet && (bet.status === "ACTIVE" || bet.status === "PENDING");
  const data = useJackblackGame(bet ?? ({ id: "", tableId: "" } as Bet), user, live, !!bet).data;
  return jackblackSeatMarks(data, bet ? rulesFromConfig(bet.config ?? {}).decisionSec : 0, user.id);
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

/** `useJackblackSeatMarks` from the game as read: `seconds` is the decision timer, `me` the viewer. */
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
    const shared: SeatMarks = dealer
      ? {
          dealer,
          cards: {
            hands: [table.dealer],
            big: true,
            label:
              table.dealerTotal === undefined
                ? undefined
                : table.dealerTotal > 21
                  ? "Bust"
                  : String(table.dealerTotal),
          },
        }
      : seat && seat.hands.length > 0
        ? {
            cards: {
              hands: seat.hands.map((h) => h.cards),
              big: userId === me,
              under: true,
              label: seat.hands.map((h) => handLabel(h, seat.hands.length > 1)).join(" · "),
            },
          }
        : {};
    if (data.phase === "results") {
      const last = data.history!.at(-1)!;
      const cents = dealer ? last.dealerDeltaCents : (seat?.deltaCents ?? 0);
      return { ...shared, result: { key: `round-${last.number}`, cents } };
    }
    const marks: SeatMarks = { ...shared };
    const acting = data.phase === "play" ? data.turnId : data.dealerId;
    if (acting === userId) marks.turn = { deadline: data.deadline, seconds };
    if (seat) {
      marks.out = seat.hands.every((h) => h.result === "bust" || h.total > 21);
      const stake = seat.hands.reduce((sum, h) => sum + h.stakeCents, 0);
      if (stake > 0) marks.betCents = stake;
    }
    return marks;
  };
}
