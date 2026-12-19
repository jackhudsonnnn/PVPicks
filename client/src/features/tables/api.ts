import { z } from "zod";
import {
  idSchema,
  idSegment,
  mutationRequest,
  read,
  request,
  unexpectedResponse,
} from "@/lib/api-client";
import type { AllParse, ParsesSpec, Spec } from "@/lib/api-spec";

const uuid = idSchema;

/** The sports modes and leagues a host can turn off at a table (Bet types), in the server's order. */
export const BET_TYPE_SPORTS_MODES = [
  "spreads",
  "totals",
  "player_props",
  "king_of_the_hill",
  "next_score",
  "predict_drive",
] as const;
export const BET_TYPE_LEAGUES = ["NBA", "NFL"] as const;
const sportsModesOff = z.array(z.enum(BET_TYPE_SPORTS_MODES)).max(BET_TYPE_SPORTS_MODES.length);
const leaguesOff = z.array(z.enum(BET_TYPE_LEAGUES)).max(BET_TYPE_LEAGUES.length);

const choiceSchema = z.object({
  id: z.string(),
  available: z.boolean(),
  reason: z.string().nullable(),
});
/**
 * What you may do at a table, with the server's sentence for why not: pick in bets, start any bet, each mode and
 * each league. The same rules refuse a proposal, so the app never works these out itself.
 */
const bettingSchema = z.object({
  pickReason: z.string().nullable(),
  proposeReason: z.string().nullable(),
  modes: z.array(choiceSchema),
  leagues: z.array(choiceSchema),
});
export type Betting = z.infer<typeof bettingSchema>;

const tableSchema = z.object({
  id: z.guid(),
  name: z.string(),
  emoji: z.string(),
  memberIds: z.array(z.guid()),
  /** The table's one host (owner decision, 2026-12-13). */
  hostId: z.guid(),
  /** The host only: who'd host if they left (the server's seniority rule); absent when nobody could. */
  nextHostId: z.guid().optional(),
  hostsOnlyBets: z.boolean(),
  u2pickEnabled: z.boolean(),
  /** Whether members can start new chat polls (existing polls stay open either way). */
  pollsEnabled: z.boolean(),
  /** Whether members can propose Jackblack here (hosts always can). */
  jackblackEnabled: z.boolean(),
  /** Whether members can propose Hold'em here (hosts always can). */
  holdemEnabled: z.boolean(),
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
  /** The table's points limit for everyone here, in cents; null when there is none. */
  pointsLimitCents: z.number().int().min(0).nullable(),
  /** Hosts only: the limit a host set for each member who has one (never anyone's own). */
  memberPointsLimits: z.record(z.string(), z.number().int().min(0)).optional(),
  betting: bettingSchema,
});

/** `/tables/<id>`, and a person's id as a path segment (a malformed id is a 404 before any request). */
const tablePath = (tableId: string) => `/tables/${idSegment(tableId, "Table not found.")}`;
const personSegment = (userId: string) => idSegment(userId, "Person not found.");

export type Table = z.infer<typeof tableSchema>;

/** Most tables one account can be in (enforced by the server). */
const TABLES_PER_USER = 100;

const tableSummarySchema = z.object({
  id: z.guid(),
  name: z.string(),
  emoji: z.string(),
  /** Whether you host it. */
  host: z.boolean(),
  memberCount: z.number().int().min(1),
  /** The first few members by join order, for avatars; never the whole list. */
  memberPreview: z.array(z.guid()).max(4),
  /** When the most recent bet here was proposed; absent before the first one. */
  lastBetAt: z.string().datetime({ offset: true }).optional(),
  /** When you joined: the order's fallback for a table with no bets since. */
  joinedAt: z.string().datetime({ offset: true }),
  betting: bettingSchema,
});

/** One of your tables in a list (Home, the sidebar, tickets). `getTable` has the whole table. */
export type TableSummary = z.infer<typeof tableSummarySchema>;

/** What a ticket shows about its table. Both a whole table and a summary have it. */
export type TableRef = Pick<Table, "id" | "name" | "emoji">;

/** Whether you can pick in bets at a table (the server's word), from the whole table or your summary of it. */
export const canBetAt = (table: Table | TableSummary) => table.betting.pickReason === null;

/** Why you can't propose `modeId` at this table (the server's sentence), or null when you can. */
export const modeReason = (table: Table | TableSummary, modeId: string) =>
  table.betting.modes.find((mode) => mode.id === modeId)?.reason ?? null;

/** Why a game in `league` can't take a bet at this table (the server's sentence), or null. */
export const leagueReason = (table: Table | TableSummary, league: string) =>
  table.betting.leagues.find((choice) => choice.id === league)?.reason ?? null;

