import type { Bet, BetBoxFill, SuggestedBet } from "./api";
import { rulesFromConfig } from "./jackblack";
import { holdemRulesFromConfig } from "./holdem";
import type { ModeId, SettlerRule } from "./types";

/**
 * Terms that fill the propose form before the proposer sees it: a resent bet's, a typed bet's as the server read
 * them (the bet box), or a suggested bet's (its Edit button). Any field may be missing; the form keeps its starting value for it. `land` says where the sheet
 * opens: the preview (once the terms check out) or the mode's setup, with `needs` marking the fields to look at.
 */
export type ProposalSeed = {
  /** New for every handover, so the same terms handed over twice fill the form twice. */
  key: string;
  modeId: ModeId;
  gameId: string | null;
  includesOvertime: boolean | null;
  /** A sports bet's line, stat, players, targets and stats. */
  config: Record<string, unknown>;
  question: string | null;
  choices: string[] | null;
  settledBy: SettlerRule | null;
  /** 0 is a 4fun bet. */
  wagerCents: number | null;
  durationSec: number | null;
  /** A card game's settings, only those given (the rest keep the starting rules). */
  rules: object | null;
  land: "preview" | "setup";
  /** Setup fields to look at: game, line, stat, players, targets, question, choices, wager, window, rules. */
  needs: readonly string[];
  /** Where it came from: a resent bet starts its mode over if its terms stopped working; a typed bet doesn't. */
  source: "resend" | "typed" | "suggested";
  /** A suggested bet's id: sent in its own mode, the bet stays linked to it (marked edited when its terms changed). */
  suggestionId: string | null;
};

const CARD_GAMES: readonly ModeId[] = ["jackblack", "holdem"];

/** A finished bet's terms, to send again: on its preview, or a card game (which has none) on its setup. */
export function seedFromBet(bet: Bet): ProposalSeed {
  const card = CARD_GAMES.includes(bet.modeId);
  return {
    key: `resend:${bet.id}`,
    modeId: bet.modeId,
    gameId: bet.gameId ?? null,
    includesOvertime: bet.includesOvertime ?? null,
    config: card ? {} : bet.config,
    question: bet.modeId === "u2pick" ? bet.question : null,
    choices: bet.modeId === "u2pick" ? bet.choices : null,
    settledBy: bet.modeId === "u2pick" ? (bet.settledBy ?? "hosts") : null,
    wagerCents: bet.forFun ? 0 : bet.wagerCents,
    durationSec: (Date.parse(bet.locksAt) - Date.parse(bet.createdAt)) / 1000,
    rules:
      bet.modeId === "jackblack"
        ? rulesFromConfig(bet.config)
        : bet.modeId === "holdem"
          ? holdemRulesFromConfig(bet.config)
          : null,
    land: card ? "setup" : "preview",
    needs: [],
    source: "resend",
    suggestionId: null,
  };
}

/** A typed bet's reading (`entryId`) filled into the form: a custom question lands like any setup. */
export function seedFromFill(entryId: string, fill: BetBoxFill): ProposalSeed {
  const seed = fill.seed;
  return {
    key: `typed:${entryId}:${fill.mode}`,
    modeId: fill.mode,
    gameId: seed.gameId,
    includesOvertime: seed.includesOvertime,
    config: seed.config ?? {},
    question: seed.question,
    choices: seed.choices,
    settledBy: seed.settledBy,
    wagerCents: seed.wagerCents,
    durationSec: seed.durationSec,
    rules: seed.rules,
    land: fill.landing === "preview" ? "preview" : "setup",
    needs: fill.needs,
    source: "typed",
    suggestionId: null,
  };
}

/**
 * A suggested bet opened in the sheet, with the wager and window left on its chips: on Preview (the ticket's send
 * arrow) or its mode's setup (its Edit button). `handover` tells apart two openings of the same ticket.
 */
export function seedFromSuggestion(
  item: SuggestedBet,
  wagerCents: number,
  windowSec: number,
  handover: number,
  land: "preview" | "setup",
): ProposalSeed {
  const card = CARD_GAMES.includes(item.modeId);
  return {
    key: `suggested:${item.suggestionId}:${handover}`,
    modeId: item.modeId,
    gameId: item.gameId,
    includesOvertime: item.includesOvertime,
    config: card ? {} : item.config,
    question: null,
    choices: null,
    settledBy: null,
    wagerCents,
    durationSec: windowSec,
    rules: card ? item.rules : null,
    land,
    needs: [],
    source: "suggested",
    suggestionId: item.suggestionId,
  };
}
