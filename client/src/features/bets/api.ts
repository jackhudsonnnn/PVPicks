import { z } from "zod";
import type { AllParse, ParsesSpec, Spec, SpecResponse } from "@/lib/api-spec";
import { idSchema, read, request, idSegment, unexpectedResponse, write } from "@/lib/api-client";

const uuid = idSchema;
const betSchema = z
  .object({
    id: uuid,
    tableId: uuid,
    proposerId: uuid,
    modeId: z.enum([
      "u2pick",
      "spreads",
      "totals",
      "player_props",
      "king_of_the_hill",
      "next_score",
      "predict_drive",
      "jackblack",
      "holdem",
    ]),
    config: z.record(
      z.string(),
      z.union([z.string(), z.number(), z.array(z.string()), z.array(z.number())]),
    ),
    question: z.string(),
    choices: z.array(z.string()),
    wagerCents: z.number().int().safe().nonnegative(),
    forFun: z.boolean(),
    status: z.enum(["ACTIVE", "PENDING", "SETTLED", "WASHED"]),
    locksAt: z.string().datetime({ offset: true }),
    /** An open pick bet: when its exit window after `locksAt` ends (anyone in can still leave until then). */
    leaveUntil: z.string().datetime({ offset: true }).optional(),
    createdAt: z.string().datetime({ offset: true }),
    lockedAt: z.string().datetime({ offset: true }).optional(),
    closedAt: z.string().datetime({ offset: true }).optional(),
    /** The result is in the table's standings (a Settle table or someone leaving), so no host can change it. */
    resultFinal: z.boolean(),
    pickCount: z.number().int().safe().nonnegative(),
    myPick: z.string().nullable(),
    myParticipation: z.enum(["picked", "no_guess", "not_joined"]),
    /** The server's verdict on what the viewer may do; the client never re-derives these rules. */
    viewerCanCall: z.boolean(),
    viewerCanOverride: z.boolean(),
    /** You can get in now (pick, or take a free seat); Join hides once `locksAt` passes. */
    viewerCanJoin: z.boolean(),
    /** A finished card game you can run back, or whose running rematch you can join. */
    viewerCanRematch: z.boolean(),
    /** You can put a thumb on it (you're in it, and it ended under 7 days ago); `myVote` is yours alone. */
    viewerCanVote: z.boolean(),
    myVote: z.enum(["up", "down"]).optional(),
    /**
     * On a locked bet you picked in: what your side winning would do for you (the server's settle math): how many
     * points you'd be up, or that it would wash (everyone on one side).
     */
    viewerIfWin: z
      .union([
        z.object({ upCents: z.number().int().min(0) }).strict(),
        z.object({ washes: z.literal(true) }).strict(),
      ])
      .optional(),
    settledBy: z.enum(["anyone", "non_participants", "hosts", "me"]).optional(),
    gameId: z.string().optional(),
    includesOvertime: z.boolean().optional(),
    overriddenBy: uuid.optional(),
    overriddenAt: z.string().datetime({ offset: true }).optional(),
    /** Points in the pot (one wager per pick, 0 for 4fun): the server's, from lock on, like the picks. */
    potCents: z.number().int().min(0).optional(),
    picks: z.array(z.object({ userId: uuid, choice: z.string() })).optional(),
    /**
     * Everyone in, in joining order, in every status (owner decision, 2026-11-24): who's in is public, which side
     * they picked isn't until lock. No guess (a cleared pick) counts while it's open and is out once it locks.
     */
    participantIds: z.array(uuid),
    /** A finished card game's "Run it back", once someone started it. */
    rematch: z
      .object({
        id: uuid,
        status: z.enum(["ACTIVE", "PENDING", "SETTLED", "WASHED"]),
        locksAt: z.string().datetime({ offset: true }),
        joined: z.boolean(),
      })
      .optional(),
    calledBy: uuid.optional(),
    winningChoice: z.string().optional(),
    washReason: z.string().optional(),
    deltasCents: z.record(z.string(), z.number().int().safe()).optional(),
  })
  .superRefine((bet, ctx) => {
    const invalidParticipation =
      bet.myParticipation === "picked" ? !bet.myPick || bet.pickCount < 1 : bet.myPick !== null;
    const privateFieldsPresent =
      bet.picks !== undefined ||
      bet.calledBy !== undefined ||
      bet.winningChoice !== undefined ||
      bet.washReason !== undefined ||
      bet.deltasCents !== undefined;
    if (
      invalidParticipation ||
      (bet.status === "ACTIVE" && privateFieldsPresent) ||
      (bet.status !== "ACTIVE" && bet.picks === undefined)
    ) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, message: "Invalid bet projection" });
    }
  });

