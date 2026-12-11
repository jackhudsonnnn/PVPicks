import { z } from "zod";
import type { AllParse, ParsesSpec, Spec } from "@/lib/api-spec";
import { read, request } from "@/lib/api-client";
import type { Bet } from "./api";
import { jackblackGameSchema, rulesFromConfig } from "./jackblack";
import { holdemGameSchema, holdemRulesFromConfig } from "./holdem";

/** A card game (Jackblack or Hold'em) as the viewer sees it; `mode` says which. */
const cardGameSchema = z.discriminatedUnion("mode", [jackblackGameSchema, holdemGameSchema]);
export type CardGame = z.infer<typeof cardGameSchema>;
export type CardMode = CardGame["mode"];

export const isCardMode = (mode: string | undefined): mode is CardMode =>
  mode === "jackblack" || mode === "holdem";

export async function getCardGame(betId: string, signal?: AbortSignal) {
  return read(
    await request(`/bets/${encodeURIComponent(betId)}/game`, signal ? { signal } : undefined),
    cardGameSchema,
  );
}

/** The game if it's `mode`'s, typed as that mode's game. */
export function gameOf<M extends CardMode>(game: CardGame | undefined, mode: M) {
  return game?.mode === mode ? (game as Extract<CardGame, { mode: M }>) : undefined;
}

/** Everyone in the game: the joined players while waiting, then the dealing or seating order. */
export function gamePlayers(game: CardGame) {
  return game.order ?? game.players ?? [];
}

/** The rules every card game shares, from the bet's config: its decision timer and most players. */
export function cardRules(bet: Bet): { decisionSec: number; maxPlayers: number } {
  return bet.modeId === "holdem"
    ? holdemRulesFromConfig(bet.config ?? {})
    : rulesFromConfig(bet.config ?? {});
}

/** `tsc` fails here when the spec and the game schemas drift apart (`npm run gen:api` after a spec change). */
export type CardGameParsesSpec = AllParse<
  [
    ParsesSpec<Spec["JackblackGame"], typeof jackblackGameSchema>,
    ParsesSpec<Spec["HoldemGame"], typeof holdemGameSchema>,
  ]
>;
