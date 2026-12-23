import { describe, expect, it } from "vitest";
import type { Bet } from "./api";
import type { HoldemGame } from "./holdem";
import type { JackblackGame } from "./jackblack";
import { holdemSeatMarks } from "./holdem-game";
import { jackblackSeatMarks } from "./jackblack-game";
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
  resultFinal: false,
  pickCount: 2,
  myPick: "Yes",
  myParticipation: "picked",
  viewerCanCall: false,
  viewerCanOverride: false,
  viewerCanJoin: false,
  viewerCanRematch: false,
  viewerCanVote: false,
  participantIds: [me, b],
  picks: [
    { userId: me, choice: "Yes" },
    { userId: b, choice: "No" },
  ],
};

describe("pick seat marks (U2Pick and sports)", () => {
  it("marks nobody while the bet is open, then tags each player's side once it locks", () => {
    for (const id of [me, a, b])
      expect(pickSeatMarks({ ...locked, status: "ACTIVE" }, id)).toEqual({});
    expect(pickSeatMarks(locked, me)).toEqual({ side: "Yes" });
    expect(pickSeatMarks(locked, b)).toEqual({ side: "No" });
    expect(pickSeatMarks(locked, a)).toEqual({});
  });

  it("glows the winners once it resolves, and nobody when it's washed", () => {
    const settled = { ...locked, status: "SETTLED" as const, winningChoice: "Yes" };
    expect(pickSeatMarks(settled, me)).toEqual({
      side: "Yes",
      result: { key: settled.id, won: true },
    });
    expect(pickSeatMarks(settled, b)).toEqual({ side: "No" });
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

  it("rings whoever acts, marks the button, dims folds, shows street bets as chips and only your cards", () => {
    const marks = holdemSeatMarks(hand, 30, me);
    expect(marks(me)).toEqual({
      dealer: false,
      out: false,
      turn: { deadline, seconds: 30 },
      cards: { hands: [["AS", "KD"]], big: true, under: true, label: "Ace high" },
    });
    // Nobody else's cards until a showdown, not even backs.
    expect(marks(a)).toEqual({ dealer: true, out: false, betCents: 200 });
    expect(marks(b)).toEqual({ dealer: false, out: true, tag: "Fold" });
    const shoved = { ...hand, seats: [{ ...hand.seats![1]!, allIn: true }] } as HoldemGame;
    expect(holdemSeatMarks(shoved, 30, me)(a)).toMatchObject({ tag: "All in" });
    // All in is the whole (same) stack: the tag alone, no points chip.
    expect(holdemSeatMarks(shoved, 30, me)(a).betCents).toBeUndefined();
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
      cards: { hands: [["AS", "KD"]], big: true, under: true, label: "Pair of kings" },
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

  it("rings whoever acts, shows your hands and everyone else's totals, with a pill only above the wager", () => {
    const marks = jackblackSeatMarks(round, 20, me);
    expect(marks(me)).toEqual({
      cards: {
        hands: [
          ["KS", "9H"],
          ["KS", "9H"],
        ],
        big: true,
        under: true,
        badges: ["19", "12"],
      },
      // The split: two wagers in, as a pill on the felt.
      pill: "2x",
      turn: { deadline, seconds: 20 },
      out: false,
    });
    // The dealer's hand is in the middle (JackblackStage), not at their seat.
    expect(marks(a)).toEqual({ dealer: true });
    // One hand at the wager: no pill.
    expect(marks(b)).toEqual({ tag: "Bust", out: true });
    const doubled = {
      ...round,
      seats: [{ userId: b, hands: [{ ...cardHand(19, 200), doubled: true }] }],
    } as JackblackGame;
    expect(jackblackSeatMarks(doubled, 20, me)(b)).toEqual({
      tag: "19",
      pill: "2x",
      out: false,
    });
  });

  it("marks which of your split hands is in play, and none once you're done", () => {
    const playingSecond = {
      ...round,
      seats: [
        {
          userId: me,
          hands: [
            { ...cardHand(19, 100), done: true },
            { ...cardHand(12, 100), current: true },
          ],
        },
      ],
    } as JackblackGame;
    expect(jackblackSeatMarks(playingSecond, 20, me)(me).cards?.playing).toBe(1);
    expect(jackblackSeatMarks(round, 20, me)(me).cards?.playing).toBeUndefined();
  });

  it("rings the dealer on their turn", () => {
    const dealing = {
      ...round,
      phase: "dealer",
      turnId: undefined,
      dealer: ["7C", "KD"],
      dealerTotal: 17,
    } as JackblackGame;
    expect(jackblackSeatMarks(dealing, 20)(a)).toEqual({
      dealer: true,
      turn: { deadline, seconds: 20 },
    });
  });

  it("floats each round's result, the dealer's too, with the round's hands still shown", () => {
    const history = [
      {
        number: 2,
        dealerId: a,
        dealer: ["7C", "KD", "9S"],
        dealerTotal: 26,
        dealerDeltaCents: -50,
        seats: [{ userId: me, deltaCents: 50, hands: [{ ...cardHand(19, 100), result: "win" }] }],
      },
    ];
    const results = { ...round, phase: "results", history } as unknown as JackblackGame;
    const marks = jackblackSeatMarks(results, 20, me);
    expect(marks(a)).toEqual({ dealer: true, result: { key: "round-2", cents: -50 } });
    expect(marks(me)).toEqual({
      cards: { hands: [["KS", "9H"]], big: true, under: true, badges: ["Win"] },
      result: { key: "round-2", cents: 50 },
    });
  });
});
