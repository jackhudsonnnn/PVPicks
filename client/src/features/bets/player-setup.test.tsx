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
  it("offers the line within the server's range, and says where the player is now", () => {
    render(
      <PlayerSetup
        mode="player_props"
        roster={roster}
        stat="passing_yards"
        onStat={() => {}}
        playerIds={["allen"]}
        onPlayers={() => {}}
        line={260.5}
        onLine={() => {}}
        // The server's rule: above his 250, on a .5.
        lineRule={{ min: 250.5, max: 999.5, step: 1, suggested: 260.5, start: 260.5, source: null }}
        playerCount={1}
      />,
    );
    expect(screen.getByText(/Now: Josh Allen 250 passing yards/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /minimum, 250\.5/ })).toBeInTheDocument();
  });

  it("tags injured players in the picker and still lets them be picked", async () => {
    const onPlayers = vi.fn();
    render(
      <PlayerSetup
        mode="player_props"
        roster={{
          ...roster,
          players: roster.players.map((p) =>
            p.id === "henry" ? { ...p, injury: "questionable" as const } : p,
          ),
        }}
        stat="rushing_yards"
        onStat={() => {}}
        playerIds={[]}
        onPlayers={onPlayers}
        line={0}
        onLine={() => {}}
        lineRule={null}
        playerCount={1}
      />,
    );
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Player" }), { key: "Enter" });
    const henry = await screen.findByRole("option", { name: /Derrick Henry.*Questionable/ });
    expect(screen.getByRole("option", { name: /Josh Allen/ })).not.toHaveTextContent(
      /Out|Doubtful|Questionable|Probable/,
    );
    fireEvent.click(henry);
    expect(onPlayers).toHaveBeenCalledWith(["henry"]);
  });

  it("asks for a player before a line, and waits for the server's draft", () => {
    const props = {
      mode: "player_props" as const,
      roster,
      stat: "passing_yards",
      onStat: () => {},
      playerIds: [],
      onPlayers: () => {},
      line: 0,
      onLine: () => {},
      lineRule: null,
    };
    const { rerender } = render(<PlayerSetup {...props} playerCount={null} />);
    expect(screen.getByLabelText("Loading players")).toBeInTheDocument();
    rerender(<PlayerSetup {...props} playerCount={1} />);
    expect(screen.getByText("Pick a player to set the line.")).toBeInTheDocument();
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
      lineRule: null,
      targetRules: [
        { min: 251, max: 999, step: 1, suggested: 300, start: 300, source: null },
        { min: 1, max: 999, step: 1, suggested: 300, start: 300, source: null },
      ],
      playerCount: 2,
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
