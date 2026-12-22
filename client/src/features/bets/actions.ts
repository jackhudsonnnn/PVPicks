import { useQueryClient } from "@tanstack/react-query";
import { z } from "zod";
import { useUser } from "@/features/people";
import { userKey } from "@/lib/query-keys";
import { BackendError, mutationRequest, idSchema } from "@/lib/api-client";
import { readProposedBet } from "./api";
import { movesSchema } from "./card-moves";
import { jackblackRulesSchema } from "./jackblack";
import { holdemRulesSchema } from "./holdem";
import { useRetryableMutation } from "@/lib/mutation";

const uuid = idSchema;
const proposalSchema = z.object({
  question: z.string().min(1),
  choices: z.array(z.string().min(1)).min(2).max(6),
  wagerCents: z.number().int().nonnegative(),
  durationSec: z.number().int().positive(),
  settledBy: z.enum(["anyone", "non_participants", "hosts", "me"]),
});
/** A score-mode proposal; the server builds the question and choices from the game. */
const sportsProposalSchema = z.object({
  modeId: z.enum([
    "spreads",
    "totals",
    "player_props",
    "king_of_the_hill",
    "next_score",
    "predict_drive",
  ]),
  gameId: z.string().regex(/^(NBA|NFL)-[A-Za-z0-9_-]+$/),
  /** The spread or total or a Player Props line; null for King Of The Hill and Next Score. */
  line: z
    .number()
    .refine((n) => Number.isInteger(n * 2), "Half-point steps")
    .nullable(),
  /** Player Props' stat; null for the other modes. */
  stat: z.string().min(1).nullable().default(null),
  /** King Of The Hill's stats, one per player in `players` order (they may differ); empty for other modes. */
  stats: z.array(z.string().min(1)).max(2).default([]),
  players: z.array(z.string().min(1)).max(2).default([]),
  /** King Of The Hill's targets, one whole number per player in `players` order; empty for other modes. */
  targets: z.array(z.number().int()).max(2).default([]),
  includesOvertime: z.boolean(),
  wagerCents: z.number().int().nonnegative(),
  durationSec: z.number().int().positive(),
  /** The suggested bet it was sent from, if any. */
  suggestionId: uuid.optional(),
});
const intentSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("propose"), tableId: uuid, proposal: proposalSchema }),
  z.object({ kind: z.literal("propose-sports"), tableId: uuid, proposal: sportsProposalSchema }),
  z.object({
    kind: z.literal("override"),
    tableId: uuid,
    betId: uuid,
    winningChoice: z.string().min(1).nullable(),
  }),
  z.object({ kind: z.literal("pick"), tableId: uuid, betId: uuid, choice: z.string().min(1) }),
  z.object({ kind: z.literal("clear"), tableId: uuid, betId: uuid }),
  z.object({
    kind: z.literal("resolve"),
    tableId: uuid,
    betId: uuid,
    winningChoice: z.string().min(1).nullable(),
  }),
  z.object({ kind: z.literal("settle-points"), tableId: uuid }),
  z.object({
    kind: z.literal("propose-jackblack"),
    tableId: uuid,
    rules: jackblackRulesSchema,
    // 0 is a 4fun game.
    wagerCents: z.number().int().nonnegative(),
    durationSec: z.number().int().positive(),
    suggestionId: uuid.optional(),
  }),
  z.object({
    kind: z.literal("propose-holdem"),
    tableId: uuid,
    rules: holdemRulesSchema,
    // The big blind; 0 is a 4fun game.
    wagerCents: z.number().int().nonnegative(),
    durationSec: z.number().int().positive(),
    suggestionId: uuid.optional(),
  }),
  /** A card game's seat: join (or leave) while its join window is open. */
  z.object({ kind: z.literal("seat"), tableId: uuid, betId: uuid, join: z.boolean() }),
  /** A card game move: one of the buttons the server sent (`moves`), or clearing a pre-move. */
  z.object({
    kind: z.literal("play"),
    tableId: uuid,
    betId: uuid,
    action: z.enum([...movesSchema.shape.options.element.shape.action.options, "no_pre_move"]),
    /** The raise-to total for this street (only with raise). */
    amount: z.number().int().min(1).optional(),
  }),
  /** "Run it back" on a finished card game: start its rematch, or join the one running. */
  z.object({ kind: z.literal("rematch"), tableId: uuid, betId: uuid }),
]);
export type BetIntent = z.infer<typeof intentSchema>;

