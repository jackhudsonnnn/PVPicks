import { testQueryClient } from "@/test/render";
import type { ReactNode } from "react";
import { QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ScoreTicker } from "./ticker";
import { nextTickerPosition, TICKER_SPEED } from "./use-ticker-scroll";
import type { Invalidation } from "@/lib/realtime-connection";
import { getTicker, tickerStatus, type TickerGame } from "./api";

vi.mock("@tanstack/react-router", () => ({
  Link: ({
    to,
    search,
    children,
    ...rest
  }: {
    to: string;
    search?: Record<string, string>;
    children: ReactNode;
  } & Record<string, unknown>) => (
    <a href={`${to}?${new URLSearchParams(search).toString()}`} {...rest}>
      {children}
    </a>
  ),
}));

const feeds = vi.hoisted(() => new Map<string, (event: Invalidation) => void>());
vi.mock("@/lib/realtime", () => ({
  useRealtimeFeed: (destination: string, listener: (event: Invalidation) => void) => {
    feeds.set(destination, listener);
  },
}));

const live: TickerGame = {
  id: "NBA-1",
  league: "NBA",
  status: "LIVE",
  startsAt: "2026-11-13T00:30:00Z",
  period: 3,
  clock: "Q3 5:32",
  home: { abbreviation: "BOS", score: 71 },
  away: { abbreviation: "NYK", score: 68 },
  observedAt: "2026-11-13T01:00:00Z",
  dev: false,
};

function respond(status: number, body?: unknown) {
  vi.stubGlobal(
    "fetch",
    vi.fn(async () =>
      body === undefined
        ? new Response(null, { status })
        : new Response(JSON.stringify(body), { status }),
    ),
  );
}

function renderTicker() {
  return render(
    <QueryClientProvider client={testQueryClient()}>
      <ScoreTicker />
    </QueryClientProvider>,
  );
}

beforeEach(() => feeds.clear());
afterEach(() => vi.unstubAllGlobals());

describe("ticker API", () => {
  it("returns games, and null rather than an empty list when scores are unavailable", async () => {
    respond(200, { games: [live] });
    await expect(getTicker()).resolves.toEqual([live]);
    respond(503, { code: "feed_unavailable", message: "x" });
    await expect(getTicker()).resolves.toBeNull();
  });

  it("describes each status", () => {
    expect(tickerStatus(live)).toBe(live.clock);
    expect(tickerStatus({ ...live, clock: null })).toBe("Live");
    expect(tickerStatus({ ...live, status: "FINAL" })).toBe("Final");
    expect(tickerStatus({ ...live, status: "POSTPONED" })).toBe("Postponed");
    expect(tickerStatus({ ...live, status: "SCHEDULED" })).toMatch(/\d{1,2}:30/);
  });
});

describe("ticker strip", () => {
  it("links each game to the game page, once for keyboard and screen readers", async () => {
    respond(200, { games: [live] });
    renderTicker();
    const link = await screen.findByRole("link", { name: /NYK at BOS.*propose a bet/ });
    expect(link).toHaveAttribute("href", "/games?game=NBA-1");
    expect(link).not.toHaveAttribute("tabindex");
  });

  it("shows scores and refreshes when the ticker feed says they changed", async () => {
    respond(200, { games: [live] });
    renderTicker();
    expect((await screen.findAllByText(/NYK 68/))[0]).toBeInTheDocument();
    respond(200, { games: [{ ...live, home: { abbreviation: "BOS", score: 74 } }] });
    act(() =>
      feeds.get("/user/queue/ticker")?.({
        eventId: "123e4567-e89b-42d3-a456-426614174099",
        type: "ticker.changed",
        schemaVersion: 1,
        occurredAt: "2026-11-13T01:01:00Z",
      }),
    );
    expect((await screen.findAllByText(/BOS 74/))[0]).toBeInTheDocument();
  });

  it("leaves one game's changes to the views following that game", async () => {
    respond(200, { games: [live] });
    renderTicker();
    expect((await screen.findAllByText(/NYK 68/))[0]).toBeInTheDocument();
    const calls = vi.mocked(fetch).mock.calls.length;
    act(() =>
      feeds.get("/user/queue/ticker")?.({
        eventId: "123e4567-e89b-42d3-a456-426614174098",
        type: "game.changed",
        schemaVersion: 1,
        occurredAt: "2026-11-13T01:01:00Z",
        gameId: "NBA-1",
      }),
    );
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(vi.mocked(fetch).mock.calls.length).toBe(calls);
  });

  it("says when scores are unavailable instead of showing no games", async () => {
    respond(503, { code: "feed_unavailable", message: "x" });
    renderTicker();
    expect(await screen.findByText("Live scores are unavailable right now.")).toBeInTheDocument();
  });

  it("says when there are no games", async () => {
    respond(200, { games: [] });
    renderTicker();
    expect(await screen.findByText("No NBA or NFL games today.")).toBeInTheDocument();
  });
});

describe("ticker movement", () => {
  it("moves at half the old speed and wraps after one copy of the games", () => {
    expect(TICKER_SPEED).toBe(16);
    expect(nextTickerPosition(0, 1, 500)).toBe(16);
    expect(nextTickerPosition(495, 1, 500)).toBe(11);
    expect(nextTickerPosition(40, 1, 0)).toBe(40);
  });
});