export type Bet = z.infer<typeof betSchema>;

export async function listTableBets(tableId: string, signal?: AbortSignal): Promise<Bet[]> {
  const bets = await read(
    await request(
      `/tables/${idSegment(tableId, "Table not found.")}/bets`,
      signal ? { signal } : undefined,
    ),
    z.array(betSchema),
  );
  if (bets.some((bet) => bet.tableId !== tableId)) throw unexpectedResponse();
  return bets;
}

const betPageSchema = z.object({
  items: z.array(betSchema),
  nextCursor: z.string().min(1).nullable(),
});
export type BetPage = z.infer<typeof betPageSchema>;

/** Your bets across your current tables (or one), newest first. */
export async function listMyBets(
  filter: { status?: Bet["status"]; tableId?: string; q?: string; cursor?: string; limit?: number },
  signal?: AbortSignal,
): Promise<BetPage> {
  const params = new URLSearchParams();
  if (filter.limit) params.set("limit", String(filter.limit));
  if (filter.status) params.set("status", filter.status);
  if (filter.tableId) params.set("tableId", filter.tableId);
  if (filter.q) params.set("q", filter.q);
  if (filter.cursor) params.set("cursor", filter.cursor);
  const query = params.size ? `?${params}` : "";
  const page = await read(
    await request(`/me/bets${query}`, signal ? { signal } : undefined),
    betPageSchema,
  );
  if (filter.status && page.items.some((bet) => bet.status !== filter.status))
    throw unexpectedResponse();
  return page;
}

export async function readProposedBet(
  response: Response,
  tableId: string,
  userId: string,
  modeId: Bet["modeId"],
): Promise<Bet> {
  const bet = await read(response, betSchema);
  if (bet.tableId !== tableId || bet.proposerId !== userId || bet.modeId !== modeId)
    throw unexpectedResponse();
  return bet;
}

/** One bet, for tickets opened outside the table's live set (chat cards, profiles). */
export async function getBet(tableId: string, betId: string, signal?: AbortSignal): Promise<Bet> {
  const bet = await read(
    await request(`/bets/${idSegment(betId, "Bet not found.")}`, signal ? { signal } : undefined),
    betSchema,
  );
  if (bet.id !== betId || bet.tableId !== tableId) throw unexpectedResponse();
  return bet;
}

const memberPath = (tableId: string, userId: string) =>
  `/tables/${idSegment(tableId, "Table not found.")}/members/${idSegment(userId, "Member not found.")}`;

/** Bets at a table that involve a member, newest first, a page at a time. */
export async function listMemberBets(
  tableId: string,
  userId: string,
  cursor: string | null,
  signal?: AbortSignal,
): Promise<BetPage> {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
  const page = await read(
    await request(`${memberPath(tableId, userId)}/bets${query}`, signal ? { signal } : undefined),
    betPageSchema,
  );
  if (page.items.some((bet) => bet.tableId !== tableId)) throw unexpectedResponse();
  return page;
}

const recordSchema = z.object({
  played: z.number().int().nonnegative(),
  won: z.number().int().nonnegative(),
  lost: z.number().int().nonnegative(),
  netCents: z.number().int().safe(),
});
type MemberRecord = z.infer<typeof recordSchema>;

/** A member's record at a table, computed by the server from resolved, non-4fun bets they picked in. */
export async function getMemberRecord(
  tableId: string,
  userId: string,
  signal?: AbortSignal,
): Promise<MemberRecord> {
  return read(
    await request(`${memberPath(tableId, userId)}/record`, signal ? { signal } : undefined),
    recordSchema,
  );
}

