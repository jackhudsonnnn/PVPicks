import { useQuery, type Query } from "@tanstack/react-query";
import { userKey } from "@/lib/query-keys";
import { listMyBets, type BetPage } from "./api";

/**
 * Whether there's at least one ticket (a bet at one of your tables) to show on the Tickets page: one bet from
 * `GET /me/bets?limit=1`. Unknown counts as yes, so the Tickets links don't flash disabled while it loads or after
 * an error. Lives under the "my-bets" key, so anything that refreshes your bets refreshes this too.
 */
const hasTicketsKey = (userId: string) => userKey(userId, "my-bets", "any");

/**
 * Which "my-bets" queries a bet change at one of your tables makes stale: all of them except a "you have tickets"
 * that already said yes. A bet change can add a ticket but never take one away (leaving or losing a table is
 * `tables.changed`, which refreshes them all), so at a busy table each change refetches one query fewer.
 */
export function staleAfterBetChange(query: Query): boolean {
  const key = query.queryKey;
  if (key.length !== 4 || key[3] !== "any" || key[2] !== "my-bets") return true;
  const page = query.state.data as BetPage | undefined;
  return !page || page.items.length === 0;
}

export function useHasTickets(userId: string): boolean {
  const query = useQuery({
    queryKey: hasTicketsKey(userId),
    queryFn: ({ signal }) => listMyBets({ limit: 1 }, signal),
    retry: false,
  });
  return query.data ? query.data.items.length > 0 : true;
}
