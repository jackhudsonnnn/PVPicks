import { describe, expect, it } from "vitest";
import type { Bet } from "./api";
import type { Table } from "@/features/tables/api";
import { table } from "@/test/api-fixtures";
import {
  activeHint,
  choiceTallies,
  formatClock,
  myResultCents,
  potCents,
  proposeBlock,
  u2pickBlock,
  secondsLeft,
  ticketStatus,
  windowLeft,
  gameBlock,
  sportsModeBlock,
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
  pointsSettled: false,
  pickCount: 2,
  myPick: "Yes",
  myParticipation: "picked",
  viewerCanCall: false,
  viewerCanOverride: false,
  viewerCanJoin: false,
  viewerCanRematch: false,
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

  it("keeps picks and the pot private until lock", () => {
    expect(choiceTallies(active)).toBeNull();
    expect(potCents(active)).toBeNull();
  });

  it("tallies revealed picks into the pot", () => {
    expect(choiceTallies(locked)).toEqual([
      { choice: "Yes", count: 2, pct: 67 },
      { choice: "No", count: 1, pct: 33 },
      { choice: "Maybe", count: 0, pct: 0 },
    ]);
    expect(potCents(locked)).toBe(450);
    expect(potCents({ ...locked, forFun: true })).toBe(0);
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
      activeHint({ ...active, myPick: null, myParticipation: "not_joined" }, true, "1.50"),
    ).toBe("1.50 pts goes in the pot when picks lock.");
    expect(activeHint(active, false, "1.50")).toMatch(/turned off betting/);
    expect(activeHint({ ...active, myPick: null, myParticipation: "no_guess" }, true, "1.50")).toBe(
      "Tap a choice to get in the pot.",
    );
    expect(activeHint(active, true, "1.50")).toBe("Tap again to clear your guess.");
  });
});

describe("who can propose", () => {
  const table: Table = {
    id: active.tableId,
    name: "T",
    emoji: "🍺",
    memberIds: [me, a],
    hostIds: [a],
    hostsOnlyBets: false,
    u2pickEnabled: true,
    pollsEnabled: true,
    jackblackAccess: "everyone" as const,
    holdemAccess: "everyone" as const,
    sportsModesOff: [] as (
      "totals" | "spreads" | "player_props" | "king_of_the_hill" | "next_score"
    )[],
    leaguesOff: [] as ("NBA" | "NFL")[],
    quickPicksEnabled: false,
    quickPickSharing: false,
    disabledPermissions: {},
  };

  it("allows members with betting on", () => {
    expect(proposeBlock(table, me)).toBeNull();
  });

  it("explains each block", () => {
    expect(proposeBlock({ ...table, disabledPermissions: { [me]: ["bets"] } }, me)).toMatch(
      /turned off betting/,
    );
    expect(proposeBlock({ ...table, hostsOnlyBets: true }, me)).toMatch(/Only hosts/);
    expect(proposeBlock({ ...table, hostsOnlyBets: true }, a)).toBeNull();
    expect(proposeBlock({ ...table, u2pickEnabled: false }, a)).toBeNull();
    expect(u2pickBlock({ ...table, u2pickEnabled: false })).toMatch(/U2Pick/);
    expect(u2pickBlock(table)).toBeNull();
  });

  it("explains the same blocks from your summary of a table (the game page)", () => {
    const summary = {
      id: table.id,
      name: table.name,
      emoji: table.emoji,
      host: false,
      hostsOnlyBets: false,
      memberCount: 2,
      memberPreview: [],
      sportsModesOff: [],
      leaguesOff: [],
      myDisabledPermissions: [] as "bets"[],
      joinedAt: "2026-11-01T00:00:00Z",
    };
    expect(proposeBlock(summary, me)).toBeNull();
    expect(proposeBlock({ ...summary, myDisabledPermissions: ["bets"] }, me)).toMatch(
      /turned off betting/,
    );
    expect(proposeBlock({ ...summary, hostsOnlyBets: true }, me)).toMatch(/Only hosts/);
    expect(proposeBlock({ ...summary, hostsOnlyBets: true, host: true }, me)).toBeNull();
  });
});

describe("bet types blocks", () => {
  it("names the mode or league a host turned off", () => {
    expect(
      sportsModeBlock(
        { ...table, sportsModesOff: ["player_props"] },
        "player_props",
        "Player Props",
      ),
    ).toBe("A host turned off Player Props at this table.");
    expect(sportsModeBlock(table, "player_props", "Player Props")).toBeNull();
    expect(sportsModeBlock({ ...table, leaguesOff: ["NBA", "NFL"] }, "spreads", "Spreads")).toMatch(
      /sports bets/,
    );
    expect(gameBlock({ ...table, leaguesOff: ["NFL"] }, "NFL")).toBe(
      "A host turned off NFL bets at this table.",
    );
    expect(gameBlock({ ...table, leaguesOff: ["NFL"] }, "NBA")).toBeNull();
    // Every sports mode off greys the game, whichever league.
    expect(
      gameBlock(
        {
          ...table,
          sportsModesOff: ["spreads", "totals", "player_props", "king_of_the_hill", "next_score"],
        },
        "NBA",
      ),
    ).toMatch(/sports bets/);
  });
});