const rangeSchema = z.object({ min: z.number().int(), max: z.number().int() });
const proposalOptionsSchema = z.object({
  wagerCents: rangeSchema.extend({ start: z.number().int() }),
  pickWindowSec: z.object({ choices: z.array(z.number().int()).min(1), start: z.number().int() }),
  modes: z.array(
    z.object({
      id: betSchema.shape.modeId,
      /** How much a player needs to know to play it: its pill. */
      level: z.enum(["beginner", "medium", "advanced"]),
      available: z.boolean(),
      /** A card game's setup ranges and starting rules. */
      settings: z
        .object({
          decisionSec: rangeSchema,
          players: rangeSchema,
          /** Hold'em's stack, in big blinds. */
          stackBigBlinds: z.number().int().optional(),
          defaults: z.record(z.string(), z.unknown()),
        })
        .optional(),
      /** The leagues the mode is in (`leagues.ts`); a sports mode's are those whose games offer it now. */
      leagues: z.array(z.enum(["NBA", "NFL", "CUSTOM", "CARD_GAMES"])),
    }),
  ),
});
export type ProposalOptions = z.infer<typeof proposalOptionsSchema>;
export type CardGameSettings = NonNullable<ProposalOptions["modes"][number]["settings"]>;

/** What the proposal sheet offers: the wager and pick window limits, and each mode's availability and setup. */
export async function getProposalOptions(signal?: AbortSignal) {
  return read(await request("/modes", signal ? { signal } : undefined), proposalOptionsSchema);
}

const quoteSchema = z.object({ fewestCents: z.number().int(), mostCents: z.number().int() });
export type Quote = z.infer<typeof quoteSchema>;

/**
 * The most one player could lose in a card game with these settings, as the server holds it: for the fewest and
 * most players the rules allow, or for `players` once dealt.
 */
export async function quoteCardGame(
  mode: "jackblack" | "holdem",
  settings: Record<string, string | number | boolean>,
  signal?: AbortSignal,
) {
  const query = new URLSearchParams(
    Object.entries(settings).map(([key, value]) => [key, String(value)]),
  );
  return read(
    await request(
      `/modes/${encodeURIComponent(mode)}/quote?${query.toString()}`,
      signal ? { signal } : undefined,
    ),
    quoteSchema,
  );
}

const liveTeamSchema = z.object({ abbreviation: z.string(), score: z.number().int().nullable() });
const liveStatsSchema = z.object({
  gameId: z.string(),
  league: z.enum(["NBA", "NFL"]),
  status: z.string(),
  period: z.number().int().nullable(),
  clock: z.string().nullable(),
  away: liveTeamSchema,
  home: liveTeamSchema,
  /** Resolved or washed: the numbers, score and clock are as they were when it was called, and stop. */
  closed: z.boolean(),
  rows: z.array(
    z.object({
      label: z.string(),
      detail: z.string().nullable(),
      /** When the bet was proposed; null for bets made before these snapshots. */
      proposed: z.number().int().nullable(),
      /** When picks locked; null before lock. */
      locked: z.number().int().nullable(),
      current: z.number().int().nullable(),
      /** The line or target, when the mode has one. */
      target: z.number().nullable(),
      targetLabel: z.string().nullable(),
    }),
  ),
  /** Spreads, Totals, Player Props: the suggested line when proposed, at lock and now (closed: when called). */
  suggestedLine: z
    .object({
      label: z.string(),
      detail: z.string().nullable(),
      /** A spread's: shown with a + when positive. */
      signed: z.boolean(),
      proposed: z.number().nullable(),
      locked: z.number().nullable(),
      current: z.number().nullable(),
    })
    .nullable(),
  /** The mode's line that isn't a number (Predict Drive: its drive), now or as called; null for other modes. */
  state: z.object({ label: z.string(), text: z.string() }).nullable(),
});

/** What a sports bet follows (a score, a margin, a player's stat), when proposed, at lock and now. */
export type BetLiveStats = z.infer<typeof liveStatsSchema>;

export async function getBetLiveStats(betId: string, signal?: AbortSignal): Promise<BetLiveStats> {
  return read(
    await request(
      `/bets/${idSegment(betId, "Bet not found.")}/live`,
      signal ? { signal } : undefined,
    ),
    liveStatsSchema,
  );
}

const draftNumberSchema = z.object({
  min: z.number(),
  max: z.number(),
  step: z.number(),
  suggested: z.number().nullable(),
  start: z.number(),
  source: z.enum(["lines"]).nullable(),
});
/**
 * A number's allowed values, from the server: min, min + step, … up to max; the suggested one (null: the proposer sets
 * it), where the slider waits meanwhile, and where the suggestion came from (sportsbook lines, or null).
 */
export type DraftNumber = z.infer<typeof draftNumberSchema>;

