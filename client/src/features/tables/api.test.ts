import { afterEach, describe, expect, it, vi } from "vitest";
import { BackendError } from "@/lib/api-client";
import { listTableBets } from "@/features/bets/api";
import { bet, json, summaryOf, table, user } from "@/test/api-fixtures";
import { getTable, listStandings, listTableBalances, listTables } from "./api";

function respond(body: unknown) {
  const fetch = vi.fn(async () => json(body));
  vi.stubGlobal("fetch", fetch);
  return fetch;
}

afterEach(() => vi.unstubAllGlobals());

describe("tables API", () => {
  it("reads table list and detail and rejects invalid identities", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json([summaryOf(table, user.id)]))
      .mockResolvedValueOnce(json(table));
    vi.stubGlobal("fetch", fetch);
    await expect(listTables()).resolves.toEqual([summaryOf(table, user.id)]);
    await expect(getTable(table.id)).resolves.toEqual(table);
    expect(fetch.mock.calls[1]?.[0]).toBe(`/api/tables/${table.id}`);
    await expect(getTable("../auth/logout")).rejects.toBeInstanceOf(BackendError);
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it("preserves generic UUIDs and validates string-keyed response records", async () => {
    const genericId = "123e4567-e89b-02d3-0456-426614174000";
    const withPermissions = summaryOf(
      { ...table, id: genericId, disabledPermissions: { [user.id]: ["bets"] } },
      user.id,
    );
    const withConfig = { ...bet, config: { options: ["Yes", "No"], count: 2 } };
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json([withPermissions]))
      .mockResolvedValueOnce(json([withConfig]))
      .mockResolvedValueOnce(json([{ ...withConfig, config: { options: { invalid: true } } }]));
    vi.stubGlobal("fetch", fetch);
    await expect(listTables()).resolves.toEqual([withPermissions]);
    await expect(listTableBets(table.id)).resolves.toEqual([withConfig]);
    await expect(listTableBets(table.id)).rejects.toThrow("unexpected response");
  });

  it("refuses a table list that carries more than the 100-table limit or whole member lists", async () => {
    const one = summaryOf(table, user.id);
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(json(Array.from({ length: 101 }, () => one)))
      .mockResolvedValueOnce(json([{ ...one, memberPreview: Array(5).fill(user.id) }]));
    vi.stubGlobal("fetch", fetch);
    await expect(listTables()).rejects.toThrow("unexpected response");
    await expect(listTables()).rejects.toThrow("unexpected response");
  });
});

describe("table balances", () => {
  it("reads 64-bit points exactly", async () => {
    respond([
      {
        userId: user.id,
        pointsCents: -9_007_199_254_740_991,
        resultsCents: 150,
        topUpsCents: 500,
        topUpAvailableCents: 0,
      },
    ]);
    const [balance] = await listTableBalances(table.id);
    expect(balance).toEqual({
      userId: user.id,
      pointsCents: -9_007_199_254_740_991n,
      resultsCents: 150n,
      topUpsCents: 500n,
      topUpAvailableCents: 0n,
    });
  });

  it("reads standings with their filters and pages", async () => {
    const fetch = respond({
      items: [
        {
          id: user.id,
          userId: user.id,
          hostId: user.id,
          reason: "settle",
          netCents: -250,
          topUpsCents: 0,
          createdAt: "2026-12-20T20:00:00Z",
          settled: false,
        },
      ],
      nextCursor: "next",
    });
    const page = await listStandings(table.id, { open: true, cursor: "abc" });
    expect(page.items[0]?.netCents).toBe(-250n);
    expect(page.nextCursor).toBe("next");
    expect(fetch).toHaveBeenCalledWith(
      expect.stringContaining(`/tables/${table.id}/standings?open=true&cursor=abc`),
      expect.anything(),
    );
  });

  it("refuses an invalid table id without a request", async () => {
    const fetch = respond([]);
    await expect(listTableBalances("nope")).rejects.toThrow("Table not found");
    expect(fetch).not.toHaveBeenCalled();
  });
});
