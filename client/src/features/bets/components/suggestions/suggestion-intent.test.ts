import { describe, expect, it } from "vitest";
import type { SuggestedBet } from "@/features/bets/api";
import { suggestionIntent } from "./suggestion-intent";

const TABLE = "11111111-1111-4111-8111-111111111111";
const ID = "22222222-2222-4222-8222-222222222222";

function item(overrides: Partial<SuggestedBet>): SuggestedBet {
  return {
    suggestionId: ID,
    position: 1,
    modeId: "spreads",
    league: "NBA",
    gameId: "NBA-1",
    config: { line: -3.5 },
    rules: null,
    includesOvertime: true,
    question: "BOS -3.5 vs NYK?",
    choices: ["BOS", "NYK"],
    wagerCents: 500,
    windowSec: 120,
    ...overrides,
  };
}

describe("a suggested bet's proposal", () => {
  it("sends a sports bet's terms as served, with the ticket's wager and window and its suggestion", () => {
    const intent = suggestionIntent(
      item({
        modeId: "player_props",
        config: { line: 24.5, stat: "points", players: ["p1"] },
        includesOvertime: false,
      }),
      TABLE,
      0,
      60,
    );
    expect(intent).toEqual({
      kind: "propose-sports",
      tableId: TABLE,
      proposal: {
        modeId: "player_props",
        gameId: "NBA-1",
        line: 24.5,
        stat: "points",
        stats: [],
        players: ["p1"],
        targets: [],
        includesOvertime: false,
        wagerCents: 0,
        durationSec: 60,
        suggestionId: ID,
      },
    });
  });

  it("sends a card game's rules in the proposal's shape", () => {
    const rules = {
      doubling: true,
      splitting: false,
      blackjackPays: "3:2",
      decisionSec: 20,
      minPlayers: 2,
      maxPlayers: 6,
    };
    expect(
      suggestionIntent(
        item({ modeId: "jackblack", league: "CARD_GAMES", gameId: null, config: {}, rules }),
        TABLE,
        100,
        30,
      ),
    ).toEqual({
      kind: "propose-jackblack",
      tableId: TABLE,
      rules,
      wagerCents: 100,
      durationSec: 30,
      suggestionId: ID,
    });
  });

  it("has nothing to send for rules it can't read or a sports bet without its game", () => {
    expect(
      suggestionIntent(
        item({ modeId: "holdem", league: "CARD_GAMES", gameId: null, rules: { decisionSec: "x" } }),
        TABLE,
        100,
        30,
      ),
    ).toBeNull();
    expect(suggestionIntent(item({ gameId: null }), TABLE, 100, 30)).toBeNull();
  });
});
