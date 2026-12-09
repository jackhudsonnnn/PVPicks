import { renderWithQuery } from "@/test/render";
import { fireEvent, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { bet as baseBet, table, user } from "@/test/api-fixtures";
import type { Bet } from "./api";
import { getHoldemGame, type HoldemGame } from "./holdem";
import { getJackblackGame, type JackblackGame } from "./jackblack";
import { useFeltGameControls } from "./components/card-game/game-controls";

vi.mock("./holdem", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./holdem")>()),
  getHoldemGame: vi.fn(),
}));
vi.mock("./jackblack", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./jackblack")>()),
  getJackblackGame: vi.fn(),
}));
vi.mock("@/lib/realtime", () => ({ useRealtimeFeed: () => {}, useRealtimeStatus: () => "live" }));

const other = "123e4567-e89b-42d3-a456-426614174009";
const live = (modeId: "holdem" | "jackblack"): Bet => ({
  ...(baseBet as Bet),
  modeId,
  status: "PENDING",
  myPick: null,
  myParticipation: "no_guess",
});

const hand: HoldemGame = {
  phase: "play",
  hand: 1,
  hands: 2,
  order: [user.id, other],
  bigBlindCents: 100,
  smallBlindCents: 50,
  street: "preflop",
  board: [],
  pot: 150,
  currentBet: 100,
  toActId: user.id,
  seats: [
    { userId: other, committed: 100, contributed: 100, folded: false, allIn: false },
    { userId: user.id, committed: 50, contributed: 50, folded: false, allIn: false },
  ],
  me: { hole: ["AS", "KD"], toCall: 50, canRaise: true, minRaiseTo: 200, maxRaiseTo: 1_000 },
};

const seatHand = { total: 15, soft: false, stakeCents: 100, doubled: false, current: true };
const round: JackblackGame = {
  phase: "play",
  round: 1,
  rounds: 2,
  order: [other, user.id],
  dealerId: other,
  dealer: ["7C", "??"],
  turnId: user.id,
  seats: [
    {
      userId: user.id,
      hands: [{ ...seatHand, cards: ["9H", "6D"], done: false }],
      canDouble: true,
      canSplit: false,
    },
  ],
};

/** The felt's bottom row, as the table page fills it. */
function Row({ bet, start }: { bet: Bet; start: () => void }) {
  const actions = { start, busy: false, pending: null, storageError: null } as never;
  const game = useFeltGameControls(bet, table, user, actions);
  return (
    <div>
      {game.raise}
      {game.node ?? <p>Bet and Open ticket</p>}
    </div>
  );
}

describe("the felt's game buttons", () => {
  it("are the ticket's Hold'em moves on your turn, with the raise amount opening above them", async () => {
    vi.mocked(getHoldemGame).mockResolvedValue(hand);
    const start = vi.fn();
    renderWithQuery(<Row bet={live("holdem")} start={start} />);
    fireEvent.click(await screen.findByRole("button", { name: "Call 0.50" }));
    expect(start).toHaveBeenLastCalledWith(
      expect.objectContaining({ kind: "holdem-act", action: "call" }),
    );
    fireEvent.click(screen.getByRole("button", { name: "Raise…" }));
    fireEvent.click(screen.getByRole("button", { name: "Raise 2.00" }));
    expect(start).toHaveBeenLastCalledWith(
      expect.objectContaining({ action: "raise", amount: 200 }),
    );
  });

  it("are Hold'em pre-moves while you wait, and nothing once you've folded", async () => {
    vi.mocked(getHoldemGame).mockResolvedValue({ ...hand, toActId: other });
    const { client } = renderWithQuery(<Row bet={live("holdem")} start={vi.fn()} />);
    expect(await screen.findByRole("button", { name: "Check/Fold" })).toBeInTheDocument();
    vi.mocked(getHoldemGame).mockResolvedValue({
      ...hand,
      toActId: other,
      seats: hand.seats!.map((s) => (s.userId === user.id ? { ...s, folded: true } : s)),
    });
    await client.invalidateQueries();
    expect(await screen.findByText("Bet and Open ticket")).toBeInTheDocument();
  });

  it("are your Jackblack moves on your turn only, and the dealer's button on theirs", async () => {
    vi.mocked(getJackblackGame).mockResolvedValue(round);
    const start = vi.fn();
    const { client } = renderWithQuery(<Row bet={live("jackblack")} start={start} />);
    fireEvent.click(await screen.findByRole("button", { name: "Stand" }));
    expect(start).toHaveBeenLastCalledWith(
      expect.objectContaining({ kind: "jackblack-act", action: "stand" }),
    );
    // Waiting for your turn, the felt keeps Bet and Open ticket (the ticket greys the moves out instead).
    vi.mocked(getJackblackGame).mockResolvedValue({ ...round, turnId: other });
    await client.invalidateQueries();
    expect(await screen.findByText("Bet and Open ticket")).toBeInTheDocument();
    vi.mocked(getJackblackGame).mockResolvedValue({
      ...round,
      phase: "dealer",
      turnId: undefined,
      dealerId: user.id,
      dealerMove: "flip",
      seats: [],
    });
    await client.invalidateQueries();
    fireEvent.click(await screen.findByRole("button", { name: "Flip" }));
    expect(start).toHaveBeenLastCalledWith(
      expect.objectContaining({ kind: "jackblack-act", action: "deal" }),
    );
  });

  it("are nothing for a pick bet", () => {
    renderWithQuery(<Row bet={{ ...live("holdem"), modeId: "u2pick" }} start={vi.fn()} />);
    expect(screen.getByText("Bet and Open ticket")).toBeInTheDocument();
  });
});
