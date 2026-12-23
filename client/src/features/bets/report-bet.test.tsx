import { signInForTests } from "@/test/signed-in";
import { renderWithQuery } from "@/test/render";
import { fireEvent, screen } from "@testing-library/react";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { bet as baseBet } from "@/test/api-fixtures";
import type { Bet } from "./api";
import { BetDetailsDialog } from "./components/bet-details";
import { ReportBetContext } from "./report-bet";

vi.mock("@tanstack/react-router", () => ({
  Link: ({ children }: { children: ReactNode }) => <a href="#">{children}</a>,
}));

const me = { id: "123e4567-e89b-42d3-a456-426614174000", username: "me", hue: 1 };
const friend = "123e4567-e89b-42d3-a456-426614174001";
const table = { id: baseBet.tableId, name: "Game Night", emoji: "🎲" };
beforeEach(() => signInForTests(me));

describe("reporting a bet", () => {
  it("offers Report this bet in Details for someone else's bet, where the page takes reports", async () => {
    const theirs = { ...baseBet, proposerId: friend } as Bet;
    const onReport = vi.fn();
    renderWithQuery(
      <ReportBetContext.Provider value={onReport}>
        <BetDetailsDialog bet={theirs} table={table} />
      </ReportBetContext.Provider>,
    );
    fireEvent.click(await screen.findByRole("button", { name: "Details" }));
    fireEvent.click(await screen.findByRole("button", { name: "Report this bet" }));
    expect(onReport).toHaveBeenCalledWith(theirs);
  });

  it("doesn't offer it on your own bet, or where nothing takes reports", async () => {
    const theirs = { ...baseBet, proposerId: friend } as Bet;
    const { unmount } = renderWithQuery(
      <ReportBetContext.Provider value={vi.fn()}>
        <BetDetailsDialog bet={{ ...theirs, proposerId: me.id }} table={table} />
      </ReportBetContext.Provider>,
    );
    fireEvent.click(await screen.findByRole("button", { name: "Details" }));
    await screen.findByRole("dialog");
    expect(screen.queryByRole("button", { name: "Report this bet" })).not.toBeInTheDocument();
    unmount();
    renderWithQuery(<BetDetailsDialog bet={theirs} table={table} />);
    fireEvent.click(await screen.findByRole("button", { name: "Details" }));
    await screen.findByRole("dialog");
    expect(screen.queryByRole("button", { name: "Report this bet" })).not.toBeInTheDocument();
  });
});
