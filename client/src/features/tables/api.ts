import { z } from "zod";
import {
  BackendError,
  idSchema,
  idSegment,
  mutationRequest,
  read,
  request,
} from "@/lib/api-client";

const uuid = idSchema;

/** The sports modes and leagues a host can turn off at a table (Bet types), in the server's order. */
export const BET_TYPE_SPORTS_MODES = [
  "total_disaster",
  "give_and_take",
  "either_or",
  "prop_hunt",
  "king_of_the_hill",
  "scorcerer",
] as const;
export const BET_TYPE_LEAGUES = ["NBA", "NFL"] as const;
const sportsModesOff = z.array(z.enum(BET_TYPE_SPORTS_MODES)).max(BET_TYPE_SPORTS_MODES.length);
const leaguesOff = z.array(z.enum(BET_TYPE_LEAGUES)).max(BET_TYPE_LEAGUES.length);

const tableSchema = z.object({
  id: z.guid(),
  name: z.string(),
  emoji: z.string(),
  memberIds: z.array(z.guid()),
  hostIds: z.array(z.guid()).min(1),
  hostsOnlyBets: z.boolean(),
  u2pickEnabled: z.boolean(),
  /** Whether members can start new chat polls (existing polls stay open either way). */
  pollsEnabled: z.boolean(),
  /** Who may propose Jackblack here; hosts set it. */
  jackblackAccess: z.enum(["hosts", "everyone", "off"]),
  /** Who may propose Hold'em here; hosts set it. */
  holdemAccess: z.enum(["hosts", "everyone", "off"]),
  /** Sports modes a host turned off here (Bet types). */
  sportsModesOff,
  /** Leagues whose games a host turned off for sports bets here (Bet types). */
  leaguesOff,
  quickPicksEnabled: z.boolean(),
  quickPickSharing: z.boolean(),
  quickPickCode: z.string().optional(),
  disabledPermissions: z.record(
    z.string(),
    z.array(z.enum(["bets", "text", "react", "gifs", "polls"])),
  ),
});

/** `/tables/<id>`, and a person's id as a path segment (a malformed id is a 404 before any request). */
const tablePath = (tableId: string) => `/tables/${idSegment(tableId, "Table not found.")}`;
const personSegment = (userId: string) => idSegment(userId, "Person not found.");

export type Table = z.infer<typeof tableSchema>;
export type JackblackAccess = Table["jackblackAccess"];
export type HoldemAccess = Table["holdemAccess"];

/** Most tables one account can be in (enforced by the server). */
const TABLES_PER_USER = 100;

const tableSummarySchema = z.object({
  id: z.guid(),
  name: z.string(),
  emoji: z.string(),
  /** Whether you host it. */
  host: z.boolean(),
  /** Whether only hosts can start bets here. */
  hostsOnlyBets: z.boolean(),
  /** Sports modes and leagues a host turned off here, so the game page can grey the table. */
  sportsModesOff,
  leaguesOff,
  memberCount: z.number().int().min(1),
  /** The first few members by join order, for avatars; never the whole list. */
  memberPreview: z.array(z.guid()).max(4),
  /** Your own permissions a host turned off here. */
  myDisabledPermissions: z.array(z.enum(["bets", "text", "react", "gifs", "polls"])),
  /** When the most recent bet here was proposed; absent before the first one. */
  lastBetAt: z.string().datetime({ offset: true }).optional(),
  /** When you joined: the order's fallback for a table with no bets since. */
  joinedAt: z.string().datetime({ offset: true }),
});

/** One of your tables in a list (Home, the sidebar, tickets). `getTable` has the whole table. */
export type TableSummary = z.infer<typeof tableSummarySchema>;

/** What a ticket shows about its table. Both a whole table and a summary have it. */
export type TableRef = Pick<Table, "id" | "name" | "emoji">;

/** Whether you can bet at a table, from either the whole table or your summary of it. */
export function canBetAt(table: Table | TableSummary, userId: string): boolean {
  return "myDisabledPermissions" in table
    ? !table.myDisabledPermissions.includes("bets")
    : !table.disabledPermissions[userId]?.includes("bets");
}

