import { describe, expect, it } from "vitest";
import type { Invalidation } from "@/lib/realtime-connection";
import { coversBet } from "./bet-feed";

const bet = {
  id: "123e4567-e89b-42d3-a456-426614174002",
  tableId: "123e4567-e89b-42d3-a456-426614174001",
};
const event = (type: Invalidation["type"], extra: Partial<Invalidation> = {}): Invalidation => ({
  eventId: "123e4567-e89b-42d3-a456-426614174010",
  type,
  schemaVersion: 1,
  occurredAt: "2026-12-05T12:00:00Z",
  ...extra,
});

describe("coversBet", () => {
  it("matches the bet's own change and its table's bets as a whole", () => {
    expect(coversBet(event("bet.changed", { tableId: bet.tableId, resourceId: bet.id }), bet)).toBe(
      true,
    );
    expect(coversBet(event("bets.changed", { tableId: bet.tableId }), bet)).toBe(true);
  });

  it("ignores other bets, other tables and other kinds of change", () => {
    const other = "123e4567-e89b-42d3-a456-426614174003";
    expect(coversBet(event("bet.changed", { tableId: bet.tableId, resourceId: other }), bet)).toBe(
      false,
    );
    expect(coversBet(event("bets.changed", { tableId: other }), bet)).toBe(false);
    expect(coversBet(event("chat.changed", { tableId: bet.tableId }), bet)).toBe(false);
  });
});
