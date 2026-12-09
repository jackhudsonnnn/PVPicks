import { describe, expect, it } from "vitest";
import type { Bet } from "./api";
import type { HoldemGame } from "./holdem";
import type { JackblackGame } from "./jackblack";
import { holdemSeatMarks } from "./holdem-game";
import { jackblackSeatMarks, jackblackViewedId } from "./jackblack-game";
import { pickSeatMarks } from "./seat-marks";

const [me, a, b, c] = ["a", "b", "c", "d"].map(
  (x) => `123e4567-e89b-42d3-a456-42661417400${x}`,
) as [string, string, string, string];
const deadline = "2026-12-08T12:00:30Z";

const locked: Bet = {
  id: "123e4567-e89b-42d3-a456-426614174099",
  tableId: "123e4567-e89b-42d3-a456-426614174098",
  proposerId: a,
  modeId: "u2pick",
  config: {},
  question: "Q?",
  choices: ["Yes", "No"],
  wagerCents: 100,
  forFun: false,
  status: "PENDING",
  locksAt: "2026-11-13T12:02:00Z",
  createdAt: "2026-11-13T12:00:00Z",
  pointsSettled: false,
  pickCount: 2,
  myPick: "Yes",
  myParticipation: "picked",
  viewerCanCall: false,
  viewerCanOverride: false,
  participantIds: [me, b],
  picks: [
    { userId: me, choice: "Yes" },
    { userId: b, choice: "No" },
  ],
};

describe("pick seat marks (U2Pick and sports)", () => {
  it("marks nobody while the bet is open or locked: picks stay off the felt", () => {
    for (const status of ["ACTIVE", "PENDING"] as const)
      for (const id of [me, a, b]) expect(pickSeatMarks({ ...locked, status }, id)).toEqual({});
  });

  it("glows the winners once it resolves, and nobody when it's washed", () => {
    const settled = { ...locked, status: "SETTLED" as const, winningChoice: "Yes" };
    expect(pickSeatMarks(settled, me)).toEqual({ result: { key: settled.id, won: true } });
    expect(pickSeatMarks(settled, b)).toEqual({});
    expect(pickSeatMarks({ ...locked, status: "WASHED" }, me)).toEqual({});
  });
});

describe("Hold'em seat marks", () => {
  const hand = {
    phase: "play",
    order: [me, a, b],
    buttonId: a,
    toActId: me,
    deadline,
    seats: [
      { userId: me, committed: 0, contributed: 0, folded: false, allIn: false },
      { userId: a, committed: 200, contributed: 200, folded: false, allIn: false },
      { userId: b, committed: 0, contributed: 100, folded: true, allIn: false },
    ],
    me: { hole: ["AS", "KD"], handName: "Ace high" },
  } as HoldemGame;

  it("rings whoever acts, marks the button, dims folds, shows street bets as chips and cards under the names", () => {
    const marks = holdemSeatMarks(hand, 30, me);
    expect(marks(me)).toEqual({
      dealer: false,
      out: false,
      turn: { deadline, seconds: 30 },
      cards: { codes: ["AS", "KD"], big: true, under: true, label: "Ace high" },
    });
    expect(marks(a)).toEqual({
      dealer: true,
      out: false,
      betCents: 200,
      cards: { codes: ["??", "??"], under: true },
    });
    // Folded: no cards left in front of them.
    expect(marks(b)).toEqual({ dealer: false, out: true });
    expect(marks(c)).toEqual({});
  });

  it("floats each hand's result once, with the cards shown at a showdown, then the game's", () => {
    const history = [
      {
        number: 3,
        buttonId: a,
        deltas: { [me]: 150, [a]: -150 },
        shown: { [me]: ["AS", "KD"] },
        handNames: { [me]: "Pair of kings" },
      },
    ];
    const results = { ...hand, phase: "results", history } as unknown as HoldemGame;
    const marks = holdemSeatMarks(results, 30, me);
    expect(marks(me)).toEqual({
      dealer: false,
      result: { key: "hand-3", cents: 150 },
      cards: { codes: ["AS", "KD"], big: true, under: true, label: "Pair of kings" },
    });
    expect(marks(a)).toEqual({ dealer: true, result: { key: "hand-3", cents: -150 } });
    const done = { ...hand, phase: "done", totals: { [a]: -40 } } as HoldemGame;
    expect(holdemSeatMarks(done, 30, me)(a)).toEqual({ result: { key: "done", cents: -40 } });
  });

  it("marks nobody while players join, or with no game read yet", () => {
    expect(holdemSeatMarks({ phase: "waiting", players: [me] } as HoldemGame, 30)(me)).toEqual({});
    expect(holdemSeatMarks(undefined, 30)(me)).toEqual({});
  });
});

