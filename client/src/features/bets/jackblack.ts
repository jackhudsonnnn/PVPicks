import { z } from "zod";
import { idSchema } from "@/lib/api-client";
import { movesSchema } from "./card-moves";

/**
 * Jackblack (domain rules, "Jackblack"): everyone who joins deals once, in a random order, and banks
 * that round against the rest. Players act in turn from the dealer's left, as at a casino, each move dealt at once
 * (owner decision, 2026-11-26). The server owns the shoe and every rule, limit and worst case; this
 * module reads the rules and the game.
 */

export interface JackblackRules {
  doubling: boolean;
  /** A seat may split once a round (owner decision, 2026-12-09). */
  splitting: boolean;
  blackjackPays: "3:2" | "6:5";
  decisionSec: number;
  /** Fewer at the deal washes; joins stop at the most (the dealer counts). */
  minPlayers: number;
  maxPlayers: number;
}

/** The rules a proposal sends; the server holds their limits and defaults (`GET /modes`). */
export const jackblackRulesSchema = z.object({
  doubling: z.boolean(),
  splitting: z.boolean(),
  blackjackPays: z.enum(["3:2", "6:5"]),
  decisionSec: z.number().int(),
  minPlayers: z.number().int(),
  maxPlayers: z.number().int(),
}) satisfies z.ZodType<JackblackRules>;

/** Reads rules back from a bet's config (booleans are stored as "yes"/"no"). */
export function rulesFromConfig(config: Record<string, unknown>): JackblackRules {
  const num = (key: "decisionSec" | "minPlayers" | "maxPlayers") => Number(config[key]);
  return {
    doubling: config["doubling"] !== "no",
    splitting: config["splitting"] !== "no",
    blackjackPays: config["blackjackPays"] === "6:5" ? "6:5" : "3:2",
    decisionSec: num("decisionSec"),
    minPlayers: num("minPlayers"),
    maxPlayers: num("maxPlayers"),
  };
}

const card = z.string().regex(/^([A2-9TJQK][SHDC]|\?\?)$/);
const handSchema = z.object({
  cards: z.array(card),
  total: z.number().int(),
  soft: z.boolean(),
  stakeCents: z.number().int(),
  doubled: z.boolean(),
  done: z.boolean(),
  /** The hand being played right now (on the acting seat only). */
  current: z.boolean(),
  result: z.enum(["win", "blackjack", "push", "lose", "bust"]).optional(),
  deltaCents: z.number().int().optional(),
});
const seatSchema = z.object({
  userId: idSchema,
  /** Every seat's hands, live and finished: cards are public (domain rules, "Jackblack", "Who sees what"). */
  hands: z.array(handSchema),
  /** In a finished round. */
  deltaCents: z.number().int().optional(),
});
const roundSchema = z.object({
  number: z.number().int(),
  dealerId: idSchema,
  dealer: z.array(card),
  dealerTotal: z.number().int(),
  dealerDeltaCents: z.number().int(),
  seats: z.array(seatSchema),
});
export const jackblackGameSchema = z.object({
  mode: z.literal("jackblack"),
  /** Your buttons in the game. */
  moves: movesSchema.optional(),
  /** "results": the pause after a round, showing how it went (its results are the last of `history`). */
  phase: z.enum(["waiting", "play", "dealer", "results", "done"]),
  /** While waiting: who has joined, in joining order. */
  players: z.array(idSchema).optional(),
  round: z.number().int().optional(),
  rounds: z.number().int().optional(),
  /** The dealing order. */
  order: z.array(idSchema).optional(),
  dealerId: idSchema.optional(),
  dealer: z.array(card).optional(),
  dealerTotal: z.number().int().optional(),
  /** While players act: whose turn it is (one seat at a time, from the dealer's left; owner decision, 2026-11-26). */
  turnId: idSchema.optional(),
  deadline: z.string().datetime({ offset: true }).optional(),
  seats: z.array(seatSchema).optional(),
  totals: z.record(idSchema, z.number().int()).optional(),
  history: z.array(roundSchema).optional(),
  /** Each round's shoe commitment from the deal; its deck count and seed once the game is over. */
  shuffles: z
    .array(
      z.object({
        round: z.number().int().min(1),
        commitment: z.string().regex(/^[0-9a-f]{64}$/),
        decks: z.number().int().min(1).max(8).optional(),
        seed: z
          .string()
          .regex(/^[0-9a-f]{64}$/)
          .optional(),
      }),
    )
    .optional(),
});

export type JackblackGame = z.infer<typeof jackblackGameSchema>;
export type JackblackSeat = z.infer<typeof seatSchema>;
export type JackblackHand = z.infer<typeof handSchema>;

/** The viewer's seat this round, when they're sitting (not dealing). */
export function mySeat(game: JackblackGame, userId: string) {
  return game.seats?.find((s) => s.userId === userId);
}

/** Whether it's the viewer's turn to play. */
export function deciding(game: JackblackGame, userId: string) {
  return game.phase === "play" && game.turnId === userId;
}

/** Whether a seat still has a hand to play this round (its turn is now or still to come). */
export function stillToPlay(seat: JackblackSeat) {
  return seat.hands.some((h) => !h.done);
}
