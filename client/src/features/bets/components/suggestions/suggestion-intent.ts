import type { SuggestedBet } from "@/features/bets/api";
import type { BetIntent } from "@/features/bets/actions";
import { jackblackRulesSchema } from "@/features/bets/jackblack";
import { holdemRulesSchema } from "@/features/bets/holdem";

const SPORTS = [
  "spreads",
  "totals",
  "player_props",
  "king_of_the_hill",
  "next_score",
  "predict_drive",
] as const;
type SportsMode = (typeof SPORTS)[number];
const isSports = (mode: string): mode is SportsMode => (SPORTS as readonly string[]).includes(mode);

/**
 * The proposal of a suggested bet exactly as the server served it, with the wager and window the player left on the
 * ticket and its suggestion id. The terms are the server's own (config, rules); this only puts them in the proposal's
 * shape. Null when the server sent a card game without rules the proposal reads (an out-of-date app).
 */
export function suggestionIntent(
  item: SuggestedBet,
  tableId: string,
  wagerCents: number,
  durationSec: number,
): BetIntent | null {
  const { config } = item;
  if (isSports(item.modeId)) {
    if (!item.gameId) return null;
    const numbers = (value: unknown) =>
      Array.isArray(value) ? value.filter((v): v is number => typeof v === "number") : [];
    const texts = (value: unknown) =>
      Array.isArray(value) ? value.filter((v): v is string => typeof v === "string") : [];
    return {
      kind: "propose-sports",
      tableId,
      proposal: {
        modeId: item.modeId,
        gameId: item.gameId,
        line: typeof config["line"] === "number" ? config["line"] : null,
        stat: typeof config["stat"] === "string" ? config["stat"] : null,
        stats: texts(config["stats"]),
        players: texts(config["players"]),
        targets: numbers(config["targets"]),
        includesOvertime: item.includesOvertime ?? true,
        wagerCents,
        durationSec,
        suggestionId: item.suggestionId,
      },
    };
  }
  if (item.modeId === "jackblack") {
    const rules = jackblackRulesSchema.safeParse(item.rules);
    return rules.success
      ? {
          kind: "propose-jackblack",
          tableId,
          rules: rules.data,
          wagerCents,
          durationSec,
          suggestionId: item.suggestionId,
        }
      : null;
  }
  const rules = holdemRulesSchema.safeParse(item.rules);
  return rules.success
    ? {
        kind: "propose-holdem",
        tableId,
        rules: rules.data,
        wagerCents,
        durationSec,
        suggestionId: item.suggestionId,
      }
    : null;
}
