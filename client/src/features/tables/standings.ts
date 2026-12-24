import { useInfiniteQuery } from "@tanstack/react-query";
import { keys } from "@/lib/query-keys";
import { listSettles, type Standing } from "@/features/tables/api";
import { useUser } from "@/features/people";

/**
 * Where a table's standings are cached: beside the table (not under it, which refreshes with `exact`), so the
 * table's realtime "changed" event refreshes them explicitly (a Settle table, a tick, someone leaving).
 */
export const standingsKey = (userId: string, tableId: string, ...parts: string[]) => [
  ...keys.table(userId, tableId),
  "standings",
  ...parts,
];

/** What recorded a standing, as the lists say it. */
export const STANDING_REASONS: Record<Standing["reason"], string> = {
  settle: "Table settled",
  left: "Left",
  removed: "Removed",
  closed: "Table deleted",
};

/** Past settles from the server, 20 a page, with whether the viewer can settle now (the first page says). */
export function useSettles(tableId: string) {
  const user = useUser();
  return useInfiniteQuery({
    queryKey: standingsKey(user.id, tableId, "settles"),
    queryFn: ({ pageParam, signal }) => listSettles(tableId, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}