/** Your tables (at most 100), most recent activity first. */
export async function listTables(signal?: AbortSignal): Promise<TableSummary[]> {
  return read(
    await request("/tables", signal ? { signal } : undefined),
    z.array(tableSummarySchema).max(TABLES_PER_USER),
  );
}

export async function getTable(id: string, signal?: AbortSignal): Promise<Table> {
  if (!uuid.safeParse(id).success) throw new BackendError("Table not found.", 404);
  return read(
    await request(`/tables/${encodeURIComponent(id)}`, signal ? { signal } : undefined),
    tableSchema,
  );
}

const outcomeSchema = z.object({
  userId: uuid,
  outcome: z.enum(["added", "invited", "not_added"]),
});
const archiveSchema = z.object({
  id: uuid,
  name: z.string(),
  emoji: z.string(),
  archivedAt: z.string().datetime({ offset: true }),
  expiresAt: z.string().datetime({ offset: true }),
});

const cents = z.union([z.number().int().safe(), z.bigint()]).transform((value) => BigInt(value));
const balanceSchema = z.object({ userId: uuid, balanceCents: cents, unsettledCents: cents });
const memberBalanceSchema = balanceSchema.extend({
  tickets: z.array(
    z.object({
      betId: uuid,
      mode: z.string(),
      question: z.string(),
      choice: z.string().optional(),
      loseCents: cents.refine((value) => value <= 0n),
      winCents: cents.refine((value) => value >= 0n),
    }),
  ),
});

export type MemberOutcome = z.infer<typeof outcomeSchema>;
/**
 * A member's points at a table. `balanceCents` is their balance: unsettled results minus everything in play (it
 * assumes every pending ticket loses). `unsettledCents` is only the resolved part, what the next host settle moves.
 */
export type TableBalance = z.infer<typeof balanceSchema>;
/** One member's balance with each ticket in play: what it adds if it loses (already in the balance) or wins. */
type MemberBalance = z.infer<typeof memberBalanceSchema>;
export type BalanceTicket = MemberBalance["tickets"][number];
type TableArchive = z.infer<typeof archiveSchema>;
export type Permission = "bets" | "text" | "react" | "gifs" | "polls";

/** Creates a table; requested members are added, invited or not added according to their preferences. */
export async function createTable(
  input: { name: string; emoji: string; memberIds: string[] },
  key: string,
): Promise<{ tableId: string; outcomes: MemberOutcome[] }> {
  const result = await read(
    await mutationRequest("/tables", "POST", key, input),
    z.object({ table: tableSchema, outcomes: z.array(outcomeSchema) }),
  );
  return { tableId: result.table.id, outcomes: result.outcomes };
}

export async function updateTableProfile(
  tableId: string,
  change: { name?: string; emoji?: string },
  key: string,
) {
  await mutationRequest(tablePath(tableId), "PATCH", key, change);
}

export async function updateTableSettings(
  tableId: string,
  change: {
    hostsOnlyBets?: boolean;
    u2pickEnabled?: boolean;
    pollsEnabled?: boolean;
    jackblackAccess?: JackblackAccess;
    holdemAccess?: HoldemAccess;
    sportsModesOff?: Table["sportsModesOff"];
    leaguesOff?: Table["leaguesOff"];
  },
  key: string,
) {
  await mutationRequest(`${tablePath(tableId)}/settings`, "PATCH", key, change);
}

export async function deleteTable(tableId: string, key: string) {
  await mutationRequest(tablePath(tableId), "DELETE", key);
}

export async function addMembers(
  tableId: string,
  userIds: string[],
  key: string,
): Promise<MemberOutcome[]> {
  return read(
    await mutationRequest(`${tablePath(tableId)}/members`, "POST", key, { userIds }),
    z.array(outcomeSchema),
  );
}

export async function removeMember(tableId: string, userId: string, key: string) {
  await mutationRequest(`${tablePath(tableId)}/members/${personSegment(userId)}`, "DELETE", key);
}

