import type { Table } from "./api";

/** People who follow you, are not members yet and are not blocked: the ones a host can try to add. */
export function addableFollowers(
  table: Table,
  followerIds: string[],
  blockedIds: string[],
): string[] {
  return followerIds.filter((id) => !table.memberIds.includes(id) && !blockedIds.includes(id));
}
