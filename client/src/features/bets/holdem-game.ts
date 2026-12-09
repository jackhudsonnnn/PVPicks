import { useQuery, useQueryClient } from "@tanstack/react-query";
import { userKey } from "@/lib/query-keys";
import { useBetChanges } from "./bet-feed";
import type { Bet } from "./api";
import type { User } from "@/features/people";
import { getHoldemGame, holdemRulesFromConfig, type HoldemGame } from "./holdem";
import type { SeatMarks, SeatMarksOf } from "./seat-marks";

/**
 * The game as the viewer sees it, shared by the ticket, the felt and Details (one cache entry). Refreshes with the
 * bet's changes on the personal feed, and every few seconds while it's live and realtime is down.
 */
export function useHoldemGame(bet: Bet, user: User, live: boolean, enabled = true) {
  const key = userKey(user.id, "holdem", bet.id);
  const queryClient = useQueryClient();
  const poll = useBetChanges(bet, live && enabled, () => {
    void queryClient.invalidateQueries({ queryKey: key });
  });
  return useQuery({
    queryKey: key,
    queryFn: ({ signal }) => getHoldemGame(bet.id, signal),
    enabled,
    refetchInterval: poll,
    retry: false,
  });
}

/**
 * Each player's marks on the felt for a Hold'em game (`SeatMarks`): in a hand, the turn ring on whoever is acting, the
 * button, folded seats dimmed and each street bet as a chip; after a hand, and at the end of the game, each player's
 * result floating up. Your cards under your name, everyone's still in at a showdown; "Fold" or "All in" under the rest.
 * Nothing for anyone not in it, or while the join window is open.
 */
export function useHoldemSeatMarks(bet: Bet | undefined, user: User): SeatMarksOf {
  const live = !!bet && (bet.status === "ACTIVE" || bet.status === "PENDING");
  const data = useHoldemGame(bet ?? ({ id: "", tableId: "" } as Bet), user, live, !!bet).data;
  return holdemSeatMarks(
    data,
    bet ? holdemRulesFromConfig(bet.config ?? {}).decisionSec : 0,
    user.id,
  );
}

/** `useHoldemSeatMarks` from the game as read: `seconds` is the decision timer, `me` the viewer. */
export function holdemSeatMarks(
  data: HoldemGame | undefined,
  seconds: number,
  me?: string,
): SeatMarksOf {
  return (userId) => {
    if (!data?.order?.includes(userId)) return {};
    if (data.phase === "done")
      return { result: { key: "done", cents: data.totals?.[userId] ?? 0 } };
    if (data.phase === "results") {
      const last = data.history?.at(-1);
      if (!last) return {};
      const shown = last.shown[userId];
      return {
        dealer: last.buttonId === userId,
        result: { key: `hand-${last.number}`, cents: last.deltas[userId] ?? 0 },
        // At a showdown everyone still in shows, face up under their name.
        ...(shown
          ? { cards: { hands: [shown], big: true, under: true, label: last.handNames[userId] } }
          : {}),
      };
    }
    const seat = data.seats?.find((s) => s.userId === userId);
    if (data.phase !== "play" || !seat) return {};
    const marks: SeatMarks = { dealer: data.buttonId === userId, out: seat.folded };
    // Your hole cards face up under your name; nobody else's show until a showdown (owner decision, 2026-12-09).
    if (userId === me && data.me)
      marks.cards = { hands: [data.me.hole], big: true, under: true, label: data.me.handName };
    if (seat.folded) marks.tag = "Fold";
    else if (seat.allIn) marks.tag = "All in";
    if (data.toActId === userId) marks.turn = { deadline: data.deadline, seconds };
    // All in is always the whole stack (everyone starts each hand on the same one), so the tag says it all; the chip
    // beside it ran wide seats off the screen's edge.
    if (seat.committed > 0 && !seat.allIn) marks.betCents = seat.committed;
    return marks;
  };
}