const sportsDraftSchema = z.object({
  mode: z.enum([
    "totals",
    "spreads",
    "player_props",
    "king_of_the_hill",
    "next_score",
    "predict_drive",
  ]),
  gameId: z.string().nullable(),
  question: z.string().nullable(),
  choices: z.array(z.string()),
  problems: z.array(
    z.object({
      field: z.enum(["game", "stat", "players", "line", "targets"]),
      message: z.string(),
    }),
  ),
  line: draftNumberSchema.nullable(),
  targets: z.array(draftNumberSchema),
  playerCount: z.number().int(),
  liveStats: liveStatsSchema.nullable(),
  /** Shown as toasts, as written (a picked player with no line to start from). */
  notes: z.array(z.string()),
});
/** A sports proposal's terms as the server works them out (`GET /modes/{mode}/draft`). */
export type SportsDraftResult = z.infer<typeof sportsDraftSchema>;

/** The terms as far as they're filled in; a missing line or targets ask for the suggested ones. */
export type SportsDraftTerms = {
  gameId: string | null;
  line?: number | null;
  includesOvertime: boolean;
  stat?: string | null;
  players?: string[];
  targets?: number[];
  stats?: string[];
};

export async function getSportsDraft(
  mode: string,
  terms: SportsDraftTerms,
  signal?: AbortSignal,
): Promise<SportsDraftResult> {
  const query = new URLSearchParams();
  if (terms.gameId) query.set("gameId", terms.gameId);
  if (terms.line !== undefined && terms.line !== null) query.set("line", String(terms.line));
  query.set("includesOvertime", String(terms.includesOvertime));
  if (terms.stat) query.set("stat", terms.stat);
  for (const id of terms.players ?? []) query.append("players", id);
  for (const target of terms.targets ?? []) query.append("targets", String(target));
  for (const stat of terms.stats ?? []) query.append("stats", stat);
  return read(
    await request(
      `/modes/${encodeURIComponent(mode)}/draft?${query.toString()}`,
      signal ? { signal } : undefined,
    ),
    sportsDraftSchema,
  );
}

const betBoxInfoSchema = z.object({
  available: z.boolean(),
  maxChars: z.number().int().positive(),
  tips: z.array(z.string()),
});
export type BetBoxInfo = z.infer<typeof betBoxInfoSchema>;

/** Whether typing a bet is offered (the server has the models' key), its longest message and its tips. */
export async function getBetBox(signal?: AbortSignal): Promise<BetBoxInfo> {
  return read(await request("/bet-box", signal ? { signal } : undefined), betBoxInfoSchema);
}

const betBoxSeedSchema = z.object({
  modeId: betSchema.shape.modeId,
  gameId: z.string().nullable(),
  includesOvertime: z.boolean().nullable(),
  config: z.record(z.string(), z.unknown()).nullable(),
  question: z.string().nullable(),
  choices: z.array(z.string()).nullable(),
  settledBy: z.enum(["anyone", "non_participants", "hosts", "me"]).nullable(),
  wagerCents: z.number().int().nonnegative().nullable(),
  durationSec: z.number().int().nullable(),
  rules: z.record(z.string(), z.unknown()).nullable(),
});
const betBoxFillSchema = z.object({
  mode: betSchema.shape.modeId,
  landing: z.enum(["preview", "setup", "custom"]),
  seed: betBoxSeedSchema,
  needs: z.array(z.string()),
  notes: z.array(z.string()),
});
/** One filled-in reading of a typed bet: the mode, where it lands, its terms, the fields to look at and notes. */
export type BetBoxFill = z.infer<typeof betBoxFillSchema>;
const betBoxReadingSchema = z.object({
  entryId: uuid,
  landing: z.enum(["preview", "setup", "custom", "refused"]),
  message: z.string().nullable(),
  fill: betBoxFillSchema.nullable(),
  alternative: betBoxFillSchema.nullable(),
});
export type BetBoxReading = z.infer<typeof betBoxReadingSchema>;

/** The hints from the box's dropdowns; each one left out is "any". */
export type BetBoxHints = { league?: string; mode?: string; gameId?: string };

/** A typed bet read into the propose form's terms (never a bet: nothing is proposed). */
export async function readBetBox(
  tableId: string,
  message: string,
  hints: BetBoxHints,
): Promise<BetBoxReading> {
  return read(
    await write(`/tables/${idSegment(tableId, "Table not found.")}/bet-box`, "POST", {
      body: { message, hints },
    }),
    betBoxReadingSchema,
  );
}

