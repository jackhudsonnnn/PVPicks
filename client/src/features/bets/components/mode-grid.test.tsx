import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { table } from "@/test/api-fixtures";
import { MODES } from "@/features/bets/modes";
import { ModeGrid } from "./mode-grid";

describe("the mode cards", () => {
  it("show each mode's level pill from the server", () => {
    const u2pick = MODES.find((m) => m.id === "u2pick")!;
    const holdem = MODES.find((m) => m.id === "holdem")!;
    render(
      <ModeGrid
        modes={[u2pick, holdem]}
        table={table}
        availability={
          new Map([
            ["u2pick", true],
            ["holdem", true],
          ])
        }
        levels={
          new Map([
            ["u2pick", "beginner" as const],
            ["holdem", "advanced" as const],
          ])
        }
        onPick={vi.fn()}
      />,
    );
    const [first, second] = screen.getAllByRole("button");
    expect(first).toHaveTextContent("Beginner");
    expect(second).toHaveTextContent("Advanced");
  });
});
