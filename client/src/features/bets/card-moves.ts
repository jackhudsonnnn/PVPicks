import { z } from "zod";

/**
 * Your in-game buttons in a card game, as the server sends them with the game (`moves`; absent when you've nothing to
 * do): whether it's your move, and each button's move and whether it's allowed now. The client renders them and never
 * works out whose turn it is or what a hand allows.
 */
export const movesSchema = z.object({
  /** Your turn, or the dealer's button. */
  yourMove: z.boolean(),
  options: z.array(
    z.object({
      action: z.enum([
        "hit",
        "stand",
        "double",
        "split",
        "deal",
        "fold",
        "check",
        "call",
        "raise",
        "all_in",
        "check_fold",
        "call_any",
      ]),
      enabled: z.boolean(),
      /** What a call costs. */
      amount: z.number().int().nonnegative().optional(),
      /** A raise's bounds (raise-to totals). */
      min: z.number().int().nonnegative().optional(),
      max: z.number().int().nonnegative().optional(),
      /** A pre-move that's set: tapping it again clears it. */
      armed: z.boolean().optional(),
      /** The wording where one move reads two ways: the dealer's flip, hit or stand; a raise that's the first bet. */
      as: z.enum(["flip", "hit", "stand", "bet"]).optional(),
    }),
  ),
});

export type GameMoves = z.infer<typeof movesSchema>;
export type GameMove = GameMoves["options"][number];
/** What a move sends: a button's action, or clearing a pre-move. */
export type GameAction = GameMove["action"] | "no_pre_move";