describe("Jackblack seat marks", () => {
  const cardHand = (total: number, stakeCents: number, result?: "bust") => ({
    cards: ["KS", "9H"],
    total,
    soft: false,
    stakeCents,
    doubled: false,
    done: false,
    current: false,
    ...(result ? { result } : {}),
  });
  const round = {
    phase: "play",
    order: [a, me, b],
    dealerId: a,
    dealer: ["7C", "??"],
    turnId: me,
    deadline,
    seats: [
      { userId: me, hands: [cardHand(19, 100), cardHand(12, 100)] },
      { userId: b, hands: [cardHand(24, 200, "bust")] },
    ],
  } as JackblackGame;
  const dealerCards = { codes: ["7C", "??"], big: true, label: undefined };

  it("rings whoever acts, puts the dealer's hand at the dealer, dims all-bust seats and shows each stake", () => {
    const marks = jackblackSeatMarks(round, 20, me);
    expect(marks(me)).toEqual({
      viewable: true,
      viewed: true,
      turn: { deadline, seconds: 20 },
      out: false,
      betCents: 200,
    });
    expect(marks(a)).toEqual({ dealer: true, cards: dealerCards });
    expect(marks(b)).toEqual({ viewable: true, viewed: false, out: true, betCents: 200 });
  });

  it("rings the dealer on their turn, with their total under their cards", () => {
    const dealing = {
      ...round,
      phase: "dealer",
      turnId: undefined,
      dealer: ["7C", "KD"],
      dealerTotal: 17,
    } as JackblackGame;
    expect(jackblackSeatMarks(dealing, 20)(a)).toEqual({
      dealer: true,
      cards: { codes: ["7C", "KD"], big: true, label: "17" },
      turn: { deadline, seconds: 20 },
    });
  });

  it("floats each round's result, the dealer's too", () => {
    const history = [
      {
        number: 2,
        dealerId: a,
        dealer: ["7C", "KD", "9S"],
        dealerTotal: 26,
        dealerDeltaCents: -50,
        seats: [{ userId: me, deltaCents: 50, hands: [] }],
      },
    ];
    const results = { ...round, phase: "results", history } as unknown as JackblackGame;
    const marks = jackblackSeatMarks(results, 20);
    expect(marks(a)).toEqual({
      dealer: true,
      cards: { codes: ["7C", "KD", "9S"], big: true, label: "Bust" },
      result: { key: "round-2", cents: -50 },
    });
    expect(marks(me)).toEqual({
      viewable: true,
      viewed: false,
      result: { key: "round-2", cents: 50 },
    });
  });

  it("shows yours on your turn, else the tapped seat, else yours, else whoever's turn it is", () => {
    expect(jackblackViewedId(round, me, b)).toBe(me);
    expect(jackblackViewedId({ ...round, turnId: b } as JackblackGame, me, b)).toBe(b);
    expect(jackblackViewedId(round, me, undefined)).toBe(me);
    expect(jackblackViewedId(round, a, "nobody")).toBe(me);
    expect(jackblackViewedId({ ...round, turnId: b } as JackblackGame, a, undefined)).toBe(b);
  });
});
