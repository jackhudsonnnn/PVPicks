import { useQuery, useQueryClient } from "@tanstack/react-query";
import { userKey } from "@/lib/query-keys";
import { useUser } from "@/features/people";
import { useBetChanges } from "./bet-feed";
import type { Bet } from "./api";
import { getCardGame, isCardMode } from "./card-game";

/**
 * The game as the viewer sees it, shared by the ticket, the felt, the seats and Details (one cache entry per bet,
 * whatever its mode). Refreshes with the bet's changes on the personal feed, and every few seconds while it's live
 * and realtime is down. Off for anything but a card game.
 */
/** What the hooks below follow while there's no bet: nothing (the query is off). */
const NO_BET = { id: "", tableId: "" };

export function useCardGame(bet: Bet | undefined, live: boolean, enabled = true) {
  const user = useUser();
  const stub = bet ?? NO_BET;
  const on = enabled && isCardMode(bet?.modeId);
  const key = userKey(user.id, "game", stub.id);
  const queryClient = useQueryClient();
  const poll = useBetChanges(stub, live && on, () => {
    void queryClient.invalidateQueries({ queryKey: key });
  });
  return useQuery({
    queryKey: key,
    queryFn: ({ signal }) => getCardGame(stub.id, signal),
    enabled: on,
    refetchInterval: poll,
  });
}

/** Whether a card game's state is still on its first load (the felt holds its middle until it's in). */
export function useCardGameLoading(bet: Bet) {
  // Not live: the stage's own `useCardGame` already follows the game's changes.
  return useCardGame(bet, false).isLoading;
}
