import { renderWithQuery } from "@/test/render";
import { QueryClient } from "@tanstack/react-query";
import { fireEvent, screen, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { bet as baseBet, summaryOf, table, user } from "@/test/api-fixtures";
import { getProfile } from "@/features/people/api";
import type { Bet } from "./api";
import { positionOf, type HoldemGame } from "./holdem";
import { getCardGame } from "./card-game";
import { HoldemTicket } from "./components/holdem/holdem-ticket";

vi.mock("./card-game", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./card-game")>()),
  getCardGame: vi.fn(),
}));
vi.mock("@/features/people/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/people/api")>()),
  getProfile: vi.fn(),
}));
vi.mock("@tanstack/react-router", () => ({
  Link: ({ children }: { children: ReactNode }) => <a>{children}</a>,
  // The ticket shown on the Tickets page (its table link goes to the table).
  useRouterState: ({
    select,
  }: {
    select: (state: { location: { pathname: string } }) => unknown;
  }) => select({ location: { pathname: "/tickets" } }),
}));
vi.mock("@/lib/realtime", () => ({ useRealtimeFeed: () => {}, useRealtimeStatus: () => "live" }));

const other = "123e4567-e89b-42d3-a456-426614174009";
const holdem: Bet = {
  ...(baseBet as Bet),
  modeId: "holdem",
  question: "Hold'em",
  status: "PENDING",
  wagerCents: 100,
  myPick: null,
  myParticipation: "no_guess",
};

const play: HoldemGame = {
  mode: "holdem",
  phase: "play",
  hand: 1,
  hands: 2,
  order: [user.id, other],
  bigBlindCents: 100,
  smallBlindCents: 50,
  stackCents: 1_000,
  stacks: { [user.id]: 950, [other]: 900 },
  totals: { [user.id]: 0, [other]: 0 },
  buttonId: user.id,
  smallBlindId: user.id,
  bigBlindId: other,
  street: "preflop",
  board: [],
  pot: 150,
  currentBet: 100,
  toActId: user.id,
  seats: [
    { userId: other, committed: 100, contributed: 100, folded: false, allIn: false },
    { userId: user.id, committed: 50, contributed: 50, folded: false, allIn: false },
  ],
  me: { hole: ["AS", "KD"] },
  moves: {
    yourMove: true,
    options: [
      { action: "fold", enabled: true },
      { action: "call", enabled: true, amount: 50 },
      { action: "raise", enabled: true, min: 200, max: 1_000 },
    ],
  },
  history: [],
  shuffles: [{ round: 1, commitment: "a".repeat(64) }],
};

let client: QueryClient;

function wrap(children: ReactNode) {
  const rendered = renderWithQuery(children);
  client = rendered.client;
  return rendered;
}

function ticket(start = vi.fn()) {
  const actions = { start, busy: false, pending: null, storageError: null } as never;
  wrap(
    <HoldemTicket
      bet={holdem}
      table={summaryOf(table, user.id)}
      user={user}
      expire={() => {}}
      peopleKey={["people"]}
      actions={actions}
    />,
  );
  return start;
}

beforeEach(() => {
  vi.mocked(getProfile).mockImplementation(async (id) => ({ id, username: "rival", hue: 1 }));
});

