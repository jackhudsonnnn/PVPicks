import { act, renderHook } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { ProposalOptions } from "./api";
import { useProposeFilters } from "./use-propose-filters";

vi.mock("@/features/people", () => ({
  useUser: () => ({ id: "33333333-3333-4333-8333-333333333333" }),
}));
vi.mock("@/features/sports", () => ({ useTicker: () => ({ data: [] }) }));
vi.mock("./sports-model", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./sports-model")>()),
  proposableGames: () => [
    { id: "NBA-1", league: "NBA" },
    { id: "NFL-1", league: "NFL" },
  ],
}));

const offer = {
  modes: [
    { id: "spreads", available: true, leagues: ["NBA", "NFL"] },
    { id: "predict_drive", available: true, leagues: ["NFL"] },
    { id: "u2pick", available: true, leagues: ["NBA", "NFL", "CUSTOM"] },
    { id: "jackblack", available: true, leagues: ["CARD_GAMES"] },
  ],
} as unknown as ProposalOptions;

const pick = (id: string) => ({ id, label: id.toUpperCase() });

function renderFilters() {
  return renderHook(({ open }: { open: boolean }) => useProposeFilters(open, offer), {
    initialProps: { open: true },
  });
}

describe("the Propose sheet's shared League, Game and Mode", () => {
  it("keeps each choice with its label, and gives the ids to the feed", () => {
    const { result } = renderFilters();
    act(() => result.current.choose("league", pick("NBA")));
    act(() => result.current.choose("mode", pick("spreads")));
    expect(result.current.filters).toEqual({ league: pick("NBA"), mode: pick("spreads") });
    expect(result.current.ids).toEqual({ league: "NBA", mode: "spreads" });
    act(() => result.current.choose("mode", null));
    expect(result.current.ids).toEqual({ league: "NBA" });
  });

  it("drops what a league leaves out, and a game sets its league", () => {
    const { result } = renderFilters();
    act(() => result.current.choose("game", pick("NFL-1")));
    expect(result.current.filters.league).toEqual({ id: "NFL", label: "NFL" });
    act(() => result.current.choose("mode", pick("predict_drive")));
    // NBA has no Predict Drive and isn't the game's league.
    act(() => result.current.choose("league", pick("NBA")));
    expect(result.current.ids).toEqual({ league: "NBA" });
  });

  it("sets the league back to Any for a mode outside it, and drops the game for a mode that isn't a sports one", () => {
    const { result } = renderFilters();
    act(() => result.current.choose("game", pick("NBA-1")));
    act(() => result.current.choose("mode", pick("jackblack")));
    expect(result.current.ids).toEqual({ mode: "jackblack" });
    // A custom question isn't a sports mode either, though NBA is one of its leagues.
    act(() => result.current.choose("game", pick("NBA-1")));
    act(() => result.current.choose("mode", pick("u2pick")));
    expect(result.current.ids).toEqual({ league: "NBA", mode: "u2pick" });
  });

  it("goes back to Any when the sheet closes", () => {
    const { result, rerender } = renderFilters();
    act(() => result.current.choose("league", pick("NBA")));
    rerender({ open: false });
    expect(result.current.filters).toEqual({});
  });
});
