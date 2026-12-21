import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { renderWithQuery } from "@/test/render";
import { bet } from "@/test/api-fixtures";
import { getBetLiveStats } from "@/features/bets/api";
import type { Bet } from "@/features/bets/api";
import { SportsLive } from "./sports-live";

vi.mock("@/features/bets/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/bets/api")>()),
  getBetLiveStats: vi.fn(),
}));

const row = (
  label: string,
  current: number,
  target: number | null,
  targetLabel: string | null = null,
) => ({
  label,
  detail: null,
  proposed: 0,
  locked: 0,
  current,
  target,
  targetLabel,
});
const stats = (rows: ReturnType<typeof row>[]) => ({
  gameId: "g1",
  league: "NBA" as const,
  status: "LIVE",
  period: 4,
  clock: "Q4 1:17",
  away: { abbreviation: "NYK", score: 119 },
  home: { abbreviation: "OKC", score: 121 },
  closed: false,
  suggestedLine: null,
  state: null,
  rows,
});
const locked = (modeId: Bet["modeId"]) =>
  ({ ...bet, modeId, status: "PENDING", gameId: "g1" }) as Bet;

describe("SportsLive", () => {
  it("draws Player Props as a bar toward the line", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue(stats([row("Andre Holloway assists", 3, 6.5)]));
    renderWithQuery(<SportsLive bet={locked("player_props")} />);
    expect(
      await screen.findByRole("meter", { name: "Andre Holloway assists" }),
    ).toBeInTheDocument();
  });

  it("draws Spreads as arrows toward the covering side", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue(stats([row("OKC margin", 2, -4.5)]));
    renderWithQuery(<SportsLive bet={locked("spreads")} />);
    // OKC up 2 against -4.5: NYK covers until OKC wins by 5, three more points.
    expect(
      await screen.findByRole("meter", { name: "NYK covering, OKC needs 3 points to cover" }),
    ).toBeInTheDocument();
  });

  it("draws King Of The Hill as each player's bar toward their own target", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue(
      stats([
        row("Ann Archer points", 20, 30, "Target"),
        row("Ben Baker points", 10, 25, "Target"),
      ]),
    );
    renderWithQuery(<SportsLive bet={locked("king_of_the_hill")} />);
    expect(await screen.findAllByRole("meter")).toHaveLength(2);
    expect(screen.getByText("10 to go")).toBeInTheDocument();
    expect(screen.queryByText("Ahead")).not.toBeInTheDocument();
  });

  it("draws nothing for Next Score, or once the bet is called", () => {
    vi.mocked(getBetLiveStats).mockClear();
    renderWithQuery(<SportsLive bet={locked("next_score")} />);
    renderWithQuery(<SportsLive bet={{ ...locked("totals"), status: "SETTLED" }} />);
    expect(getBetLiveStats).not.toHaveBeenCalled();
  });

  it("draws an open bet's numbers too, while picks are open", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue(stats([row("Combined score", 120, 175.5)]));
    renderWithQuery(<SportsLive bet={{ ...locked("totals"), status: "ACTIVE" }} />);
    expect(await screen.findByText("56 to go")).toBeInTheDocument();
  });
});
