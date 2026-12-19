import { useEffect, useRef } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useUser } from "@/features/people";
import { useRealtimeFeed } from "@/lib/realtime";
import { tickerFeed } from "@/lib/realtime-connection";
import { userKey } from "@/lib/query-keys";
import { tickerStatus, useTicker, type TickerGame } from "@/features/sports";
import { getBetLiveStats, type Bet } from "./api";
import { scoreLine } from "./sports-model";

/** A backstop while the game is live, for a missed `game.changed` (realtime delivery is best effort). */
const LIVE_BACKSTOP_MS = 60_000;
/**
 * One poll can change a game's score, stats and plays a moment apart, each its own `game.changed`: refetch at most
 * this often, with a trailing refetch so the last change always shows.
 */
export const GAME_CHANGE_SPACING_MS = 2_000;

/**
 * What a sports bet follows (a score, a margin, each player's stat) when proposed, at lock and now; the live widgets
 * on the ticket and the felt, and Details, share it. Until the bet is called it refetches whenever the realtime feed
 * says its game changed, and while the game is live also once a minute as a backstop.
 */
export function useBetLiveStats(betId: string, enabled = true) {
  const user = useUser();
  const queryClient = useQueryClient();
  // Under your key: members-only data, cleared when you sign out.
  const queryKey = userKey(user.id, "bet-live", betId);
  const query = useQuery({
    queryKey,
    queryFn: ({ signal }) => getBetLiveStats(betId, signal),
    enabled,
    refetchInterval: (query) =>
      query.state.data?.status === "LIVE" && !query.state.data.closed ? LIVE_BACKSTOP_MS : false,
  });
  // Followed until the bet is called, so tip-off shows up too, not only changes during play.
  const following = enabled && query.data && !query.data.closed ? query.data.gameId : null;
  const lastRefetch = useRef(0);
  const trailing = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(
    () => () => {
      if (trailing.current !== null) clearTimeout(trailing.current);
    },
    [],
  );
  useRealtimeFeed(following === null ? null : tickerFeed, (event) => {
    if (event.type !== "game.changed" || event.gameId !== following || trailing.current !== null)
      return;
    const refetch = () => {
      trailing.current = null;
      lastRefetch.current = Date.now();
      // Several widgets follow the same bet (the felt, Details): they share one refetch.
      void queryClient.invalidateQueries({ queryKey, exact: true }, { cancelRefetch: false });
    };
    const wait = lastRefetch.current + GAME_CHANGE_SPACING_MS - Date.now();
    if (wait <= 0) refetch();
    else trailing.current = setTimeout(refetch, wait);
  });
  return query;
}

/**
 * The bet's game from the score strip (undefined for a bet without one, or once the strip drops it), and whether the
 * strip is still on its first load for a bet that has one.
 */
export function useBetGame(bet: Bet): { game: TickerGame | undefined; loading: boolean } {
  const user = useUser();
  const ticker = useTicker(user.id);
  if (!bet.gameId) return { game: undefined, loading: false };
  return { game: ticker.data?.find((g) => g.id === bet.gameId), loading: ticker.isLoading };
}

/** The bet's game as one line ("NYK 98 at BOS 101, Q4 1:22"), for a ticket's header. */
export function useBetScoreLine(bet: Bet): string | undefined {
  const { game } = useBetGame(bet);
  return game ? scoreLine(game, tickerStatus(game)) : undefined;
}
