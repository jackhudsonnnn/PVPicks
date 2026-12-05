import { describe, expect, it } from "vitest";
import type { Query } from "@tanstack/react-query";
import { staleAfterBetChange } from "./has-tickets";

const query = (queryKey: unknown[], data?: unknown) =>
  ({ queryKey, state: { data } }) as unknown as Query;
const user = "123e4567-e89b-42d3-a456-426614174000";

describe("staleAfterBetChange", () => {
  it("keeps a yes from the tickets check and refreshes a no", () => {
    expect(
      staleAfterBetChange(query(["backend-tables", user, "my-bets", "any"], { items: [{}] })),
    ).toBe(false);
    expect(
      staleAfterBetChange(query(["backend-tables", user, "my-bets", "any"], { items: [] })),
    ).toBe(true);
    expect(staleAfterBetChange(query(["backend-tables", user, "my-bets", "any"]))).toBe(true);
  });

  it("refreshes every other bet list, the Tickets page's per-status checks included", () => {
    expect(
      staleAfterBetChange(query(["backend-tables", user, "my-bets", "home"], { pages: [] })),
    ).toBe(true);
    expect(
      staleAfterBetChange(
        query(["backend-tables", user, "my-bets", "all", "ACTIVE", "any"], { items: [{}] }),
      ),
    ).toBe(true);
  });
});
