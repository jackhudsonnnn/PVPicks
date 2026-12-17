import { describe, expect, it } from "vitest";
import { feltTier, leaner } from "./felt-tier";

describe("feltTier", () => {
  it("picks the look from the felt's height", () => {
    expect(feltTier(421)).toBe("full"); // an iPhone mini
    expect(feltTier(400)).toBe("full");
    expect(feltTier(399)).toBe("compact");
    expect(feltTier(300)).toBe("compact");
    expect(feltTier(286)).toBe("tight"); // an iPhone SE
    expect(feltTier(160)).toBe("tight"); // a phone on its side
  });

  it("steps one look leaner, never past tight", () => {
    expect(leaner("full")).toBe("compact");
    expect(leaner("compact")).toBe("tight");
    expect(leaner("tight")).toBeNull();
  });
});
