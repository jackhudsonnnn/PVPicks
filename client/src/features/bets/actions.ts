import { z } from "zod";
import { BackendError, backendErrorMessage, mutationRequest, idSchema } from "@/lib/api-client";
import { readProposedBet } from "./api";
import { useRetryableMutation } from "@/lib/mutation";

const uuid = idSchema;
const proposalSchema = z.object({
  question: z.string().min(1),
  choices: z.array(z.string().min(1)).min(2).max(6),
  wagerCents: z.number().int().min(0).max(1000),
  durationSec: z.number().int().min(30).max(600),
  forFun: z.boolean(),
  settledBy: z.enum(["anyone", "non_participants", "hosts", "me"]),
});
/** A score-mode proposal; the server builds the question and choices from the game. */
const sportsProposalSchema = z.object({
  modeId: z.enum(["spreads", "totals", "player_props", "king_of_the_hill", "next_score"]),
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
  targets: z.array(z.number().int().min(1).max(999)).max(2).default([]),
  includesOvertime: z.boolean(),
  wagerCents: z.number().int().min(0).max(1000),
  durationSec: z.number().int().min(30).max(600),
  forFun: z.boolean(),
});
const jackblackRulesSchema = z.object({
  doubling: z.boolean(),
  maxSplits: z.number().int().min(0).max(3),
  blackjackPays: z.enum(["3:2", "6:5"]),
  decisionSec: z.number().int().min(10).max(60),
  minPlayers: z.number().int().min(2).max(7),
  maxPlayers: z.number().int().min(2).max(7),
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
    wagerCents: z.number().int().min(0).max(1000),
    durationSec: z.number().int().min(30).max(600),
    forFun: z.boolean(),
  }),
  z.object({ kind: z.literal("jackblack-join"), tableId: uuid, betId: uuid }),
  z.object({ kind: z.literal("jackblack-leave"), tableId: uuid, betId: uuid }),
  z.object({
    kind: z.literal("jackblack-act"),
    tableId: uuid,
    betId: uuid,
    action: z.enum(["hit", "stand", "double", "split", "deal"]),
  }),
  z.object({
    kind: z.literal("propose-holdem"),
    tableId: uuid,
    rules: z.object({
      decisionSec: z.number().int().min(10).max(60),
      minPlayers: z.number().int().min(2).max(9),
      maxPlayers: z.number().int().min(2).max(9),
    }),
    // The big blind; 0 is a 4fun game.
    wagerCents: z.number().int().min(0).max(1000),
    durationSec: z.number().int().min(30).max(600),
    forFun: z.boolean(),
  }),
  z.object({ kind: z.literal("holdem-join"), tableId: uuid, betId: uuid }),
  z.object({ kind: z.literal("holdem-leave"), tableId: uuid, betId: uuid }),
  /** "Run it back" on a finished card game: start its rematch, or join the one running. */
  z.object({ kind: z.literal("rematch"), tableId: uuid, betId: uuid }),
  z.object({
    kind: z.literal("holdem-act"),
    tableId: uuid,
    betId: uuid,
    action: z.enum([
      "fold",
      "check",
      "call",
      "raise",
      "all_in",
      "check_fold",
      "call_any",
      "no_pre_move",
    ]),
    /** The raise-to total for this street (only with raise). */
    amount: z.number().int().min(1).optional(),
  }),
]);
type BetIntent = z.infer<typeof intentSchema>;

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
  } else if (intent.kind === "propose-jackblack") {
    const { tableId, kind: _kind, ...body } = intent;
    const response = await mutationRequest(
      `/tables/${encodeURIComponent(tableId)}/bets`,
      "POST",
      key,
      { modeId: "jackblack", ...body },
    );
    await readProposedBet(response, tableId, userId, "jackblack");
  } else if (intent.kind === "jackblack-join" || intent.kind === "jackblack-leave") {
    await mutationRequest(
      `/bets/${encodeURIComponent(intent.betId)}/jackblack/seat`,
      intent.kind === "jackblack-join" ? "PUT" : "DELETE",
      key,
    );
  } else if (intent.kind === "jackblack-act") {
    await mutationRequest(
      `/bets/${encodeURIComponent(intent.betId)}/jackblack/actions`,
      "POST",
      key,
      { action: intent.action },
    );
  } else if (intent.kind === "propose-holdem") {
    const { tableId, kind: _kind, ...body } = intent;
    const response = await mutationRequest(
      `/tables/${encodeURIComponent(tableId)}/bets`,
      "POST",
      key,
      { modeId: "holdem", ...body },
    );
    await readProposedBet(response, tableId, userId, "holdem");
  } else if (intent.kind === "holdem-join" || intent.kind === "holdem-leave") {
    await mutationRequest(
      `/bets/${encodeURIComponent(intent.betId)}/holdem/seat`,
      intent.kind === "holdem-join" ? "PUT" : "DELETE",
      key,
    );
  } else if (intent.kind === "rematch") {
    await mutationRequest(`/bets/${encodeURIComponent(intent.betId)}/rematch`, "POST", key);
  } else if (intent.kind === "holdem-act") {
    await mutationRequest(
      `/bets/${encodeURIComponent(intent.betId)}/holdem/actions`,
      "POST",
      key,
      intent.action === "raise"
        ? { action: "raise", amount: intent.amount }
        : { action: intent.action },
    );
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

export function useBetActions(userId: string, refresh: () => Promise<void>, expire: () => void) {
  return useRetryableMutation({
    storageKey: `p2picks:bet-action:${userId}`,
    intentSchema,
    refresh,
    expire,
    checkDescription: "the bet list, your pick and the table's results",
    errorMessage: betErrorMessage,
    execute: (intent, key) => executeBetAction(userId, intent, key),
  });
}

const betErrors: Record<string, string> = {
  bet_closed: "The pick window has closed. Refresh the bet before continuing.",
  debt_cap_exceeded: "This would put you further down than your points limit.",
  bet_not_pending: "This bet is no longer waiting for a result. Refresh to see its outcome.",
  bet_affected_users_changed: "Players changed while the result was being saved. Try again.",
  quick_pick_propagation_unavailable: "Results for shared Quick Pick bets can't be called yet.",
  no_eligible_bets: "There are no resolved bets to settle at this table.",
  game_unavailable: "That game is over, so it can't take new bets.",
  points_settled: "This table's points are settled, so the result is final.",
  invalid_choice: "That result isn't one of the bet's choices.",
  settlement_affected_users_changed: "Players changed while points were being settled. Try again.",
};

function betErrorMessage(error: BackendError) {
  return (error.code && betErrors[error.code]) ?? backendErrorMessage(error);
}
