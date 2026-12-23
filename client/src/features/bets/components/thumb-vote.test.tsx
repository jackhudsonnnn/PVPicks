import { fireEvent, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithQuery } from "@/test/render";
import { BackendError } from "@/lib/api-client";
import { ThumbVote } from "./thumb-vote";
import { setBetVote } from "@/features/bets/api";

vi.mock("@/features/bets/api", async (original) => ({
  ...(await original<typeof import("@/features/bets/api")>()),
  setBetVote: vi.fn(),
}));

const bet = {
  id: "5f6f2c2e-8d5e-4d43-9a43-3f0c1b8f7e01",
  tableId: "6a1c2b3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d",
  viewerCanVote: true,
};

describe("ThumbVote", () => {
  beforeEach(() => vi.mocked(setBetVote).mockResolvedValue(undefined));

  it("shows nothing when the server says you can't vote", () => {
    renderWithQuery(<ThumbVote bet={{ ...bet, viewerCanVote: false }} />);
    expect(screen.queryByRole("button", { name: "Thumbs up" })).not.toBeInTheDocument();
  });

  it("sets a thumb, and tapping it again clears it", async () => {
    renderWithQuery(<ThumbVote bet={bet} />);
    const up = screen.getByRole("button", { name: "Thumbs up" });
    fireEvent.click(up);
    expect(up).toHaveAttribute("aria-pressed", "true");
    expect(setBetVote).toHaveBeenLastCalledWith(bet.id, "up");
    await waitFor(() => expect(up).toBeEnabled());
    fireEvent.click(up);
    expect(setBetVote).toHaveBeenLastCalledWith(bet.id, null);
    expect(up).toHaveAttribute("aria-pressed", "false");
  });

  it("shows your own vote and puts it back when the server refuses a change", async () => {
    vi.mocked(setBetVote).mockRejectedValueOnce(
      new BackendError("Refused", 409, "voting_closed", "Voting on this bet has closed."),
    );
    renderWithQuery(<ThumbVote bet={{ ...bet, myVote: "down" }} />);
    const down = screen.getByRole("button", { name: "Thumbs down" });
    expect(down).toHaveAttribute("aria-pressed", "true");
    fireEvent.click(screen.getByRole("button", { name: "Thumbs up" }));
    await waitFor(() => expect(down).toHaveAttribute("aria-pressed", "true"));
    expect(await screen.findByText("Voting on this bet has closed.")).toBeInTheDocument();
  });
});
