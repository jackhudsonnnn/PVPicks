import { describe, expect, it } from "vitest";
import type { Bet } from "./api";
import {
  activeHint,
  choiceTallies,
  exitLeft,
  exitSecondsLeft,
  formatClock,
  myResultCents,
  secondsLeft,
  ticketStatus,
  windowLeft,
} from "./ticket-model";

const me = "123e4567-e89b-42d3-a456-426614174000";
const a = "123e4567-e89b-42d3-a456-426614174001";
const b = "123e4567-e89b-42d3-a456-426614174002";

const active: Bet = {
  id: "123e4567-e89b-42d3-a456-426614174010",
  tableId: "123e4567-e89b-42d3-a456-426614174020",
  proposerId: a,
  modeId: "u2pick",
  config: {},
  question: "Spill?",
  choices: ["Yes", "No", "Maybe"],
  wagerCents: 150,
  forFun: false,
  status: "ACTIVE",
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
  participantIds: [],
};

const locked: Bet = {
  ...active,
  status: "PENDING",
  picks: [
    { userId: me, choice: "Yes" },
    { userId: a, choice: "Yes" },
    { userId: b, choice: "No" },
  ],
  participantIds: [me, a, b],
};

describe("ticket model", () => {
  it("maps server statuses to ticket statuses", () => {
    expect(ticketStatus(active)).toBe("active");
    expect(ticketStatus({ ...locked, status: "SETTLED" })).toBe("resolved");
    expect(ticketStatus({ ...locked, status: "WASHED" })).toBe("washed");
  });

  it("counts down to the lock time and never goes negative", () => {
    const now = Date.parse("2026-11-13T12:00:30.200Z");
    expect(secondsLeft(active, now)).toBe(90);
    expect(formatClock(90)).toBe("1:30");
    expect(formatClock(7509)).toBe("2:05:09");
    expect(formatClock(30 * 86_400 + 4 * 3600)).toBe("30d 4h");
    expect(secondsLeft(active, Date.parse("2026-11-13T12:05:00Z"))).toBe(0);
  });

  it("measures the share of the pick window still to run, for the fuse", () => {
    const opened = Date.parse(active.createdAt);
    const locks = Date.parse(active.locksAt);
    expect(windowLeft(active, opened)).toBe(1);
    expect(windowLeft(active, opened + (locks - opened) / 4)).toBeCloseTo(0.75);
    expect(windowLeft(active, locks + 1000)).toBe(0);
    expect(windowLeft(active, opened - 5000)).toBe(1);
    expect(windowLeft({ ...active, createdAt: active.locksAt }, opened)).toBe(0);
  });

  it("keeps picks private until lock", () => {
    expect(choiceTallies(active)).toBeNull();
  });

  it("tallies revealed picks", () => {
    expect(choiceTallies(locked)).toEqual([
      { choice: "Yes", count: 2, pct: 67 },
      { choice: "No", count: 1, pct: 33 },
      { choice: "Maybe", count: 0, pct: 0 },
    ]);
  });

  it("shows your result only on a resolved bet you picked", () => {
    const resolved = { ...locked, status: "SETTLED" as const, deltasCents: { [b]: -150 } };
    expect(myResultCents(resolved, me)).toBe(0);
    expect(myResultCents({ ...resolved, deltasCents: { [me]: 75 } }, me)).toBe(75);
    expect(myResultCents(locked, me)).toBeNull();
    expect(
      myResultCents({ ...resolved, myPick: null, myParticipation: "no_guess" }, me),
    ).toBeNull();
  });

  it("explains what tapping a choice does", () => {
    expect(
      activeHint({ ...active, myPick: null, myParticipation: "not_joined" }, null, "1.50"),
    ).toBe("1.50 pts goes in the pot when picks lock.");
    expect(activeHint(active, "The server's reason.", "1.50")).toBe("The server's reason.");
    expect(activeHint({ ...active, myPick: null, myParticipation: "no_guess" }, null, "1.50")).toBe(
      "Tap a choice to get in the pot.",
    );
    expect(activeHint(active, null, "1.50")).toBe("Tap again to clear your guess.");
    expect(activeHint(active, null, "1.50", { leaving: true })).toBe(
      "Picks are closed. Tap your pick to leave the bet.",
    );
    expect(activeHint(active, null, "1.50", { leaving: false })).toBe(
      "Picks are closed. Locking soon.",
    );
    expect(
      activeHint({ ...active, myPick: null, myParticipation: "no_guess" }, null, "1.50", {
        leaving: true,
      }),
    ).toBe("Picks are closed. Locking soon.");
  });

  it("counts the exit window from the server's leaveUntil once picks close", () => {
    const closing = { ...active, leaveUntil: "2026-11-13T12:02:10Z" };
    const at = (time: string) => Date.parse(`2026-11-13T${time}Z`);
    expect(exitSecondsLeft(closing, at("12:01:59"))).toBe(0);
    expect(exitSecondsLeft(closing, at("12:02:00"))).toBe(10);
    expect(exitSecondsLeft(closing, at("12:02:07.5"))).toBe(3);
    expect(exitSecondsLeft(closing, at("12:02:11"))).toBe(0);
    expect(exitLeft(closing, at("12:02:05"))).toBe(0.5);
    // Card games have no exit window.
    expect(exitSecondsLeft(active, at("12:02:05"))).toBe(0);
  });
});