export async function setHost(tableId: string, userId: string, host: boolean, key: string) {
  await mutationRequest(
    `${tablePath(tableId)}/hosts/${personSegment(userId)}`,
    host ? "PUT" : "DELETE",
    key,
  );
}

export async function setPermission(
  tableId: string,
  userId: string,
  permission: Permission,
  enabled: boolean,
  key: string,
) {
  await mutationRequest(
    `${tablePath(tableId)}/members/${personSegment(userId)}/permissions`,
    "PUT",
    key,
    {
      permission,
      enabled,
    },
  );
}

export async function listArchives(signal?: AbortSignal): Promise<TableArchive[]> {
  return read(
    await request("/tables/archives", signal ? { signal } : undefined),
    z.array(archiveSchema),
  );
}

/**
 * How many resolved bets at the table wait for points settlement, for the host's Settle panel. The live bet list
 * carries only the newest of them, so the count comes from the server.
 */
export async function getPointsSettlement(
  tableId: string,
  signal?: AbortSignal,
): Promise<{ waitingBets: number }> {
  if (!uuid.safeParse(tableId).success) throw new BackendError("Table not found.", 404);
  return read(
    await request(
      `/tables/${encodeURIComponent(tableId)}/points-settlement`,
      signal ? { signal } : undefined,
    ),
    z.object({ waitingBets: z.number().int().min(0) }),
  );
}

export async function listTableBalances(
  tableId: string,
  signal?: AbortSignal,
): Promise<TableBalance[]> {
  if (!uuid.safeParse(tableId).success) throw new BackendError("Table not found.", 404);
  return read(
    await request(
      `/tables/${encodeURIComponent(tableId)}/balances`,
      signal ? { signal } : undefined,
    ),
    z.array(balanceSchema),
  );
}

export async function getMemberBalance(
  tableId: string,
  memberId: string,
  signal?: AbortSignal,
): Promise<MemberBalance> {
  if (!uuid.safeParse(tableId).success || !uuid.safeParse(memberId).success)
    throw new BackendError("Table not found.", 404);
  const balance = await read(
    await request(
      `/tables/${encodeURIComponent(tableId)}/members/${encodeURIComponent(memberId)}/balance`,
      signal ? { signal } : undefined,
    ),
    memberBalanceSchema,
  );
  if (balance.userId !== memberId)
    throw new BackendError("The backend returned an unexpected response.");
  return balance;
}

/** Your balance across every table plus the net of your open settle-ups. */
export async function getMyBalance(signal?: AbortSignal): Promise<bigint> {
  const body = await read(
    await request("/me/balance", signal ? { signal } : undefined),
    z.object({ balanceCents: cents }),
  );
  return body.balanceCents;
}

export async function setQuickPicksEnabled(tableId: string, enabled: boolean, key: string) {
  await mutationRequest(`${tablePath(tableId)}/quick-picks`, "PUT", key, { enabled });
}

export async function setQuickPickSharing(tableId: string, sharing: boolean, key: string) {
  await mutationRequest(
    `${tablePath(tableId)}/quick-picks/share`,
    sharing ? "POST" : "DELETE",
    key,
  );
}

/** A new code; old subscribers are disconnected. */
export async function rotateQuickPickCode(tableId: string, key: string): Promise<string> {
  return (
    await read(
      await mutationRequest(`${tablePath(tableId)}/quick-picks/rotate`, "POST", key),
      z.object({ code: z.string().regex(/^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$/) }),
    )
  ).code;
}

/** Members of the table whose username contains `query`, by username, 50 at a time. */
export async function searchTableMembers(
  tableId: string,
  query: string,
  cursor: string | null,
  signal?: AbortSignal,
): Promise<{ items: string[]; nextCursor: string | null }> {
  const params = new URLSearchParams({ q: query });
  if (cursor) params.set("cursor", cursor);
  return read(
    await request(`${tablePath(tableId)}/members?${params}`, signal ? { signal } : undefined),
    z.object({ items: z.array(uuid).max(50), nextCursor: z.string().nullable() }),
  );
}
