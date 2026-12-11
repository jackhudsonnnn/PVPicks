import { describe, expect, it } from "vitest";
import { betting, summaryOf, table, user } from "@/test/api-fixtures";
import { canBetAt, leagueReason, modeReason } from "./api";

describe("betting lookups", () => {
  it("reads the server's word from the whole table or your summary of it", () => {
    expect(canBetAt(table)).toBe(true);
    const barred = { ...table, betting: betting({ pick: "Off for you." }) };
    expect(canBetAt(barred)).toBe(false);
    expect(canBetAt(summaryOf(barred, user.id))).toBe(false);
    expect(modeReason(barred, "u2pick")).toBe("Off for you.");
  });

  it("finds a mode's or league's reason, null when it's open", () => {
    const some = {
      ...table,
      betting: betting({ modes: { holdem: "No Hold'em." }, leagues: { NBA: "No NBA." } }),
    };
    expect(modeReason(some, "holdem")).toBe("No Hold'em.");
    expect(modeReason(some, "u2pick")).toBeNull();
    expect(leagueReason(some, "NBA")).toBe("No NBA.");
    expect(leagueReason(some, "NFL")).toBeNull();
  });
});
