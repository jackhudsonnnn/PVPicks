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
  /** The host only: who has a request to join from them (Add players shows them as Requested). */
  invitedIds: z.array(z.guid()).max(500).optional(),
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
  disabledPermissions: z.record(
    z.string(),
    z.array(z.enum(["bets", "text", "react", "gifs", "polls"])),
  ),
  /** What everyone here starts with, in cents (whole points); the host sets it. */
  startingPointsCents: z.number().int().min(100),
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
  /** `not_accepting`: a follower who could be asked isn't taking adds now (setting, freeze or limit, not told apart). */
  outcome: z.enum(["added", "invited", "not_accepting", "not_added"]),
});
const archiveSchema = z.object({
  id: uuid,
  name: z.string(),
  emoji: z.string(),
  archivedAt: z.string().datetime({ offset: true }),
  expiresAt: z.string().datetime({ offset: true }),
});

const cents = z.union([z.number().int().safe(), z.bigint()]).transform((value) => BigInt(value));
const pointsFields = z.object({
  userId: uuid,
  pointsCents: cents,
  resultsCents: cents,
  topUpsCents: cents.refine((value) => value >= 0n),
});
const balanceSchema = pointsFields.extend({
  topUpAvailableCents: cents.refine((value) => value >= 0n),
});
const memberBalanceSchema = pointsFields.extend({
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
 * A member's points at a table: the starting points plus top-ups and results since their last standing, minus
 * everything in play (it assumes every pending ticket loses). `resultsCents` is the results part, what their next
 * standing records; `topUpsCents` the host's top-ups since then; `topUpAvailableCents` what the host's Top up would add
 * now (0 for the host and anyone who isn't down).
 */
export type TableBalance = z.infer<typeof balanceSchema>;
/** One member's points with each ticket in play: what it adds if it loses (already counted) or wins. */
type MemberBalance = z.infer<typeof memberBalanceSchema>;
export type BalanceTicket = MemberBalance["tickets"][number];
type TableArchive = z.infer<typeof archiveSchema>;
export type Permission = "bets" | "text" | "react" | "gifs" | "polls";

/** Creates a table; requested members are added, invited or not added according to their preferences. */
export async function createTable(
  input: { name: string; emoji: string; startingPointsCents: number; memberIds: string[] },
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

const standingSchema = z.object({
  id: uuid,
  userId: uuid,
  /** The host it was recorded with: every result is against the host. */
  hostId: uuid,
  reason: z.enum(["settle", "left", "removed", "closed"]),
  /** Up positive, down negative, even 0. */
  netCents: cents,
  topUpsCents: cents.refine((value) => value >= 0n),
  createdAt: z.string().datetime({ offset: true }),
  /** The host's own tick: they've gone over this result with the player. */
  settled: z.boolean(),
});
const standingPageSchema = z.object({
  items: z.array(standingSchema).max(50),
  nextCursor: z.string().nullable(),
});

/** One recorded standing: a member's result since their last one, and their top-ups. */
export type Standing = z.infer<typeof standingSchema>;

const pastSettleSchema = z.object({
  id: uuid,
  hostId: uuid,
  createdAt: z.string().datetime({ offset: true }),
  /** As its card showed it: the session's standings, then those who left or were removed since the last one. */
  standings: z.array(
    z.object({
      userId: uuid,
      netCents: cents,
      topUpsCents: cents.refine((value) => value >= 0n),
      departed: z.enum(["left", "removed"]).optional(),
    }),
  ),
});
const settlePageSchema = z.object({
  items: z.array(pastSettleSchema).max(50),
  nextCursor: z.string().nullable(),
  /** The viewer hosts and something has moved since the last settle. */
  viewerCanSettle: z.boolean(),
  /** Why the host can't settle now; null when they can, or don't host. */
  settleNote: z.string().nullable(),
});
/** One past Settle table, as its standings card showed it. */
export type PastSettle = z.infer<typeof pastSettleSchema>;

const settleTicketSchema = z.object({
  betId: uuid,
  mode: z.string(),
  question: z.string(),
  status: z.enum(["ACTIVE", "PENDING", "SETTLED", "WASHED"]),
  winningChoice: z.string().nullable(),
  recordedAt: z.string().datetime({ offset: true }),
  /** Each player's result on it in that settle's period (up positive, down negative). */
  results: z.array(z.object({ userId: uuid, deltaCents: cents })),
});
const settleTicketPageSchema = z.object({
  items: z.array(settleTicketSchema).max(50),
  nextCursor: z.string().nullable(),
});
/** A ticket a past settle covered, with each player's result. */
export type SettleTicket = z.infer<typeof settleTicketSchema>;

export type PointsChecks = AllParse<
  [
    ParsesSpec<Spec["Table"], typeof tableSchema>,
    ParsesSpec<Spec["TableBalance"], typeof balanceSchema>,
    ParsesSpec<Spec["Standing"], typeof standingSchema>,
    ParsesSpec<Spec["PastSettle"], typeof pastSettleSchema>,
  ]
>;

/** Past settles at a table, newest first, 20 at a time, and whether the viewer can settle now. */
export async function listSettles(
  tableId: string,
  cursor: string | null,
  signal?: AbortSignal,
): Promise<z.infer<typeof settlePageSchema>> {
  const query = cursor ? `?${new URLSearchParams({ cursor })}` : "";
  return read(
    await request(`${tablePath(tableId)}/settles${query}`, signal ? { signal } : undefined),
    settlePageSchema,
  );
}

/** The tickets a past settle covered, newest first, 20 at a time. */
export async function listSettleTickets(
  tableId: string,
  settleId: string,
  cursor: string | null,
  signal?: AbortSignal,
): Promise<z.infer<typeof settleTicketPageSchema>> {
  const query = cursor ? `?${new URLSearchParams({ cursor })}` : "";
  return read(
    await request(
      `${tablePath(tableId)}/settles/${idSegment(settleId, "Settle not found.")}/tickets${query}`,
      signal ? { signal } : undefined,
    ),
    settleTicketPageSchema,
  );
}

/** Settle table (host only): records everyone's standing, posts the card and puts everyone back at the start. */
export async function settleTable(tableId: string, key: string) {
  await mutationRequest(`${tablePath(tableId)}/settle-points`, "POST", key);
}

/** The host changes the starting points for everyone at once. */
export async function setStartingPoints(tableId: string, startingPointsCents: number, key: string) {
  await mutationRequest(`${tablePath(tableId)}/starting-points`, "PUT", key, {
    startingPointsCents,
  });
}

/** The host tops a member up to the starting points; returns how much it added. */
export async function topUpMember(tableId: string, userId: string, key: string) {
  return read(
    await mutationRequest(
      `${tablePath(tableId)}/members/${personSegment(userId)}/top-up`,
      "POST",
      key,
    ),
    z.object({ amountCents: z.number().int().min(0) }),
  );
}

/** The host it was recorded with ticks or unticks a standing's Settled box. */
export async function setStandingSettled(standingId: string, settled: boolean, key: string) {
  await mutationRequest(
    `/standings/${idSegment(standingId, "Standing not found.")}/settled`,
    "PUT",
    key,
    { settled },
  );
}

/**
 * Standings at a table, newest first, 20 at a time: your own, and those recorded with you as the host.
 * `open`: only those still for you to tick (not even, not your own). `mine`: only your own.
 */
export async function listStandings(
  tableId: string,
  options: { open?: boolean; mine?: boolean; cursor?: string | null },
  signal?: AbortSignal,
): Promise<{ items: Standing[]; nextCursor: string | null }> {
  const params = new URLSearchParams();
  if (options.open) params.set("open", "true");
  if (options.mine) params.set("mine", "true");
  if (options.cursor) params.set("cursor", options.cursor);
  const query = params.size ? `?${params}` : "";
  return read(
    await request(`${tablePath(tableId)}/standings${query}`, signal ? { signal } : undefined),
    standingPageSchema,
  );
}

export async function listArchives(signal?: AbortSignal): Promise<TableArchive[]> {
  return read(
    await request("/tables/archives", signal ? { signal } : undefined),
    z.array(archiveSchema),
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
