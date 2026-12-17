import { describe, expect, it } from "vitest";
import { FEEDBACK_KINDS } from "./feedback";

describe("feedback", () => {
  it("offers game mode, perk, GIF, bug and other", () => {
    expect(FEEDBACK_KINDS.map((k) => k.id)).toEqual(["mode", "perk", "gif", "bug", "other"]);
  });
});
