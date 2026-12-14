import type { Table } from "./api";

/** People who follow you, are not members yet and are not blocked: the ones a host can try to add. */
export function addableFollowers(
  table: Table,
  followerIds: string[],
  blockedIds: string[],
): string[] {
  return followerIds.filter((id) => !table.memberIds.includes(id) && !blockedIds.includes(id));
}

/** A points limit typed as whole points, in cents, or why it isn't one (0 to 21,474,836 whole points). */
export function parseLimit(text: string): { cents: number } | { problem: string } {
  const trimmed = text.trim();
  if (!/^\d+$/.test(trimmed)) return { problem: "Enter a whole number of points." };
  const points = Number(trimmed);
  if (points > 21474836) return { problem: "Use 0 to 21,474,836 points." };
  return { cents: points * 100 };
}
