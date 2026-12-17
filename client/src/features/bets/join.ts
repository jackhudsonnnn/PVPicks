import type { Bet } from "./api";
import type { BetActions } from "./components/bet-controls";
import { secondsLeft } from "./ticket-model";
import { useNow } from "@/lib/use-now";
import { isCardMode } from "./card-game";

type BetIntent = Parameters<BetActions["start"]>[0];

/**
 * Whether you can still join the focused bet from the felt: the server's `viewerCanJoin` (a pick you haven't made, or
 * a free seat in a card game you're not in, at a table where you may bet), until its join window runs out.
 */
export function useCanJoin(bet: Bet | undefined) {
  const open = bet?.status === "ACTIVE" && bet.viewerCanJoin;
  const now = useNow(open);
  return !!bet && open && secondsLeft(bet, now) > 0;
}

/**
 * How Join joins a bet: a card game takes a seat directly; a pick bet has no join of its own (you're in once you pick
 * a side on the felt), so null: the felt shows no Join button for it.
 */
export function joinIntent(bet: Bet): BetIntent | null {
  return isCardMode(bet.modeId)
    ? { kind: "seat", tableId: bet.tableId, betId: bet.id, join: true }
    : null;
}
