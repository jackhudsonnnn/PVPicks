/**
 * Every query for the signed-in user lives under ["backend-tables", userId, ...], so signing out clears all of
 * it and realtime invalidations can target one user's data.
 */
export const tablesKey = ["backend-tables"] as const;

/** The signed-in account (`GET /me`); refetched when your profile changes. */
export const sessionKey = ["backend-session"] as const;

/** A key under the user's scope. Use it directly for a query only one module reads; shared ones are named below. */
export function userKey(userId: string, ...parts: string[]) {
  return [...tablesKey, userId, ...parts];
}

/** Keys that more than one module reads or refreshes, so they can't drift apart. */
export const keys = {
  /** Your tables (`GET /tables`). */
  tables: (userId: string) => userKey(userId, "list"),
  /** Tables you've left or that were deleted, for their names on old tickets. */
  archives: (userId: string) => userKey(userId, "archives"),
  /** Everything about one table; refreshing it reloads the table page. */
  table: (userId: string, tableId: string) => userKey(userId, tableId),
  /** One table's bets, with its balances and points settlement under it. */
  tableBets: (userId: string, tableId: string) => userKey(userId, tableId, "bets"),
  /** Your tickets across tables; the lists below it each add their own parts. */
  myBets: (userId: string, ...parts: string[]) => userKey(userId, "my-bets", ...parts),
  /** Settle-ups and receipts. */
  settlements: (userId: string, ...parts: string[]) => userKey(userId, "settlements", ...parts),
  /** One person's profile, shared by every name and avatar. */
  profile: (userId: string, personId: string) => userKey(userId, "profile", personId),
  /** The score strip. */
  ticker: (userId: string) => userKey(userId, "ticker"),
};
