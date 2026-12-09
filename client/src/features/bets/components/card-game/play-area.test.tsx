import { renderWithQuery } from "@/test/render";
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { user } from "@/test/api-fixtures";
import { getProfile } from "@/features/people/api";
import { Standings } from "@/features/bets/components/card-game/play-area";

vi.mock("@/features/people/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/people/api")>()),
  getProfile: vi.fn(),
}));

const up = "123e4567-e89b-42d3-a456-426614174009";
const even = "123e4567-e89b-42d3-a456-42661417400a";

describe("Standings", () => {
  it("lists every total best first, with the viewer as You and zero as Even", () => {
    vi.mocked(getProfile).mockImplementation(async (id) => ({ id, username: "rival", hue: 1 }));
    renderWithQuery(
      <Standings
        totals={{ [user.id]: -250, [up]: 250, [even]: 0 }}
        user={user}
        expire={() => {}}
        peopleKey={["people"]}
      />,
    );

    expect(screen.getByRole("list", { name: "Standings" })).toBeInTheDocument();
    const lines = screen.getAllByRole("listitem").map((tile) => tile.textContent);
    expect(lines).toEqual([
      expect.stringContaining("+2.50"),
      expect.stringContaining("Even"),
      expect.stringContaining("You-2.50"),
    ]);
  });
});
