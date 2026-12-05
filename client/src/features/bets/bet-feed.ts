import { useRealtimeFeed, useRealtimeStatus } from "@/lib/realtime";
import { personalFeed, type Invalidation } from "@/lib/realtime-connection";

/** Fallback refresh for a live card game while the realtime connection is down (a reconnect refetches anyway). */
export const OFFLINE_POLL_MS = 4000;

/** Whether an invalidation on the personal feed covers this bet: its own change, or its table's bets as a whole. */
export function coversBet(event: Invalidation, bet: { id: string; tableId: string }): boolean {
  if (event.type === "bet.changed") return event.resourceId === bet.id;
  return event.type === "bets.changed" && event.tableId === bet.tableId;
}

/**
 * Calls `onChange` when this bet changes, from the personal feed (which carries every one of your tables' bet
 * changes), and says how often to poll: only while realtime is down. One feed for every ticket on screen, so a page
 * of live games doesn't open a subscription per ticket or poll while updates are flowing.
 */
export function useBetChanges(
  bet: { id: string; tableId: string },
  enabled: boolean,
  onChange: () => void,
): number | false {
  useRealtimeFeed(enabled ? personalFeed : null, (event) => {
    if (coversBet(event, bet)) onChange();
  });
  const live = useRealtimeStatus() === "live";
  return enabled && !live ? OFFLINE_POLL_MS : false;
}
