import { describe, expect, it } from "vitest";
import { gamesForPicking, proposableGames, scoreLine, snapTo } from "./sports-model";
import type { TickerGame } from "@/features/sports/api";

const game = (id: string, status: TickerGame["status"], startsAt: string): TickerGame => ({
  id,
  league: "NBA",
  dev: false,
  status,
  startsAt,
  home: { abbreviation: "BOS", score: status === "SCHEDULED" ? null : 101 },
  away: { abbreviation: "NYK", score: status === "SCHEDULED" ? null : 98 },
  observedAt: startsAt,
});

describe("sports games", () => {
  it("offers only games still taking bets, live first", () => {
    const games = [
      game("NBA-3", "SCHEDULED", "2026-11-14T03:00:00Z"),
      game("NBA-1", "FINAL", "2026-11-14T00:00:00Z"),
      game("NBA-2", "LIVE", "2026-11-14T01:00:00Z"),
      game("NBA-4", "SCHEDULED", "2026-11-14T02:00:00Z"),
    ];
    expect(proposableGames(games).map((g) => g.id)).toEqual(["NBA-2", "NBA-4", "NBA-3"]);
    expect(proposableGames(null)).toEqual([]);
    // The game page lists the rest after them.
    expect(gamesForPicking(games).map((g) => g.id)).toEqual(["NBA-2", "NBA-4", "NBA-3", "NBA-1"]);
    expect(scoreLine(games[2]!, "Q4 1:22")).toBe("NYK 98 at BOS 101, Q4 1:22");
  });
});

describe("snapping to a server rule", () => {
  it("moves a value to the nearest allowed one within the range", () => {
    const halves = { min: 0.5, max: 999.5, step: 1 };
    expect(snapTo(halves, 224)).toBe(224.5);
    expect(snapTo(halves, 224.4)).toBe(224.5);
    expect(snapTo(halves, -3)).toBe(0.5);
    expect(snapTo(halves, 5000)).toBe(999.5);
    expect(snapTo({ min: -99.5, max: 99.5, step: 1 }, -3.2)).toBe(-3.5);
    expect(snapTo({ min: 21, max: 999, step: 1 }, 25.6)).toBe(26);
  });
});
