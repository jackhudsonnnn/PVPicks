import { useQuery, type Query } from "@tanstack/react-query";
import { keys } from "@/lib/query-keys";
import { listMyBets } from "./api";

/**
 * Which "my-bets" queries a bet change at one of your tables makes stale: all of them except a "you have tickets"
 * that already said yes. A bet change can add a ticket but never take one away (leaving or losing a table is
 * `tables.changed`, which refreshes them all), so at a busy table each change refetches one query fewer.
 */
export function staleAfterBetChange(query: Query): boolean {
  const key = query.queryKey;
  if (key.length !== 4 || key[3] !== "any" || key[2] !== "my-bets") return true;
  const page: unknown = query.state.data;
  if (page === undefined) return true;
  return typeof page === "object" && page !== null && "items" in page && Array.isArray(page.items)
    ? page.items.length === 0
    : true;
}

/**
 * Whether there's at least one ticket (a bet at one of your tables) to show on the Tickets page: one bet from
 * `GET /me/bets?limit=1`. Unknown counts as yes, so the Tickets links don't flash disabled while it loads or after
 * an error. Lives under the "my-bets" key, so anything that refreshes your bets refreshes this too.
 */
export function useHasTickets(userId: string): boolean {
  const query = useQuery({
    queryKey: keys.myBets(userId, "any"),
    queryFn: ({ signal }) => listMyBets({ limit: 1 }, signal),
  });
  return query.data ? query.data.items.length > 0 : true;
}
