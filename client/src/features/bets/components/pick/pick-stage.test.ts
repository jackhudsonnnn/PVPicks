import { describe, expect, it } from "vitest";
import { choiceColumns } from "./pick-stage";

describe("choiceColumns", () => {
  it("keeps the felt's choices to three lines at most", () => {
    expect(choiceColumns(["Over", "Under"])).toBe(2);
    expect(choiceColumns(["Andre Holloway", "Marcus Webb"])).toBe(2);
    expect(choiceColumns(["LAL", "DAL", "Neither"])).toBe(3);
    expect(choiceColumns(["Andre Holloway", "Marcus Webb", "Neither"])).toBe(1);
    expect(
      choiceColumns([
        "BUF touchdown",
        "BUF field goal",
        "DAL touchdown",
        "DAL field goal",
        "No more scores",
      ]),
    ).toBe(2);
    expect(choiceColumns(["a", "b", "c", "d", "e", "f"])).toBe(2);
  });
});