export async function executeBetAction(userId: string, intent: BetIntent, key: string) {
  if (!uuid.safeParse(userId).success || !intentSchema.safeParse(intent).success)
    throw new BackendError("Invalid bet action.");
  if (intent.kind === "propose") {
    const response = await mutationRequest(
      `/tables/${encodeURIComponent(intent.tableId)}/bets`,
      "POST",
      key,
      { modeId: "u2pick", config: {}, ...intent.proposal },
    );
    await readProposedBet(response, intent.tableId, userId, "u2pick");
  } else if (intent.kind === "propose-sports") {
    const { line, stat, stats, players, targets, ...rest } = intent.proposal;
    const config = {
      ...(line === null ? {} : { line }),
      ...(targets.length === 0 ? {} : { targets }),
      ...(stat === null ? {} : { stat }),
      ...(stats.length === 0 ? {} : { stats }),
      ...(players.length === 0 ? {} : { players }),
    };
    const response = await mutationRequest(
      `/tables/${encodeURIComponent(intent.tableId)}/bets`,
      "POST",
      key,
      { ...rest, config },
    );
    await readProposedBet(response, intent.tableId, userId, intent.proposal.modeId);
  } else if (intent.kind === "propose-jackblack" || intent.kind === "propose-holdem") {
    const { tableId, kind, ...body } = intent;
    const modeId = kind === "propose-jackblack" ? "jackblack" : "holdem";
    const response = await mutationRequest(
      `/tables/${encodeURIComponent(tableId)}/bets`,
      "POST",
      key,
      { modeId, ...body },
    );
    await readProposedBet(response, tableId, userId, modeId);
  } else if (intent.kind === "seat") {
    await mutationRequest(
      `/bets/${encodeURIComponent(intent.betId)}/game/seat`,
      intent.join ? "PUT" : "DELETE",
      key,
    );
  } else if (intent.kind === "play") {
    await mutationRequest(
      `/bets/${encodeURIComponent(intent.betId)}/game/actions`,
      "POST",
      key,
      intent.action === "raise"
        ? { action: "raise", amount: intent.amount }
        : { action: intent.action },
    );
  } else if (intent.kind === "rematch") {
    await mutationRequest(`/bets/${encodeURIComponent(intent.betId)}/rematch`, "POST", key);
  } else if (intent.kind === "override") {
    await mutationRequest(`/bets/${encodeURIComponent(intent.betId)}/override`, "POST", key, {
      winningChoice: intent.winningChoice,
    });
  } else if (intent.kind === "resolve") {
    await mutationRequest(`/bets/${encodeURIComponent(intent.betId)}/settle`, "POST", key, {
      winningChoice: intent.winningChoice,
    });
  } else if (intent.kind === "settle-points") {
    await mutationRequest(
      `/tables/${encodeURIComponent(intent.tableId)}/settle-points`,
      "POST",
      key,
    );
  } else {
    await mutationRequest(
      `/bets/${encodeURIComponent(intent.betId)}/pick`,
      intent.kind === "pick" ? "PUT" : "DELETE",
      key,
      intent.kind === "pick" ? { choice: intent.choice } : undefined,
    );
  }
}

/** Bet actions, with retry-key safety. A bet touches tickets, balances and settle-ups, so it reloads all your data. */
export function useBetActions() {
  const user = useUser();
  const queryClient = useQueryClient();
  return useRetryableMutation({
    storageKey: `p2picks:bet-action:${user.id}`,
    intentSchema,
    refresh: () => queryClient.invalidateQueries({ queryKey: userKey(user.id) }),
    checkDescription: "the bet list, your pick and the table's results",
    execute: (intent, key) => executeBetAction(user.id, intent, key),
  });
}
