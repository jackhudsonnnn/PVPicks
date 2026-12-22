import { testQueryClient } from "@/test/render";
import type { ReactNode } from "react";
import { QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { toast } from "sonner";
import { BackendError } from "@/lib/api-client";
import { executeBetAction, type BetIntent } from "./actions";
import {
  nextSuggestedBets,
  reportSuggestedBetsSeen,
  type SuggestedBet,
  type SuggestedBetsFilters,
  type SuggestedBetsPage,
} from "./api";
import { UNDO_MS, useSuggestedFeed } from "./use-suggested-feed";

vi.mock("sonner", async (importOriginal) => {
  const real = await importOriginal<typeof import("sonner")>();
  const toast = Object.assign(vi.fn(), { error: vi.fn(), success: vi.fn(), dismiss: vi.fn() });
  return { ...real, toast };
});
vi.mock("@/features/people", () => ({
  useUser: () => ({ id: "33333333-3333-4333-8333-333333333333" }),
}));
vi.mock("./api", () => ({ nextSuggestedBets: vi.fn(), reportSuggestedBetsSeen: vi.fn() }));
vi.mock("./actions", () => ({ executeBetAction: vi.fn() }));

const TABLE = "11111111-1111-4111-8111-111111111111";
const id = (n: number) => `22222222-2222-4222-8222-${String(n).padStart(12, "0")}`;

function item(n: number): SuggestedBet {
  return {
    suggestionId: id(n),
    position: n,
    modeId: "totals",
    league: "NBA",
    gameId: "NBA-1",
    config: { line: 220.5 },
    rules: null,
    includesOvertime: true,
    question: "Over or under 220.5?",
    choices: ["Over", "Under"],
    wagerCents: 500,
    windowSec: 120,
  };
}

function page(items: SuggestedBet[], more = true): SuggestedBetsPage {
  return {
    canSend: true,
    items,
    more,
    note: more ? null : "That's every suggestion for now.",
    filters: { leagues: [{ id: "NBA", label: "NBA" }], games: [], modes: [] },
  };
}

const intent: BetIntent = {
  kind: "propose-sports",
  tableId: TABLE,
  proposal: {
    modeId: "totals",
    gameId: "NBA-1",
    line: 220.5,
    stat: null,
    stats: [],
    players: [],
    targets: [],
    includesOvertime: true,
    wagerCents: 500,
    durationSec: 120,
    suggestionId: id(1),
  },
};

function renderFeed(active = true) {
  const client = testQueryClient();
  return renderHook(
    ({ active, filters }: { active: boolean; filters: SuggestedBetsFilters }) =>
      useSuggestedFeed({ tableId: TABLE, tableName: "Wild Bunch", active, filters }),
    {
      initialProps: { active, filters: {} as SuggestedBetsFilters },
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    },
  );
}

/** Lets the pending requests answer. */
const settle = () => act(async () => {});

beforeEach(() => {
  vi.useFakeTimers();
  vi.mocked(nextSuggestedBets).mockReset();
  vi.mocked(reportSuggestedBetsSeen).mockReset().mockResolvedValue();
  vi.mocked(executeBetAction).mockReset().mockResolvedValue();
  vi.mocked(toast).mockClear();
  vi.mocked(toast.error).mockClear();
});
afterEach(() => vi.useRealTimers());

describe("the suggested bets feed", () => {
  it("starts a new session each time it opens, and when the filters change (not for the same ones)", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue(page([item(1), item(2)]));
    const { result, rerender } = renderFeed();
    await settle();
    expect(result.current.items.map((i) => i.suggestionId)).toEqual([id(1), id(2)]);
    const [, first, firstFilters] = vi.mocked(nextSuggestedBets).mock.calls[0]!;
    expect(firstFilters).toEqual({});

    rerender({ active: true, filters: { league: "NBA" } });
    await settle();
    const [, second, secondFilters] = vi.mocked(nextSuggestedBets).mock.calls[1]!;
    expect(second).not.toBe(first);
    expect(secondFilters).toEqual({ league: "NBA" });
    // A new object with the same choices keeps the session.
    rerender({ active: true, filters: { league: "NBA" } });
    await settle();
    expect(nextSuggestedBets).toHaveBeenCalledTimes(2);

    // The sheet sets the filters back to Any when it closes.
    rerender({ active: false, filters: {} });
    rerender({ active: true, filters: {} });
    await settle();
    const [, third, thirdFilters] = vi.mocked(nextSuggestedBets).mock.calls[2]!;
    expect(new Set([first, second, third]).size).toBe(3);
    expect(thirdFilters).toEqual({});
  });

  it("appends the next page in the same session and stops at the server's last page", async () => {
    vi.mocked(nextSuggestedBets)
      .mockResolvedValueOnce(page([item(1)]))
      .mockResolvedValueOnce(page([item(2)], false));
    const { result } = renderFeed();
    await settle();
    await act(() => result.current.loadMore());
    await act(() => result.current.loadMore());
    expect(result.current.items.map((i) => i.suggestionId)).toEqual([id(1), id(2)]);
    expect(result.current.more).toBe(false);
    expect(result.current.note).toBe("That's every suggestion for now.");
    const sessions = vi.mocked(nextSuggestedBets).mock.calls.map((call) => call[1]);
    expect(sessions).toHaveLength(2);
    expect(sessions[1]).toBe(sessions[0]);
  });

  it("reports how long a ticket was on screen before asking for the next page", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue(page([item(1)]));
    const { result } = renderFeed();
    await settle();
    act(() => result.current.setOnScreen(id(1), true));
    vi.advanceTimersByTime(900);
    act(() => result.current.setOnScreen(id(1), false));
    await act(() => result.current.loadMore());
    expect(reportSuggestedBetsSeen).toHaveBeenCalledWith(TABLE, [
      { suggestionId: id(1), seenMs: 900 },
    ]);
    // Already reported: the next flush has nothing new.
    await act(() => vi.advanceTimersByTimeAsync(5_000));
    expect(reportSuggestedBetsSeen).toHaveBeenCalledTimes(1);
  });

  it("proposes a sent bet only once its Undo time is up", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue(page([item(1)]));
    const { result } = renderFeed();
    await settle();
    act(() => result.current.send(id(1), intent));
    expect(result.current.sends.get(id(1))).toBe("waiting");
    expect(toast).toHaveBeenCalledWith(
      "Sent to Wild Bunch.",
      expect.objectContaining({ duration: UNDO_MS }),
    );
    await act(() => vi.advanceTimersByTimeAsync(UNDO_MS - 1));
    expect(executeBetAction).not.toHaveBeenCalled();
    await act(() => vi.advanceTimersByTimeAsync(1));
    expect(executeBetAction).toHaveBeenCalledWith(
      "33333333-3333-4333-8333-333333333333",
      intent,
      expect.any(String),
    );
    expect(result.current.sends.get(id(1))).toBe("sent");
  });

  it("never proposes a bet taken back with Undo", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue(page([item(1)]));
    const { result } = renderFeed();
    await settle();
    act(() => result.current.send(id(1), intent));
    await act(() => vi.advanceTimersByTimeAsync(2_000));
    act(() => result.current.undo(id(1)));
    await act(() => vi.advanceTimersByTimeAsync(UNDO_MS));
    expect(executeBetAction).not.toHaveBeenCalled();
    expect(result.current.sends.has(id(1))).toBe(false);
  });

  it("brings a refused send's ticket back with the server's reason", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue(page([item(1)]));
    vi.mocked(executeBetAction).mockRejectedValue(
      new BackendError(
        "refused",
        409,
        "suggestion_sent",
        "That suggested bet was already sent to this table.",
      ),
    );
    const { result } = renderFeed();
    await settle();
    act(() => result.current.send(id(1), intent));
    await act(() => vi.advanceTimersByTimeAsync(UNDO_MS));
    expect(result.current.sends.has(id(1))).toBe(false);
    expect(toast.error).toHaveBeenCalledWith("That suggested bet was already sent to this table.");
  });
});
