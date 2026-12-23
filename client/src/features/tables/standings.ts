import { keys } from "@/lib/query-keys";
import type { Standing } from "@/features/tables/api";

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
