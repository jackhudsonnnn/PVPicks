import { describe, expect, it } from "vitest";
import { normalizeUsername } from "./profile-rules";

describe("normalizeUsername", () => {
  it("trims and lowercases, as the server does", () => {
    expect(normalizeUsername("  JackH ")).toBe("jackh");
  });
});