/** Your tables (at most 100), most recent activity first. */
export async function listTables(signal?: AbortSignal): Promise<TableSummary[]> {
  return read(
    await request("/tables", signal ? { signal } : undefined),
    z.array(tableSummarySchema).max(TABLES_PER_USER),
  );
}

export async function getTable(id: string, signal?: AbortSignal): Promise<Table> {
  return read(await request(tablePath(id), signal ? { signal } : undefined), tableSchema);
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

/** Fields left undefined stay as they are (JSON drops them). */
export async function updateTableProfile(
  tableId: string,
  change: { name?: string | undefined; emoji?: string | undefined },
  key: string,
) {
  await mutationRequest(tablePath(tableId), "PATCH", key, change);
}

/** Settings left undefined stay as they are (JSON drops them). */
export async function updateTableSettings(
  tableId: string,
  change: {
    hostsOnlyBets?: boolean | undefined;
    u2pickEnabled?: boolean | undefined;
    pollsEnabled?: boolean | undefined;
    jackblackEnabled?: boolean | undefined;
    holdemEnabled?: boolean | undefined;
    sportsModesOff?: Table["sportsModesOff"] | undefined;
    leaguesOff?: Table["leaguesOff"] | undefined;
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

/** The host removes a member; removing yourself is leaving the table. */
export async function removeMember(tableId: string, userId: string, key: string) {
  await mutationRequest(`${tablePath(tableId)}/members/${personSegment(userId)}`, "DELETE", key);
}

/** The host makes someone else the host; they become a member. */
export async function handOverHost(tableId: string, userId: string, key: string) {
  await mutationRequest(`${tablePath(tableId)}/host/${personSegment(userId)}`, "PUT", key);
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

const myPointsLimitSchema = z.object({
  tableCents: z.number().int().min(0).nullable(),
  /** The limit a host set for you. */
  hostCents: z.number().int().min(0).nullable(),
  ownCents: z.number().int().min(0).nullable(),
  /** The lowest of the three; null when none is set. */
  effectiveCents: z.number().int().min(0).nullable(),
  appliedBy: z.enum(["table", "host", "own"]).nullable(),
  /** What you're down here counting everything still riding on it. */
  downCents: z.number().int().min(0),
  /** How much more you can put at risk here; null with no limit. */
  roomCents: z.number().int().min(0).nullable(),
});

/** Your points limits at one table (the server works out which applies and the room left). */
export type MyPointsLimit = z.infer<typeof myPointsLimitSchema>;

export type PointsLimitChecks = AllParse<
  [
    ParsesSpec<Spec["MyPointsLimit"], typeof myPointsLimitSchema>,
    ParsesSpec<Spec["Table"], typeof tableSchema>,
  ]
>;

/** Your three limits at a table, which applies, what you're down there and the room left. */
export async function getMyPointsLimit(
  tableId: string,
  signal?: AbortSignal,
): Promise<MyPointsLimit> {
  return read(
    await request(`${tablePath(tableId)}/my-points-limit`, signal ? { signal } : undefined),
    myPointsLimitSchema,
  );
}

/** Sets or (null) removes a points limit: the table's, one member's (a host's call) or your own. */
export async function setPointsLimit(
  target: { scope: "table" } | { scope: "member"; userId: string } | { scope: "own" },
  tableId: string,
  limitCents: number | null,
  key: string,
) {
  const path =
    target.scope === "table"
      ? `${tablePath(tableId)}/points-limit`
      : target.scope === "own"
        ? `${tablePath(tableId)}/my-points-limit`
        : `${tablePath(tableId)}/members/${personSegment(target.userId)}/points-limit`;
  await mutationRequest(path, "PUT", key, { limitCents });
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
  return read(
    await request(`${tablePath(tableId)}/points-settlement`, signal ? { signal } : undefined),
    z.object({ waitingBets: z.number().int().min(0) }),
  );
}

export async function listTableBalances(
  tableId: string,
  signal?: AbortSignal,
): Promise<TableBalance[]> {
  return read(
    await request(`${tablePath(tableId)}/balances`, signal ? { signal } : undefined),
    z.array(balanceSchema),
  );
}

export async function getMemberBalance(
  tableId: string,
  memberId: string,
  signal?: AbortSignal,
): Promise<MemberBalance> {
  const balance = await read(
    await request(
      `${tablePath(tableId)}/members/${personSegment(memberId)}/balance`,
      signal ? { signal } : undefined,
    ),
    memberBalanceSchema,
  );
  if (balance.userId !== memberId) throw unexpectedResponse();
  return balance;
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
