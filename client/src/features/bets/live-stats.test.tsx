import { testQueryClient } from "@/test/render";
import type { ReactNode } from "react";
import { QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Invalidation } from "@/lib/realtime-connection";
import { getBetLiveStats, type BetLiveStats } from "./api";
import { GAME_CHANGE_SPACING_MS, useBetLiveStats } from "./live-stats";

const feeds = vi.hoisted(() => new Map<string, (event: Invalidation) => void>());
vi.mock("@/lib/realtime", () => ({
  useRealtimeFeed: (destination: string | null, listener: (event: Invalidation) => void) => {
    if (destination === null) feeds.clear();
    else feeds.set(destination, listener);
  },
}));
vi.mock("@/features/people", () => ({ useUser: () => ({ id: "u1" }) }));
vi.mock("./api", () => ({ getBetLiveStats: vi.fn() }));

const stats: BetLiveStats = {
  gameId: "NBA-1",
  league: "NBA",
  status: "LIVE",
  period: 3,
  clock: "Q3 5:32",
  away: { abbreviation: "NYK", score: 68 },
  home: { abbreviation: "BOS", score: 71 },
  closed: false,
  suggestedLine: null,
  state: null,
  rows: [],
};

function changed(gameId: string, n = 1): Invalidation {
  return {
    eventId: `123e4567-e89b-42d3-a456-42661417400${n}`,
    type: "game.changed",
    schemaVersion: 1,
    occurredAt: "2026-11-13T01:01:00Z",
    gameId,
  };
}

function renderLive() {
  const client = testQueryClient();
  return renderHook(() => useBetLiveStats("b1"), {
    wrapper: ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    ),
  });
}

beforeEach(() => {
  feeds.clear();
  vi.mocked(getBetLiveStats).mockReset();
});
afterEach(() => vi.useRealTimers());

describe("bet live stats", () => {
  it("refetches when its game changes, not another game, and spaces a burst out", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue(stats);
    const { result } = renderLive();
    await waitFor(() => expect(result.current.data?.gameId).toBe("NBA-1"));
    expect(getBetLiveStats).toHaveBeenCalledTimes(1);
    const feed = () => feeds.get("/user/queue/ticker")!;

    act(() => feed()(changed("NBA-2")));
    act(() => feed()({ ...changed("NBA-1"), type: "ticker.changed", gameId: undefined }));
    expect(getBetLiveStats).toHaveBeenCalledTimes(1);

    vi.useFakeTimers({ shouldAdvanceTime: true });
    act(() => feed()(changed("NBA-1", 2)));
    await waitFor(() => expect(getBetLiveStats).toHaveBeenCalledTimes(2));
    // Score, stats and plays a moment apart: one trailing refetch covers them.
    act(() => feed()(changed("NBA-1", 3)));
    act(() => feed()(changed("NBA-1", 4)));
    expect(getBetLiveStats).toHaveBeenCalledTimes(2);
    await act(async () => vi.advanceTimersByTimeAsync(GAME_CHANGE_SPACING_MS));
    await waitFor(() => expect(getBetLiveStats).toHaveBeenCalledTimes(3));
  });

  it("stops following its game once the bet is called", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue({ ...stats, closed: true });
    const { result } = renderLive();
    await waitFor(() => expect(result.current.data?.closed).toBe(true));
    expect(feeds.has("/user/queue/ticker")).toBe(false);
  });
});
