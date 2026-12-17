import { cardFace } from "@/features/bets/cards";
import { describe, expect, it } from "vitest";
import { deciding, rulesFromConfig, stillToPlay, type JackblackGame } from "./jackblack";
import { gamePlayers } from "./card-game";

const A = "123e4567-e89b-42d3-a456-426614174001";
const B = "123e4567-e89b-42d3-a456-426614174002";
const C = "123e4567-e89b-42d3-a456-426614174003";

const hand = (cards: string[], current = false) => ({
  cards,
  total: 0,
  soft: false,
  stakeCents: 100,
  doubled: false,
  done: false,
  current,
});

describe("jackblack rules", () => {
  it("reads rules back from a bet's config", () => {
    expect(
      rulesFromConfig({
        doubling: "no",
        splitting: "no",
        blackjackPays: "6:5",
        decisionSec: 15,
        minPlayers: 3,
        maxPlayers: 5,
      }),
    ).toEqual({
      doubling: false,
      splitting: false,
      blackjackPays: "6:5",
      decisionSec: 15,
      minPlayers: 3,
      maxPlayers: 5,
    });
  });
});

describe("jackblack game", () => {
  const game: JackblackGame = {
    mode: "jackblack",
    phase: "play",
    round: 1,
    rounds: 3,
    order: [A, B, C],
    dealerId: A,
    dealer: ["9H", "??"],
    // B plays first (left of the dealer), C waits for their turn.
    turnId: B,
    seats: [
      { userId: B, hands: [hand(["TS", "2C"], true)] },
      { userId: C, hands: [hand(["TH", "3C"])] },
    ],
  };

  it("knows whose turn it is and who still has a hand to play", () => {
    expect(deciding(game, B)).toBe(true);
    expect(deciding(game, C)).toBe(false);
    expect(deciding(game, A)).toBe(false);
    expect(deciding({ ...game, phase: "dealer" }, B)).toBe(false);
    expect(stillToPlay(game.seats![1]!)).toBe(true);
    expect(stillToPlay({ userId: C, hands: [{ ...hand(["TH", "3C"]), done: true }] })).toBe(false);
    expect(gamePlayers(game)).toEqual([A, B, C]);
    expect(gamePlayers({ mode: "jackblack", phase: "waiting", players: [A] })).toEqual([A]);
  });

  it("shows card faces", () => {
    expect(cardFace("TH")).toEqual({ rank: "10", suit: "♥", red: true });
    expect(cardFace("AS")).toEqual({ rank: "A", suit: "♠", red: false });
    expect(cardFace("??")).toBeNull();
  });
});
