import { useQuery, useQueryClient } from "@tanstack/react-query";
import { userKey } from "@/lib/query-keys";
import type { User } from "@/features/people";
import { useBetChanges } from "./bet-feed";
import type { Bet } from "./api";
import { getCardGame, isCardMode } from "./card-game";

/**
 * The game as the viewer sees it, shared by the ticket, the felt, the seats and Details (one cache entry per bet,
 * whatever its mode). Refreshes with the bet's changes on the personal feed, and every few seconds while it's live
 * and realtime is down. Off for anything but a card game.
 */
export function useCardGame(bet: Bet | undefined, user: User, live: boolean, enabled = true) {
  const stub = bet ?? ({ id: "", tableId: "" } as Bet);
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
    retry: false,
  });
}

/** Whether a card game's state is still on its first load (the felt holds its middle until it's in). */
export function useCardGameLoading(bet: Bet, user: User) {
  // Not live: the stage's own `useCardGame` already follows the game's changes.
  return useCardGame(bet, user, false).isLoading;
}
