import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { table as baseTable, user } from "@/test/api-fixtures";
import type { Table } from "./api";
import { BetTypesSetting } from "./components/bet-types-setting";
import { betTypesState } from "./components/host-shared";
import type { PanelProps } from "./components/host-shared";

function renderSetting(overrides: Partial<Table> = {}) {
  const start = vi.fn();
  const table: Table = { ...baseTable, ...overrides };
  const tableActions = { start, busy: false, pending: null, storageError: null };
  render(
    <BetTypesSetting
      {...({ table, tableActions, user, expire: () => {}, peopleKey: [] } as unknown as PanelProps)}
    />,
  );
  return start;
}

describe("allowed bet types", () => {
  it("is on, off or mixed", () => {
    expect(betTypesState(baseTable)).toBe("on");
    expect(betTypesState({ ...baseTable, jackblackEnabled: false })).toBe("mixed");
    expect(betTypesState({ ...baseTable, leaguesOff: ["NFL"] })).toBe("mixed");
    expect(
      betTypesState({
        ...baseTable,
        u2pickEnabled: false,
        jackblackEnabled: false,
        holdemEnabled: false,
        sportsModesOff: [
          "totals",
          "spreads",
          "player_props",
          "king_of_the_hill",
          "next_score",
          "predict_drive",
        ],
        leaguesOff: ["NBA", "NFL"],
      }),
    ).toBe("off");
  });

  it("starts collapsed, shows mixed, and turns everything on from a mix in one change", () => {
    const start = renderSetting({ sportsModesOff: ["player_props"], holdemEnabled: false });
    expect(screen.queryByRole("switch", { name: "Player Props" })).toBeNull();
    expect(screen.getByText(/9 of 11 on/)).toBeInTheDocument();
    const all = screen.getByRole("checkbox", { name: "All bet types" });
    expect(all).toHaveAttribute("aria-checked", "mixed");
    fireEvent.click(all);
    expect(start).toHaveBeenCalledWith({
      kind: "settings",
      tableId: baseTable.id,
      u2pickEnabled: true,
      jackblackEnabled: true,
      holdemEnabled: true,
      sportsModesOff: [],
      leaguesOff: [],
    });
  });

  it("turns everything off when all are on", () => {
    const start = renderSetting();
    fireEvent.click(screen.getByRole("checkbox", { name: "All bet types" }));
    expect(start).toHaveBeenCalledWith(
      expect.objectContaining({
        u2pickEnabled: false,
        jackblackEnabled: false,
        leaguesOff: ["NBA", "NFL"],
      }),
    );
  });

  it("opens to one control per mode and league", () => {
    const start = renderSetting({ sportsModesOff: ["next_score"] });
    fireEvent.click(screen.getByRole("button", { name: "Show bet types" }));
    expect(screen.getByRole("switch", { name: "Next Score" })).not.toBeChecked();
    fireEvent.click(screen.getByRole("switch", { name: "Player Props" }));
    expect(start).toHaveBeenLastCalledWith(
      expect.objectContaining({ sportsModesOff: ["player_props", "next_score"] }),
    );
    fireEvent.click(screen.getByRole("switch", { name: "NBA games" }));
    expect(start).toHaveBeenLastCalledWith(expect.objectContaining({ leaguesOff: ["NBA"] }));
    fireEvent.click(screen.getByRole("switch", { name: "Hold'em" }));
    expect(start).toHaveBeenLastCalledWith(expect.objectContaining({ holdemEnabled: false }));
  });
});