/** What the player did with a reading, for the bet entry log: sent it as filled in, edited then sent, or backed out. */
export async function reportBetBoxStep(
  tableId: string,
  entryId: string,
  step: "sent" | "edited" | "backed_out",
): Promise<void> {
  await write(
    `/tables/${idSegment(tableId, "Table not found.")}/bet-box/${idSegment(entryId, "That typed bet isn't there anymore.")}/next-step`,
    "POST",
    {
      body: { step },
    },
  );
}

const suggestedBetSchema = z.object({
  suggestionId: uuid,
  position: z.number().int().positive(),
  modeId: z.enum([
    "spreads",
    "totals",
    "player_props",
    "king_of_the_hill",
    "next_score",
    "predict_drive",
    "jackblack",
    "holdem",
  ]),
  league: z.enum(["NBA", "NFL", "CARD_GAMES"]),
  gameId: z.string().nullable(),
  /** A sports bet's terms as its proposal sends them, or a card game's rules as its bet stores them. */
  config: betSchema.shape.config,
  /** A card game's rules as its proposal sends them; null for sports bets. */
  rules: z.record(z.string(), z.unknown()).nullable(),
  includesOvertime: z.boolean().nullable(),
  question: z.string(),
  choices: z.array(z.string()).min(2),
  wagerCents: z.number().int().nonnegative(),
  windowSec: z.number().int().positive(),
});
/** A ready-to-send bet from the table's suggested bets, with the table's usual wager and window to start from. */
export type SuggestedBet = z.infer<typeof suggestedBetSchema>;
const suggestedChoiceSchema = z.object({ id: z.string(), label: z.string() });
const suggestedBetsPageSchema = z.object({
  canSend: z.boolean(),
  items: z.array(suggestedBetSchema),
  more: z.boolean(),
  note: z.string().nullable(),
  filters: z.object({
    leagues: z.array(suggestedChoiceSchema),
    games: z.array(suggestedChoiceSchema),
    modes: z.array(suggestedChoiceSchema),
  }),
});
export type SuggestedBetsPage = z.infer<typeof suggestedBetsPageSchema>;
/** The feed's filters; each one left out is Any. */
export type SuggestedBetsFilters = { league?: string; gameId?: string; mode?: string };

/**
 * The next page of the table's suggested bets for this feed session (`session`: a new id each time the feed opens or
 * its filters change). The server records what it served, so it's a write; it never creates a bet.
 */
export async function nextSuggestedBets(
  tableId: string,
  session: string,
  filters: SuggestedBetsFilters,
): Promise<SuggestedBetsPage> {
  return read(
    await write(`/tables/${idSegment(tableId, "Table not found.")}/suggestions`, "POST", {
      body: { session, ...filters },
    }),
    suggestedBetsPageSchema,
  );
}

/** How long suggested tickets were on screen (at most 50 a call): the server reads quick skips from it. */
export async function reportSuggestedBetsSeen(
  tableId: string,
  items: readonly { suggestionId: string; seenMs: number }[],
): Promise<void> {
  await write(`/tables/${idSegment(tableId, "Table not found.")}/suggestions/seen`, "POST", {
    body: { items },
  });
}

/** `tsc` fails here when the spec and these schemas drift apart (`npm run gen:api` after a spec change). */
export type BetsParseSpec = AllParse<
  [
    ParsesSpec<Spec["Bet"], typeof betSchema>,
    ParsesSpec<Spec["BetPage"], typeof betPageSchema>,
    ParsesSpec<Spec["ProposalOptions"], typeof proposalOptionsSchema>,
    ParsesSpec<SpecResponse<"quoteCardGame">, typeof quoteSchema>,
    ParsesSpec<Spec["SportsDraft"], typeof sportsDraftSchema>,
    ParsesSpec<SpecResponse<"getBetBox">, typeof betBoxInfoSchema>,
    ParsesSpec<Spec["BetBoxReading"], typeof betBoxReadingSchema>,
    ParsesSpec<Spec["SuggestedBetsPage"], typeof suggestedBetsPageSchema>,
  ]
>;

/** Sets (up or down) or clears (null) your thumb on a bet. A repeat leaves the same state, so it takes no retry key. */
export async function setBetVote(betId: string, vote: "up" | "down" | null) {
  await write(`/bets/${idSegment(betId, "Bet not found.")}/vote`, "PUT", { body: { vote } });
}
