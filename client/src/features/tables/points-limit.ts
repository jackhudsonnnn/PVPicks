import { keys } from "@/lib/query-keys";
import { formatPoints } from "@/features/settlements";

/** "50.00 points", or "No limit". */
export const limitLabel = (cents: number | null) =>
  cents === null ? "No limit" : `${formatPoints(BigInt(cents))} points`;

/** Where your limits at a table are cached: under its bets, so every bet change refreshes the room left. */
export const myPointsLimitKey = (userId: string, tableId: string) => [
  ...keys.tableBets(userId, tableId),
  "points-limit",
];
