import type { Table } from "./api";

/** People who follow you, are not members yet and are not blocked: the ones a host can try to add. */
export function addableFollowers(
  table: Table,
  followerIds: string[],
  blockedIds: string[],
): string[] {
  return followerIds.filter((id) => !table.memberIds.includes(id) && !blockedIds.includes(id));
}

/**
 * Whole points typed into a field ("1,000" too), in cents, or null when it isn't a whole number. The server checks
 * the range and words the refusal.
 */
export function wholePointsCents(text: string): number | null {
  const trimmed = text.trim().replace(/,/g, "");
  if (!/^\d{1,9}$/.test(trimmed)) return null;
  return Number(trimmed) * 100;
}
