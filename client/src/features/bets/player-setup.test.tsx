import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { GamePlayers } from "@/features/sports";
import { PlayerSetup } from "./components/sports/player-setup";

const roster: GamePlayers = {
  stats: [
    { key: "passing_yards", label: "Passing Yards" },
    { key: "rushing_yards", label: "Rushing Yards" },
  ],
  players: [
    {
      id: "allen",
      name: "Josh Allen",
      position: "QB",
      team: "BUF",
      played: true,
      stats: { passing_yards: 250, rushing_yards: 20 },
    },
    {
      id: "henry",
      name: "Derrick Henry",
      position: "RB",
      team: "BAL",
      played: true,
      stats: { passing_yards: 0, rushing_yards: 90 },
    },
  ],
};

describe("player setup", () => {
  it("never offers a line the player has already passed, and says where they are now", () => {
    const onLine = vi.fn();
    render(
      <PlayerSetup
        mode="player_props"
        roster={roster}
        stat="passing_yards"
        onStat={() => {}}
        playerIds={["allen"]}
        onPlayers={() => {}}
        line={200.5}
        onLine={onLine}
      />,
    );
    // 200.5 would wash at lock, so it moves to just above his 250.
    expect(onLine).toHaveBeenCalledWith(250.5);
    expect(screen.getByText(/Now: Josh Allen 250 passing yards/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /minimum, 250\.5/ })).toBeInTheDocument();
  });

  it("gives each King Of The Hill player their own stat, following player 1's until changed", () => {
    const onSecondStat = vi.fn();
    const props = {
      mode: "king_of_the_hill" as const,
      roster,
      stat: "passing_yards",
      onStat: () => {},
      playerIds: ["allen", "henry"],
      onPlayers: () => {},
      line: 300,
      onLine: () => {},
      onSecondStat,
    };
    const { rerender } = render(<PlayerSetup {...props} />);
    expect(screen.getByRole("tablist", { name: "Player 2 stat" })).toBeInTheDocument();
    expect(
      screen.getByText("Matches player 1's stat and target until you change them."),
    ).toBeInTheDocument();
    expect(screen.getByText("Derrick Henry target (passing yards)")).toBeInTheDocument();
    fireEvent.click(screen.getAllByRole("tab", { name: "Rushing Yards" })[1]!);
    expect(onSecondStat).toHaveBeenCalledWith("rushing_yards");
    // Their own stat and target: the note goes, and the target starts above their own number.
    rerender(
      <PlayerSetup
        {...props}
        secondStat="rushing_yards"
        secondStatFollows={false}
        second={100}
        secondFollows={false}
      />,
    );
    expect(screen.queryByText(/Matches player 1/)).toBeNull();
    expect(screen.getByText("Derrick Henry target (rushing yards)")).toBeInTheDocument();
  });
});
