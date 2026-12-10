import { useQuery } from "@tanstack/react-query";
import type { User } from "@/features/people";
import { tickerStatus, useTicker, type TickerGame } from "@/features/sports";
import { getBetLiveStats, type Bet } from "./api";
import { scoreLine } from "./sports-model";

/** Refresh while the game is live: stats arrive every few seconds, scores every 15. */
const LIVE_REFRESH_MS = 15_000;

/**
 * What a sports bet follows (a score, a margin, each player's stat) when proposed, at lock and now; the live widgets
 * on the ticket and the felt, and Details, share it. It stops refreshing once the game isn't live or the bet is
 * called.
 */
export function useBetLiveStats(betId: string, enabled = true) {
  return useQuery({
    queryKey: ["bet-live", betId],
    queryFn: ({ signal }) => getBetLiveStats(betId, signal),
    enabled,
    retry: false,
    refetchInterval: (query) =>
      query.state.data?.status === "LIVE" && !query.state.data.closed ? LIVE_REFRESH_MS : false,
  });
}

/** The bet's game from the score strip; undefined for a bet without one (or once the strip drops it). */
export function useBetGame(bet: Bet, user: User): TickerGame | undefined {
  const ticker = useTicker(user.id);
  return bet.gameId ? ticker.data?.find((g) => g.id === bet.gameId) : undefined;
}

/** The bet's game as one line ("NYK 98 at BOS 101, Q4 1:22"), for a ticket's header. */
export function useBetScoreLine(bet: Bet, user: User): string | undefined {
  const game = useBetGame(bet, user);
  return game ? scoreLine(game, tickerStatus(game)) : undefined;
}