describe("hold'em", () => {
  it("knows positions", () => {
    expect(positionOf(play, user.id)).toBe("BTN/SB");
    expect(positionOf(play, other)).toBe("BB");
  });

  it("shows your cards, the empty board and pot, and your moves on your turn", async () => {
    vi.mocked(getCardGame).mockResolvedValue(play);
    const start = ticket();
    // The header says where the game is; the board is face down before the flop.
    expect(await screen.findByText("Hand 1 / 2")).toBeInTheDocument();
    expect(screen.getByLabelText("Board: no cards yet")).toBeInTheDocument();
    expect(screen.getByText("Pre-flop, your move", { exact: false })).toBeInTheDocument();
    // The rules and the deck fingerprint are in Details, not on the card.
    expect(screen.queryByText(/Deck #/)).not.toBeInTheDocument();
    expect(screen.getByLabelText("A♠")).toBeInTheDocument();
    expect(screen.getByText("1.50")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Call 0.50" }));
    expect(start).toHaveBeenLastCalledWith({
      kind: "play",
      tableId: table.id,
      betId: holdem.id,
      action: "call",
    });
    // Raising takes over the felt below the board (the seats and moves give way), and X cancels it.
    fireEvent.click(screen.getByRole("button", { name: "Raise…" }));
    expect(screen.queryByRole("list", { name: "Seats" })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Cancel raise" }));
    expect(screen.getByRole("list", { name: "Seats" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Raise…" }));
    fireEvent.click(screen.getByRole("button", { name: "Raise 2.00" }));
    expect(start).toHaveBeenLastCalledWith(
      expect.objectContaining({ action: "raise", amount: 200 }),
    );
  });

  it("names your hand once the flop is out and offers quick raise sizes", async () => {
    vi.mocked(getCardGame).mockResolvedValue({
      ...play,
      street: "flop",
      board: ["AD", "7C", "2H"],
      me: { ...play.me!, handName: "Pair of aces" },
    });
    const start = ticket();
    expect(await screen.findByText("Pair of aces")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Raise…" }));
    // Pot after the call is 2.00, so a pot raise is to 1.00 + 2.00.
    fireEvent.click(screen.getByRole("button", { name: "Pot" }));
    fireEvent.click(screen.getByRole("button", { name: "Raise 3.00" }));
    expect(start).toHaveBeenLastCalledWith(
      expect.objectContaining({ action: "raise", amount: 300 }),
    );
  });

  it("arms a pre-move on the server and shows it armed until it's played", async () => {
    const pre = (armed?: "call_any"): HoldemGame["moves"] => ({
      yourMove: false,
      options: [
        { action: "check_fold", enabled: true, armed: false },
        { action: "call_any", enabled: true, armed: armed === "call_any" },
      ],
    });
    const waiting = { ...play, toActId: other, me: { hole: ["AS", "KD"] }, moves: pre() };
    vi.mocked(getCardGame).mockResolvedValue(waiting);
    const start = ticket();
    fireEvent.click(await screen.findByRole("button", { name: "Call any" }));
    expect(start).toHaveBeenLastCalledWith(expect.objectContaining({ action: "call_any" }));
    vi.mocked(getCardGame).mockResolvedValue({
      ...waiting,
      moves: pre("call_any"),
    });
    await client.invalidateQueries();
    const armed = await screen.findByRole("button", { name: "Call any", pressed: true });
    // Tapping it again clears it.
    fireEvent.click(armed);
    expect(start).toHaveBeenLastCalledWith(expect.objectContaining({ action: "no_pre_move" }));
  });

  it("between hands shows everyone's result and hand, with nothing to decide (stacks reset)", async () => {
    vi.mocked(getCardGame).mockResolvedValue({
      ...play,
      phase: "results",
      toActId: undefined,
      me: { hole: ["AS", "KD"] },
      moves: undefined,
      stacks: { [user.id]: 0, [other]: 2_000 },
      history: [
        {
          number: 1,
          buttonId: user.id,
          smallBlindId: user.id,
          bigBlindId: other,
          board: ["2C", "7D", "9H", "JS", "3D"],
          showdown: true,
          pots: [{ amount: 2_000, winners: [other], handName: "Pair of nines" }],
          shown: { [other]: ["9S", "9C"] },
          handNames: { [other]: "Three nines" },
          atShowdown: [user.id, other],
          deltas: { [user.id]: -1_000, [other]: 1_000 },
        },
      ],
    } as HoldemGame);
    ticket();
    const results = await screen.findByRole("list", { name: "Hand results" });
    expect(within(results).getByText("Three nines")).toBeInTheDocument();
    expect(within(results).getByText("+10.00")).toBeInTheDocument();
    // Losing your stack doesn't knock you out: the next hand deals everyone a fresh one.
    expect(screen.getByText("Hand 1 done.", { exact: false })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Rebuy|Sit out/ })).not.toBeInTheDocument();
  });
});
