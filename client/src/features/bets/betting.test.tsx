import { testQueryClient } from "@/test/render";
import { QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { LG_UP } from "@/lib/breakpoints";
import { App } from "@/app/app";
import { getChatUnread, getChatWindow, listLatestMessages } from "@/features/chat/api";
import { listInvites } from "@/features/social/api";
import {
  listTableBalances,
  listStandings,
  listSettles,
  listSettleTickets,
  getTable,
  listTables,
} from "@/features/tables/api";
import { getGamePlayers, getTicker, type TickerGame } from "@/features/sports/api";
import { currentUser } from "@/features/auth/api";
import {
  getBet,
  getBetBox,
  getBetLiveStats,
  getProposalOptions,
  getSportsDraft,
  listMyBets,
  nextSuggestedBets,
  reportSuggestedBetsSeen,
  listTableBets,
  quoteCardGame,
  readBetBox,
  reportBetBoxStep,
  type Bet,
  type BetBoxFill,
  type BetLiveStats,
  type DraftNumber,
  type SportsDraftResult,
  type SportsDraftTerms,
} from "./api";
import { proposalOptions, summaryOf, betting } from "@/test/api-fixtures";
import { BackendError, mutationRequest } from "@/lib/api-client";

const navigate = vi.hoisted(() => vi.fn(() => Promise.resolve()));
const route = vi.hoisted(() => ({ pathname: "/", search: {} as Record<string, string> }));
vi.mock("@tanstack/react-router", () => ({
  // Where a link goes, for the tests that check it.
  Link: ({
    children,
    to,
    search,
    "aria-label": label,
  }: {
    children: ReactNode;
    to?: string;
    search?: Record<string, string>;
    "aria-label"?: string;
  }) => (
    <a
      href={to ?? "#"}
      data-to={to}
      data-search={search && JSON.stringify(search)}
      aria-label={label}
    >
      {children}
    </a>
  ),
  useNavigate: () => navigate,
  useRouterState: ({
    select,
  }: {
    select: (state: { location: { pathname: string; search: Record<string, string> } }) => unknown;
  }) => select({ location: route }),
}));
vi.mock("@/features/auth/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/auth/api")>()),
  currentUser: vi.fn(),
}));
vi.mock("@/features/tables/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/tables/api")>()),
  getTable: vi.fn(),
  listTables: vi.fn(),
  listTableBalances: vi.fn(),
  listStandings: vi.fn(),
  listSettles: vi.fn(),
  listSettleTickets: vi.fn(),
}));
vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  listTableBets: vi.fn(),
  listMyBets: vi.fn(),
  getBet: vi.fn(),
  getProposalOptions: vi.fn(),
  quoteCardGame: vi.fn(),
  getBetLiveStats: vi.fn(),
  getSportsDraft: vi.fn(),
  getBetBox: vi.fn(),
  readBetBox: vi.fn(),
  reportBetBoxStep: vi.fn(),
  nextSuggestedBets: vi.fn(),
  reportSuggestedBetsSeen: vi.fn(),
}));
vi.mock("@/lib/api-client", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/lib/api-client")>()),
  mutationRequest: vi.fn(),
}));
vi.mock("@/features/sports/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/sports/api")>()),
  getTicker: vi.fn(),
  getGamePlayers: vi.fn(),
}));
vi.mock("@/features/chat/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/chat/api")>()),
  getChatUnread: vi.fn(),
  getChatWindow: vi.fn(),
  markRead: vi.fn(),
  listLatestMessages: vi.fn(),
}));
vi.mock("@/features/social/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/social/api")>()),
  listInvites: vi.fn(),
}));

const user = {
  id: "123e4567-e89b-42d3-a456-426614174000",
  username: "host",
  hue: 1,
  role: "PLAYER" as const,
};
const table = {
  id: "123e4567-e89b-42d3-a456-426614174001",
  name: "Test table",
  emoji: "T",
  memberIds: [user.id],
  hostId: user.id,
  hostsOnlyBets: false,
  u2pickEnabled: true,
  pollsEnabled: true,
  jackblackEnabled: true,
  holdemEnabled: true,
  sportsModesOff: [] as (
    "totals" | "spreads" | "player_props" | "king_of_the_hill" | "next_score"
  )[],
  leaguesOff: [] as ("NBA" | "NFL")[],
  disabledPermissions: {},
  startingPointsCents: 100000,
  betting: betting(),
};
const bet: Bet = {
  id: "123e4567-e89b-42d3-a456-426614174002",
  tableId: table.id,
  proposerId: user.id,
  modeId: "u2pick",
  config: {},
  question: "Who wins?",
  choices: ["Yes", "No"],
  wagerCents: 100,
  forFun: false,
  status: "ACTIVE",
  // Far enough ahead that the ticket stays open for picks during the test.
  locksAt: new Date(Date.now() + 10 * 60_000).toISOString(),
  createdAt: new Date(Date.now() - 60_000).toISOString(),
  resultFinal: false,
  pickCount: 0,
  myPick: null,
  myParticipation: "not_joined",
  viewerCanCall: false,
  viewerCanOverride: false,
  // Open and not picked: the server says you can join.
  viewerCanJoin: true,
  viewerCanRematch: false,
  viewerCanVote: false,
  participantIds: [],
};

const locked: Bet = {
  ...bet,
  status: "PENDING",
  settledBy: "hosts",
  pickCount: 1,
  picks: [{ userId: user.id, choice: "Yes" }],
};

function renderApp() {
  const client = testQueryClient();
  return render(
    <QueryClientProvider client={client}>
      <App />
    </QueryClientProvider>,
  );
}

/** Opens the ticket's "Call it" menu (Radix opens menus from the keyboard in jsdom) and confirms a result. */
async function callIt(result: string) {
  const trigger = await screen.findByRole("button", { name: "Call it" });
  fireEvent.keyDown(trigger, { key: "Enter" });
  fireEvent.click(await screen.findByRole("menuitem", { name: result }));
  fireEvent.click(await screen.findByRole("button", { name: "Confirm" }));
}

/**
 * Opens the proposal sheet on every mode: with no suggested bets and no typing it moves to the U2Pick tab once the feed
 * comes back empty, which opens U2Pick's setup; back from it is every mode.
 */
async function openPropose() {
  fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
  fireEvent.click(await screen.findByRole("button", { name: "Back to modes" }));
  await screen.findByRole("button", { name: /^U2Pick/ });
}

/** Opens the proposal sheet on U2Pick and fills the question. */
async function startU2Pick(question: string) {
  await openPropose();
  fireEvent.click(await screen.findByRole("button", { name: /^U2Pick/ }));
  fireEvent.change(screen.getByLabelText("Bet question"), { target: { value: question } });
}

beforeEach(() => {
  localStorage.clear();
  vi.resetAllMocks();
  route.pathname = `/tables/${table.id}`;
  route.search = {};
  vi.mocked(currentUser).mockResolvedValue(user);
  vi.mocked(getTable).mockResolvedValue(table);
  vi.mocked(listTableBets).mockResolvedValue([bet]);
  vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
  vi.mocked(listTableBalances).mockResolvedValue([]);
  vi.mocked(listStandings).mockResolvedValue({ items: [], nextCursor: null });
  vi.mocked(listSettles).mockResolvedValue({
    items: [],
    nextCursor: null,
    viewerCanSettle: true,
    settleNote: null,
  });
  vi.mocked(getChatUnread).mockResolvedValue({ firstUnreadMessageId: null, unreadCount: 0 });
  vi.mocked(getChatWindow).mockResolvedValue({ items: [], previousCursor: null, nextCursor: null });
  vi.mocked(getTicker).mockResolvedValue([liveGame]);
  vi.mocked(listLatestMessages).mockResolvedValue([{ tableId: table.id, message: null }]);
  vi.mocked(listInvites).mockResolvedValue([]);
  vi.mocked(getProposalOptions).mockResolvedValue(proposalOptions);
  marketLines = true;
  vi.mocked(getSportsDraft).mockImplementation(fakeSportsDraft);
  vi.mocked(getBetBox).mockResolvedValue({ available: false, maxChars: 1000, tips: [] });
  // No suggested bets by default, so the Propose sheet moves to the U2Pick tab; the For you tests serve some.
  vi.mocked(nextSuggestedBets).mockResolvedValue(noSuggestions);
  vi.mocked(reportSuggestedBetsSeen).mockResolvedValue();
});

const noSuggestions = {
  canSend: true,
  items: [],
  more: false,
  note: "No bets to suggest right now. Type one, or write your own in U2Pick.",
  filters: { leagues: [], games: [], modes: [] },
};

/** The player setup shows once the roster and the debounced draft are in, which can take a while under load. */
const DRAFT_WAIT = { timeout: 4000 };

/** Opens the preview once the server has checked the setup (Preview waits for the check). */
async function previewOnceChecked() {
  const preview = screen.getByRole("button", { name: "Preview" });
  await waitFor(() => expect(preview).toBeEnabled(), DRAFT_WAIT);
  fireEvent.click(preview);
}

/** Whether the fake draft finds sportsbook lines for score modes (a test turns it off). */
let marketLines = true;

/**
 * A stand-in for the server's draft (`SportsDraftService`), enough for these flows: score lines from sportsbook lines
 * (the league's typical line here) or none, a player's line just above their number, King Of The Hill targets just
 * above each player's number, and the question worded with the numbers.
 */
async function fakeSportsDraft(mode: string, terms: SportsDraftTerms): Promise<SportsDraftResult> {
  const game = (await getTicker())?.find((g) => g.id === terms.gameId);
  const draftMode = mode as SportsDraftResult["mode"];
  const base = {
    mode: draftMode,
    gameId: terms.gameId,
    question: null,
    choices: [],
    problems: [],
    line: null,
    targets: [],
    playerCount: 0,
    liveStats: null,
    notes: [] as string[],
  } satisfies SportsDraftResult;
  if (!game) return { ...base, problems: [{ field: "game", message: "Pick a game." }] };
  // Lines step by a half point, targets by one.
  const number = (
    min: number,
    max: number,
    suggested: number | null,
    step = 0.5,
    source: DraftNumber["source"] = null,
    start = suggested ?? min,
  ): DraftNumber => ({ min, max, step, suggested, start, source });
  if (mode === "totals" || mode === "spreads") {
    const nfl = game.league === "NFL";
    const typical = mode === "totals" ? (nfl ? 45.5 : 224.5) : nfl ? -3.5 : -5.5;
    const suggested = marketLines ? typical : null;
    const rule =
      mode === "totals"
        ? number(0.5, 999.5, suggested, 0.5, marketLines ? "lines" : null, typical)
        : number(-99.5, 99.5, suggested, 0.5, marketLines ? "lines" : null, typical);
    const line = terms.line ?? suggested;
    if (line === null)
      return { ...base, line: rule, problems: [{ field: "line", message: "Set a line." }] };
    const question =
      mode === "totals"
        ? `${game.away.abbreviation} + ${game.home.abbreviation} combined: over or under ${line}?`
        : `${game.home.abbreviation} ${line} vs ${game.away.abbreviation}?`;
    // Details' live stats end with the Suggested line when there is one.
    const liveStats: BetLiveStats | null =
      suggested === null
        ? null
        : {
            gameId: game.id,
            league: game.league,
            status: "LIVE",
            period: 2,
            clock: "Q2 5:00",
            away: { abbreviation: game.away.abbreviation, score: 50 },
            home: { abbreviation: game.home.abbreviation, score: 50 },
            closed: false,
            rows: [
              {
                label: "Combined score",
                detail: null,
                proposed: 100,
                locked: null,
                current: 100,
                target: line,
                targetLabel: "Line",
              },
            ],
            suggestedLine: {
              label: "Suggested line",
              detail: mode === "spreads" ? `${game.home.abbreviation} spread` : null,
              signed: mode === "spreads",
              proposed: suggested,
              locked: null,
              current: suggested,
            },
            state: null,
          };
    return { ...base, question, line: rule, liveStats };
  }
  const roster = await getGamePlayers(game.id);
  const picked = (terms.players ?? []).map((id) => roster.players.find((p) => p.id === id)!);
  const label = (key: string) => roster.stats.find((s) => s.key === key)?.label.toLowerCase() ?? "";
  const now = (index: number, key: string) => picked[index]?.stats[key] ?? 0;
  if (mode === "player_props") {
    const stat = terms.stat ?? "";
    const line = number(now(0, stat) + 0.5, 999.5, now(0, stat) + 0.5);
    if (picked.length !== 1)
      return {
        ...base,
        playerCount: 1,
        problems: [{ field: "players", message: "Pick a player." }],
      };
    const chosen = terms.line ?? line.suggested;
    return {
      ...base,
      playerCount: 1,
      line,
      question: `${picked[0]!.name} ${label(stat)}: over or under ${chosen}?`,
    };
  }
  // King Of The Hill.
  const stats = terms.stats ?? [];
  const [first = "", second = first] = stats;
  if (picked.length !== 2)
    return {
      ...base,
      playerCount: 2,
      problems: [{ field: "players", message: "Pick two players." }],
    };
  const shared = Math.max(now(0, first), now(1, second)) + 1;
  const targets = [
    number(now(0, first) + 1, 999, first === second ? shared : now(0, first) + 1, 1),
    number(now(1, second) + 1, 999, first === second ? shared : now(1, second) + 1, 1),
  ];
  const [a, b] = terms.targets?.length === 2 ? terms.targets : targets.map((t) => t.suggested);
  const [one, two] = picked as [(typeof picked)[0], (typeof picked)[0]];
  const question =
    first === second
      ? a === b
        ? `First to ${a} ${label(first)}: ${one!.name} or ${two!.name}?`
        : `First to their ${label(first)} target: ${one!.name} (${a}) or ${two!.name} (${b})?`
      : `First to their target: ${one!.name} (${a} ${label(first)}) or ${two!.name} (${b} ${label(second)})?`;
  return { ...base, playerCount: 2, targets, question };
}

const liveGame: TickerGame = {
  id: "NBA-18447",
  league: "NBA",
  status: "LIVE",
  startsAt: "2026-11-14T00:00:00Z",
  period: 3,
  clock: "Q3 5:12",
  home: { abbreviation: "BOS", score: 80 },
  away: { abbreviation: "NYK", score: 77 },
  observedAt: "2026-11-14T01:30:00Z",
  dev: false,
};

/**
 * Shows the table's front bet where tickets live, on Tickets at its tab (the table only links there), and returns
 * the ticket. Tickets reads whatever the table's bets are mocked to, so a test's sequence of reads carries over.
 */
async function openTicket(status: Bet["status"] = "ACTIVE") {
  route.pathname = "/tickets";
  route.search = { status };
  vi.mocked(listMyBets).mockImplementation(async ({ status: tab }) => ({
    items: (await listTableBets(table.id)).filter((each) => each.status === tab),
    nextCursor: null,
  }));
  renderApp();
  const ticket = (await screen.findByRole("heading", { name: "Who wins?" })).closest("article");
  return within(ticket as HTMLElement);
}

/** The side panel and the phone tab strip both have the tab; either opens it. */
async function openTab(name: string) {
  fireEvent.click((await screen.findAllByRole("tab", { name }))[0]!);
}
afterEach(() => vi.unstubAllGlobals());

// The tests that render the whole app through the proposal sheet take ~1 s alone but several under a full parallel
// run, so those two get a longer limit.
describe("U2Pick betting", () => {
  it("resends a finished bet: the proposal sheet opens on its preview, its setup filled in behind it", async () => {
    const settled: Bet = {
      ...locked,
      status: "SETTLED",
      question: "Will Sam be late?",
      choices: ["Yes", "No", "Maybe"],
      winningChoice: "Yes",
      settledBy: "anyone",
    };
    vi.mocked(listTableBets).mockResolvedValue([settled]);
    route.search = { resend: settled.id };
    renderApp();
    // The whole app loads, then the sheet checks the terms: slower under the full suite's load.
    expect(
      await screen.findByText("Preview", { selector: "h2" }, { timeout: 5000 }),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Send/ })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Back to setup" }));
    expect(await screen.findByLabelText("Bet question")).toHaveValue("Will Sam be late?");
    expect(screen.getByDisplayValue("Maybe")).toBeInTheDocument();
  });

  it("resends a bet whose game stopped taking bets: a toast says so and the mode starts over", async () => {
    const settled: Bet = {
      ...locked,
      status: "SETTLED",
      modeId: "totals",
      gameId: "NBA-99999",
      config: { line: 210.5 },
      includesOvertime: true,
      question: "Total points: over or under 210.5?",
      choices: ["Over", "Under"],
      winningChoice: "Over",
    };
    vi.mocked(listTableBets).mockResolvedValue([settled]);
    route.search = { resend: settled.id };
    renderApp();
    expect(
      await screen.findByText(
        "That game isn't taking bets anymore. Set the bet up again.",
        {},
        { timeout: 5000 },
      ),
    ).toBeInTheDocument();
    // Totals' setup, started over on the open game, not the preview.
    expect(screen.getByText("Totals", { selector: "h2" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Preview" })).toBeInTheDocument();
  });

  it("opens a mode's info from the (i) beside its name, in place of the setup", async () => {
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /^U2Pick/ }));
    // The setup has no long explanations; they're behind the (i).
    expect(screen.queryByText(/Sending a bet doesn't place your pick/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "How U2Pick works" }));
    expect(screen.getByText("How it works")).toBeInTheDocument();
    expect(screen.getByText("Who's late")).toBeInTheDocument();
    expect(screen.getByText(/Sending a bet doesn't place your pick/)).toBeInTheDocument();
    expect(screen.queryByLabelText("Bet question")).not.toBeInTheDocument();
    // Back returns to the setup as it was.
    fireEvent.click(screen.getAllByRole("button", { name: "Back to setup" })[0]!);
    expect(screen.getByLabelText("Bet question")).toBeInTheDocument();
  });

  it("sends a U2Pick from the preview", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(new Response(JSON.stringify(bet)));
    renderApp();
    await openPropose();
    expect(screen.queryByText("Coming soon")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Player Props/ })).toBeEnabled();
    expect(screen.getByRole("button", { name: /Totals/ })).toBeEnabled();
    fireEvent.click(screen.getByRole("button", { name: /^U2Pick/ }));
    expect(screen.getByRole("button", { name: "Preview" })).toBeDisabled();
    expect(screen.getByText("Write what you're betting on.")).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Bet question"), { target: { value: " Who wins? " } });
    // The wager slider: Page Up jumps ten 0.10 steps, 1.00 to 2.00.
    fireEvent.keyDown(screen.getByRole("slider", { name: "Wager in points" }), { key: "PageUp" });
    fireEvent.click(screen.getByRole("tab", { name: "5m" }));
    fireEvent.click(screen.getByRole("button", { name: "Preview" }));
    expect(await screen.findByText("Preview", { selector: "h2" })).toBeInTheDocument();
    expect(mutationRequest).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: /Send 2.00 pts/ }));
    await waitFor(() => expect(mutationRequest).toHaveBeenCalledOnce());
    expect(mutationRequest).toHaveBeenCalledWith(
      `/tables/${table.id}/bets`,
      "POST",
      expect.any(String),
      {
        modeId: "u2pick",
        config: {},
        question: "Who wins?",
        choices: ["Yes", "No"],
        wagerCents: 200,
        durationSec: 300,
        settledBy: "hosts",
      },
    );
    // Success is silent; the action is done once its saved retry is cleared.
    await waitFor(() => expect(localStorage.getItem(`p2picks:bet-action:${user.id}`)).toBeNull());
  }, 15_000);

  it("proposes a Player Props on a game's player, with the line starting above their number", async () => {
    vi.mocked(getGamePlayers).mockResolvedValue({
      stats: [
        { key: "points", label: "Points" },
        { key: "rebounds", label: "Rebounds" },
      ],
      players: [
        {
          id: "NBA-1",
          name: "Ann Archer",
          position: "G",
          team: "BOS",
          played: true,
          stats: { points: 20 },
        },
        {
          id: "NBA-2",
          name: "Ben Baker",
          position: "F",
          team: "NYK",
          played: true,
          stats: { points: 8 },
        },
      ],
    });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "player_props", gameId: liveGame.id })),
    );
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /Player Props/ }));
    expect(await screen.findByRole("tab", { name: "Points" }, DRAFT_WAIT)).toBeInTheDocument();
    expect(await screen.findByText("Pick a player.")).toBeInTheDocument();
    const trigger = screen.getByRole("combobox", { name: "Player" });
    fireEvent.keyDown(trigger, { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: /Ann Archer, BOS G \(20 points/ }));
    await waitFor(
      () => expect(screen.getByLabelText("Stat line")).toHaveTextContent("20.5"),
      DRAFT_WAIT,
    );
    await previewOnceChecked();
    expect(await screen.findByText("Ann Archer points: over or under 20.5?")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Send 1.00 pts/ }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/tables/${table.id}/bets`,
        "POST",
        expect.any(String),
        expect.objectContaining({
          modeId: "player_props",
          gameId: liveGame.id,
          config: { line: 20.5, stat: "points", players: ["NBA-1"] },
        }),
      ),
    );
  });

  it("proposes a King Of The Hill whose second target follows the first until it's moved", async () => {
    vi.mocked(getGamePlayers).mockResolvedValue({
      stats: [{ key: "points", label: "Points" }],
      players: [
        {
          id: "NBA-1",
          name: "Ann Archer",
          position: "G",
          team: "BOS",
          played: true,
          stats: { points: 20 },
        },
        {
          id: "NBA-2",
          name: "Ben Baker",
          position: "F",
          team: "NYK",
          played: true,
          stats: { points: 8 },
        },
      ],
    });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "king_of_the_hill", gameId: liveGame.id })),
    );
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /King Of The Hill/ }));
    expect(await screen.findAllByRole("tab", { name: "Points" }, DRAFT_WAIT)).toHaveLength(2);
    for (const [slot, name] of [
      ["Player 1", /Ann Archer, BOS/],
      ["Player 2", /Ben Baker, NYK/],
    ] as const) {
      fireEvent.keyDown(screen.getByRole("combobox", { name: slot }), { key: "Enter" });
      fireEvent.click(await screen.findByRole("option", { name }));
    }
    // Both start just above Ann's 20; Ben's follows Ann's as it moves.
    await waitFor(
      () => expect(screen.getByLabelText("Player 1 target")).toHaveTextContent("21"),
      DRAFT_WAIT,
    );
    expect(screen.getByLabelText("Player 2 target")).toHaveTextContent("21");
    fireEvent.click(screen.getByRole("button", { name: "Increase Player 1 target" }));
    expect(screen.getByLabelText("Player 2 target")).toHaveTextContent("22");
    expect(
      screen.getByText("Matches player 1's stat and target until you change them."),
    ).toBeInTheDocument();
    // Once Ben's is moved it's his own, and stops following.
    fireEvent.click(screen.getByRole("button", { name: "Decrease Player 2 target" }));
    fireEvent.click(screen.getByRole("button", { name: "Increase Player 1 target" }));
    expect(screen.getByLabelText("Player 1 target")).toHaveTextContent("23");
    expect(screen.getByLabelText("Player 2 target")).toHaveTextContent("21");
    expect(screen.getByText("Matches player 1's stat until you change it.")).toBeInTheDocument();
    await previewOnceChecked();
    expect(
      await screen.findByText("First to their points target: Ann Archer (23) or Ben Baker (21)?"),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Send 1.00 pts/ }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/tables/${table.id}/bets`,
        "POST",
        expect.any(String),
        expect.objectContaining({
          modeId: "king_of_the_hill",
          config: { targets: [23, 21], stats: ["points", "points"], players: ["NBA-1", "NBA-2"] },
        }),
      ),
    );
  }, 15_000);

  it("proposes a King Of The Hill with each player's own stat and a target in it", async () => {
    vi.mocked(getGamePlayers).mockResolvedValue({
      stats: [
        { key: "points", label: "Points" },
        { key: "rebounds", label: "Rebounds" },
      ],
      players: [
        {
          id: "NBA-1",
          name: "Ann Archer",
          position: "G",
          team: "BOS",
          played: true,
          stats: { points: 20, rebounds: 1 },
        },
        {
          id: "NBA-2",
          name: "Ben Baker",
          position: "C",
          team: "NYK",
          played: true,
          stats: { points: 8, rebounds: 6 },
        },
      ],
    });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "king_of_the_hill", gameId: liveGame.id })),
    );
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /King Of The Hill/ }));
    await screen.findAllByRole("tab", { name: "Points" }, DRAFT_WAIT);
    for (const [slot, name] of [
      ["Player 1", /Ann Archer, BOS/],
      ["Player 2", /Ben Baker, NYK/],
    ] as const) {
      fireEvent.keyDown(screen.getByRole("combobox", { name: slot }), { key: "Enter" });
      fireEvent.click(await screen.findByRole("option", { name }));
    }
    // Ben races in rebounds: his target starts just above his 6, his own.
    const benStat = screen.getByRole("tablist", { name: "Player 2 stat" });
    fireEvent.click(within(benStat).getByRole("tab", { name: "Rebounds" }));
    await waitFor(
      () => expect(screen.getByLabelText("Player 2 target")).toHaveTextContent("7"),
      DRAFT_WAIT,
    );
    expect(screen.getByLabelText("Player 1 target")).toHaveTextContent("21");
    expect(screen.queryByText(/Matches player 1/)).toBeNull();
    await previewOnceChecked();
    expect(
      await screen.findByText(
        "First to their target: Ann Archer (21 points) or Ben Baker (7 rebounds)?",
      ),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Send 1.00 pts/ }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/tables/${table.id}/bets`,
        "POST",
        expect.any(String),
        expect.objectContaining({
          modeId: "king_of_the_hill",
          config: { targets: [21, 7], stats: ["points", "rebounds"], players: ["NBA-1", "NBA-2"] },
        }),
      ),
    );
  }, 15_000);

  it("switching league starts the player setup over on that league's game", async () => {
    const nflGame: TickerGame = {
      ...liveGame,
      id: "NFL-1",
      league: "NFL",
      clock: "Q2 3:00",
      home: { abbreviation: "PHI", score: 14 },
      away: { abbreviation: "DAL", score: 7 },
    };
    vi.mocked(getTicker).mockResolvedValue([liveGame, nflGame]);
    vi.mocked(getGamePlayers).mockImplementation(async (gameId) =>
      gameId === liveGame.id
        ? {
            stats: [
              { key: "points", label: "Points" },
              { key: "rebounds", label: "Rebounds" },
            ],
            players: [
              {
                id: "NBA-1",
                name: "Ann Archer",
                position: "G",
                team: "BOS",
                played: true,
                stats: {},
              },
            ],
          }
        : {
            stats: [{ key: "passing_yards", label: "Passing yards" }],
            players: [
              {
                id: "NFL-9",
                name: "Cal Carter",
                position: "QB",
                team: "PHI",
                played: true,
                stats: {},
              },
            ],
          },
    );
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /Player Props/ }));
    fireEvent.click(await screen.findByRole("tab", { name: "Rebounds" }, DRAFT_WAIT));
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Player" }), { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: /Ann Archer/ }));
    expect(screen.getByRole("combobox", { name: "Player" })).toHaveTextContent("Ann Archer");

    fireEvent.click(screen.getByRole("tab", { name: "NFL" }));
    expect(
      await screen.findByRole("radio", { name: /DAL.*PHI/, checked: true }),
    ).toBeInTheDocument();
    expect(
      await screen.findByRole("tab", { name: "Passing yards", selected: true }, DRAFT_WAIT),
    ).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Player" })).toHaveTextContent("Choose a player");
    expect(await screen.findByText("Pick a player.")).toBeInTheDocument();
  });

  it("offers a mode only on leagues whose data plan can settle it", async () => {
    const nflGame: TickerGame = {
      ...liveGame,
      id: "NFL-1",
      league: "NFL",
      home: { abbreviation: "PHI", score: 14 },
      away: { abbreviation: "DAL", score: 7 },
    };
    vi.mocked(getTicker).mockResolvedValue([liveGame, nflGame]);
    // The NFL on Free in its off-season: no player stats, so no Player Props there; Totals still open.
    vi.mocked(getProposalOptions).mockResolvedValue({
      ...proposalOptions,
      modes: proposalOptions.modes.map((m) =>
        m.id === "player_props"
          ? { ...m, leagues: ["NBA"] }
          : m.id === "totals"
            ? { ...m, leagues: ["NBA", "NFL"] }
            : m,
      ),
    });
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /Player Props/ }));
    expect(await screen.findByRole("radio", { name: /NYK.*BOS/ })).toBeInTheDocument();
    expect(screen.queryByRole("tab", { name: "NFL" })).not.toBeInTheDocument();
    expect(screen.queryByRole("radio", { name: /DAL.*PHI/ })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: /Back|Change mode/ }));
    fireEvent.click(await screen.findByRole("button", { name: /Totals/ }));
    expect(await screen.findByRole("tab", { name: "NFL" })).toBeInTheDocument();
  });

  it("starts an NFL-only mode on an NFL game, not the NBA game listed first", async () => {
    const nflGame: TickerGame = {
      ...liveGame,
      id: "NFL-1",
      league: "NFL",
      home: { abbreviation: "PHI", score: 14 },
      away: { abbreviation: "DAL", score: 7 },
    };
    vi.mocked(getTicker).mockResolvedValue([liveGame, nflGame]);
    renderApp();
    await openPropose();
    // Wait for GET /modes, so the mode's leagues are known when it's picked.
    await waitFor(() =>
      expect(screen.getByRole("button", { name: /Predict Drive/ })).toBeEnabled(),
    );
    // Its card shows only the leagues the server lists for it.
    const card = screen.getByRole("button", { name: /Predict Drive/ });
    expect(within(card).getByText("NFL")).toBeInTheDocument();
    expect(within(card).queryByText("NBA")).not.toBeInTheDocument();
    expect(
      within(screen.getByRole("button", { name: /Next Score/ })).getByText("NBA"),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Predict Drive/ }));
    expect(
      await screen.findByRole("radio", { name: /DAL.*PHI/, checked: true }),
    ).toBeInTheDocument();
    expect(screen.queryByRole("radio", { name: /NYK.*BOS/ })).not.toBeInTheDocument();
    expect(screen.queryByText(/No NBA games/)).not.toBeInTheDocument();
    expect(screen.queryByRole("switch", { name: "Overtime counts" })).not.toBeInTheDocument();
  });

  it("stacks up to four games and scrolls five or more sideways", async () => {
    const nfl = (n: number): TickerGame => ({ ...liveGame, id: `NFL-${n}`, league: "NFL" });
    vi.mocked(getTicker).mockResolvedValue([liveGame, ...[1, 2, 3, 4, 5].map((n) => nfl(n))]);
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /Totals/ }));
    const games = await screen.findByRole("radiogroup", { name: "Game" });
    expect(games).toHaveClass("grid");
    fireEvent.click(screen.getByRole("tab", { name: "NFL" }));
    await waitFor(() => expect(screen.getAllByRole("radio", { name: /NYK.*BOS/ })).toHaveLength(5));
    expect(screen.getByRole("radiogroup", { name: "Game" })).toHaveClass("overflow-x-auto");
  });

  it("opens from the game page with the modes in its league, each sports mode starting on that game", async () => {
    const nflGame: TickerGame = {
      ...liveGame,
      id: "NFL-77",
      league: "NFL",
      status: "SCHEDULED",
      startsAt: "2099-11-14T18:00:00Z",
      home: { abbreviation: "BUF", score: null },
      away: { abbreviation: "KC", score: null },
    };
    vi.mocked(getTicker).mockResolvedValue([liveGame, nflGame]);
    route.search = { game: nflGame.id };
    renderApp();
    expect(await screen.findByText("Choose a mode for KC @ BUF.")).toBeInTheDocument();
    // The NFL league: its sports modes and U2Pick (which can be about the game), no card games.
    expect(await screen.findByRole("button", { name: /^U2Pick/ })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Predict Drive/ })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Jackblack/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Hold'em/ })).not.toBeInTheDocument();
    // Mode availability (GET /modes) arrives with the page; wait until Totals can be picked.
    const totals = screen.getByRole("button", { name: /Totals/ });
    await waitFor(() => expect(totals).toBeEnabled());
    fireEvent.click(totals);
    expect(
      await screen.findByRole("radio", { name: /KC.*BUF/, checked: true }),
    ).toBeInTheDocument();
    // The NFL game's league and default line, not the NBA game listed first.
    expect(screen.getByRole("tab", { name: "NFL", selected: true })).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByLabelText("Total points line")).toHaveTextContent("45.5"),
    );
  }, 15_000);

  it("game page: greys tables you can't start a bet at and links the rest with the game", async () => {
    const hostsOnly = {
      ...table,
      id: "123e4567-e89b-42d3-a456-426614174055",
      name: "Hosts",
      hostsOnlyBets: true,
      hostId: "123e4567-e89b-42d3-a456-426614174099",
      betting: betting({ propose: "Only the host can start bets at this table." }),
    };
    vi.mocked(listTables).mockResolvedValue([
      summaryOf(table, user.id),
      summaryOf(hostsOnly, user.id),
    ]);
    route.pathname = "/games";
    route.search = { game: liveGame.id };
    renderApp();
    expect(
      await screen.findByRole("radio", { name: /NYK.*BOS/, checked: true }),
    ).toBeInTheDocument();
    expect(
      await screen.findByText("Only the host can start bets at this table."),
    ).toBeInTheDocument();
    expect(screen.getByText(table.name).closest("a")).not.toBeNull();
    expect(screen.getByText("Hosts").closest("[aria-disabled]")).not.toBeNull();
    // The page lists the games itself, so the score strip isn't shown above it.
    expect(screen.queryByRole("region", { name: "Live games" })).not.toBeInTheDocument();
  });

  it("game page: a finished game is listed greyed and asks for another", async () => {
    vi.mocked(getTicker).mockResolvedValue([
      liveGame,
      { ...liveGame, id: "NBA-1", status: "FINAL" },
    ]);
    route.pathname = "/games";
    route.search = { game: "NBA-1" };
    renderApp();
    expect(await screen.findByText(/can't take new bets any more/)).toBeInTheDocument();
    const radios = screen.getAllByRole("radio");
    expect(radios.map((r) => (r as HTMLButtonElement).disabled)).toEqual([false, true]);
  });

  it("proposes a Totals on a live game; the server builds the question", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(
        JSON.stringify({
          ...bet,
          modeId: "totals",
          gameId: liveGame.id,
          question: "NYK + BOS combined: over or under 225?",
          choices: ["Over", "Under"],
        }),
      ),
    );
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /Totals/ }));
    expect(
      await screen.findByRole("radio", { name: /NYK.*BOS/, checked: true }),
    ).toBeInTheDocument();
    // The suggested line (from sportsbook lines) is tagged; once moved it's the proposer's own.
    await waitFor(() =>
      expect(screen.getByLabelText("Total points line")).toHaveTextContent("224.5Suggested"),
    );
    fireEvent.click(screen.getByRole("button", { name: "Increase Total points line" }));
    expect(screen.getByLabelText("Total points line")).toHaveTextContent(/^225$/);
    fireEvent.click(screen.getByRole("switch", { name: "Overtime counts" }));
    await previewOnceChecked();
    expect(await screen.findByText("NYK + BOS combined: over or under 225?")).toBeInTheDocument();
    // Details' live stats end with the suggested line, whatever line was picked.
    expect(screen.getByText("Suggested line").parentElement).toHaveTextContent(
      "Proposed224.5At lock–Now224.5",
    );
    fireEvent.click(screen.getByRole("button", { name: /Send 1.00 pts/ }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/tables/${table.id}/bets`,
        "POST",
        expect.any(String),
        {
          modeId: "totals",
          gameId: liveGame.id,
          config: { line: 225 },
          includesOvertime: false,
          wagerCents: 100,
          durationSec: proposalOptions.pickWindowSec.start,
        },
      ),
    );
  });

  it("leaves the line to the proposer when there's no suggested line", async () => {
    marketLines = false;
    renderApp();
    await openPropose();
    fireEvent.click(screen.getByRole("button", { name: /Totals/ }));
    await waitFor(
      () => expect(screen.getByLabelText("Total points line")).toHaveTextContent("Set a line"),
      DRAFT_WAIT,
    );
    expect(await screen.findByText("Set a line.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Preview" })).toBeDisabled();
    // The slider waits at a typical line; the first step sets it from there.
    fireEvent.click(screen.getByRole("button", { name: "Increase Total points line" }));
    expect(screen.getByLabelText("Total points line")).toHaveTextContent(/^225$/);
    await previewOnceChecked();
    expect(await screen.findByText("NYK + BOS combined: over or under 225?")).toBeInTheDocument();
    expect(screen.queryByText("Suggested line")).not.toBeInTheDocument();
  });

  it("sets Jackblack up from the server's setup and worst case; a refused quote says why", async () => {
    vi.mocked(quoteCardGame).mockResolvedValue({ fewestCents: 800, mostCents: 4_800 });
    renderApp();
    await openPropose();
    const jackblack = screen.getByRole("button", { name: /Jackblack/ });
    await waitFor(() => expect(jackblack).toBeEnabled());
    fireEvent.click(jackblack);
    // The server's starting rules and its worst case for them (fewest and most players).
    expect(await screen.findByText("48.00")).toBeInTheDocument();
    expect(screen.getByText("8.00")).toBeInTheDocument();
    expect(quoteCardGame).toHaveBeenCalledWith(
      "jackblack",
      {
        wagerCents: 100,
        doubling: true,
        splitting: true,
        blackjackPays: "3:2",
        decisionSec: 30,
        minPlayers: 2,
        maxPlayers: 7,
      },
      expect.anything(),
    );
    vi.mocked(quoteCardGame).mockRejectedValue(
      new BackendError(
        "Bad settings",
        400,
        "invalid_settings",
        "The decision timer is 10 to 60 seconds.",
      ),
    );
    const timer = screen.getByLabelText("Decision timer").parentElement!;
    fireEvent.click(within(timer).getByRole("button", { name: "Increase" }));
    expect(await screen.findByText("The decision timer is 10 to 60 seconds.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Open the table/ })).toBeDisabled();
  });

  it("shows a player bet's live stats in Details: when proposed, at lock and now", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue({
      gameId: liveGame.id,
      league: "NFL",
      status: "LIVE",
      period: 3,
      clock: "Q3 5:12",
      away: { abbreviation: "BUF", score: 17 },
      home: { abbreviation: "NE", score: 21 },
      closed: false,
      suggestedLine: null,
      state: null,
      rows: [
        {
          label: "Drake Maye passing yards",
          detail: "NE QB",
          proposed: 112,
          locked: 140,
          current: 233,
          target: 250.5,
          targetLabel: "Line",
        },
      ],
    });
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...locked,
        modeId: "player_props",
        gameId: liveGame.id,
        question: "Who wins?",
        choices: ["Over", "Under"],
        picks: [{ userId: user.id, choice: "Over" }],
      },
    ]);
    const ticket = await openTicket("PENDING");
    fireEvent.click(ticket.getByRole("button", { name: /Details/ }));
    const details = within(await screen.findByRole("dialog", { name: "Who wins?" }));
    expect(await details.findByText("Drake Maye passing yards")).toBeInTheDocument();
    expect(details.getByText("NE QB")).toBeInTheDocument();
    expect(details.getByText("Line 250.5")).toBeInTheDocument();
    expect(details.getByLabelText("Proposed: 112")).toBeInTheDocument();
    expect(details.getByLabelText("At lock: 140")).toBeInTheDocument();
    expect(details.getByLabelText("Now: 233")).toBeInTheDocument();
    expect(details.getByText(/BUF 17 at NE 21, Q3 5:12/)).toBeInTheDocument();
    expect(getBetLiveStats).toHaveBeenCalledWith(locked.id, expect.anything());
  });

  it("shows a Predict Drive bet's drive in Details, as the server words it", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue({
      gameId: liveGame.id,
      league: "NFL",
      status: "LIVE",
      period: 2,
      clock: "Q2",
      away: { abbreviation: "BUF", score: 7 },
      home: { abbreviation: "NE", score: 3 },
      closed: false,
      suggestedLine: null,
      state: { label: "Drive", text: "NE's drive, Q2, 5 plays" },
      rows: [],
    });
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...locked,
        modeId: "predict_drive",
        gameId: liveGame.id,
        question: "Who wins?",
        choices: ["Touchdown", "Field goal", "Punt", "Turnover"],
        picks: [{ userId: user.id, choice: "Punt" }],
      },
    ]);
    const ticket = await openTicket("PENDING");
    fireEvent.click(ticket.getByRole("button", { name: /Details/ }));
    const details = within(await screen.findByRole("dialog", { name: "Who wins?" }));
    expect(await details.findByText("NE's drive, Q2, 5 plays")).toBeInTheDocument();
    expect(details.getByText("Drive")).toBeInTheDocument();
    expect(details.getByText(/BUF 7 at NE 3, Q2/)).toBeInTheDocument();
  });

  it("shows a called bet's stats as its Result, frozen when it was called", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue({
      gameId: liveGame.id,
      league: "NFL",
      status: "LIVE",
      period: 4,
      clock: "Q4 2:10",
      away: { abbreviation: "BUF", score: 24 },
      home: { abbreviation: "NE", score: 21 },
      closed: true,
      suggestedLine: null,
      state: null,
      rows: [
        {
          label: "Drake Maye passing yards",
          detail: "NE QB",
          proposed: 112,
          locked: 140,
          current: 251,
          target: 250.5,
          targetLabel: "Line",
        },
      ],
    });
    vi.mocked(listTableBets).mockResolvedValue([
      {
        // The header follows the server's closed flag (set once the bet is called).
        ...locked,
        modeId: "player_props",
        gameId: liveGame.id,
        question: "Who wins?",
        choices: ["Over", "Under"],
        picks: [{ userId: user.id, choice: "Over" }],
      },
    ]);
    const ticket = await openTicket("PENDING");
    fireEvent.click(ticket.getByRole("button", { name: /Details/ }));
    const details = within(await screen.findByRole("dialog", { name: "Who wins?" }));
    expect(await details.findByRole("heading", { name: /^Result/ })).toBeInTheDocument();
    expect(details.queryByText("Live stats")).not.toBeInTheDocument();
    expect(details.getByLabelText("Result: 251")).toBeInTheDocument();
    expect(details.getByText(/BUF 24 at NE 21, called at Q4 2:10/)).toBeInTheDocument();
  });

  it("shows a pending sports bet's progress on the ticket itself", async () => {
    vi.mocked(getBetLiveStats).mockResolvedValue({
      gameId: liveGame.id,
      league: "NFL",
      status: "LIVE",
      period: 3,
      clock: "Q3 5:12",
      away: { abbreviation: "BUF", score: 17 },
      home: { abbreviation: "NE", score: 21 },
      closed: false,
      suggestedLine: null,
      state: null,
      rows: [
        {
          label: "Drake Maye passing yards",
          detail: "NE QB",
          proposed: 112,
          locked: 140,
          current: 212,
          target: 250.5,
          targetLabel: "Line",
        },
      ],
    });
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...locked,
        modeId: "player_props",
        gameId: liveGame.id,
        question: "Who wins?",
        choices: ["Over", "Under"],
        picks: [{ userId: user.id, choice: "Over" }],
      },
    ]);
    const ticket = await openTicket("PENDING");
    const now = within(await ticket.findByRole("region", { name: "Right now" }));
    expect(now.getByText("Drake Maye passing yards:")).toBeInTheDocument();
    expect(now.getByRole("meter", { name: "Drake Maye passing yards" })).toHaveAttribute(
      "aria-valuenow",
      "212",
    );
    expect(now.getByText("Line 250.5")).toBeInTheDocument();
  });

  it("lets a host override a locked sports bet; it waits on the game otherwise", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(new Response(null, { status: 204 }));
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...locked,
        modeId: "totals",
        gameId: liveGame.id,
        question: "Who wins?",
        choices: ["Over", "Under"],
        picks: [{ userId: user.id, choice: "Over" }],
        viewerCanOverride: true,
        viewerCanJoin: false,
        viewerCanRematch: false,
        viewerCanVote: false,
      },
    ]);
    const ticket = await openTicket("PENDING");
    expect(ticket.getByText("Locked")).toBeInTheDocument();
    expect(ticket.getByText("NYK 77 at BOS 80, Q3 5:12")).toBeInTheDocument();
    fireEvent.keyDown(ticket.getByRole("button", { name: "Override" }), { key: "Enter" });
    fireEvent.click(await screen.findByRole("menuitem", { name: "Wash it" }));
    fireEvent.click(await screen.findByRole("button", { name: "Confirm" }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/bets/${bet.id}/override`,
        "POST",
        expect.any(String),
        { winningChoice: null },
      ),
    );
  });

  it("sends a 4fun bet when the wager slider is at 0", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(new Response(JSON.stringify(bet)));
    renderApp();
    await startU2Pick("For fun?");
    expect(screen.queryByRole("switch", { name: "4fun bet" })).not.toBeInTheDocument();
    const slider = screen.getByRole("slider", { name: "Wager in points" });
    fireEvent.keyDown(slider, { key: "Home" });
    expect(screen.getByText("(4fun)")).toBeInTheDocument();
    await previewOnceChecked();
    fireEvent.click(await screen.findByRole("button", { name: /Send 4fun/ }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/tables/${table.id}/bets`,
        "POST",
        expect.any(String),
        expect.objectContaining({ wagerCents: 0 }),
      ),
    );
  });

  it("picks after confirming and clears by tapping the pick again, keeping others private", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(new Response(null, { status: 204 }));
    const ticket = await openTicket();
    expect(ticket.queryByText(/stay private/)).not.toBeInTheDocument();
    fireEvent.click(ticket.getByRole("button", { name: "No" }));
    expect(await screen.findByText("Pick No?")).toBeInTheDocument();
    // What the server says once the pick is in.
    vi.mocked(listTableBets).mockResolvedValue([
      { ...bet, myPick: "No", myParticipation: "picked", pickCount: 2 },
    ]);
    fireEvent.click(screen.getByRole("button", { name: "Confirm" }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/bets/${bet.id}/pick`,
        "PUT",
        expect.any(String),
        { choice: "No" },
      ),
    );
    expect(await ticket.findByRole("button", { name: "No", pressed: true })).toBeInTheDocument();
    expect(ticket.queryByText(/^\d+%$/)).not.toBeInTheDocument();
    fireEvent.click(ticket.getByRole("button", { name: "No", pressed: true }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/bets/${bet.id}/pick`,
        "DELETE",
        expect.any(String),
        undefined,
      ),
    );
  });

  it("lets you leave by tapping your pick in the exit window, and nothing else", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(new Response(null, { status: 204 }));
    const now = Date.now();
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...bet,
        myPick: "No",
        myParticipation: "picked",
        locksAt: new Date(now - 2000).toISOString(),
        leaveUntil: new Date(now + 8000).toISOString(),
      },
    ]);
    const ticket = await openTicket();
    expect(
      ticket.getByText("Picks are closed. Tap your pick to leave the bet."),
    ).toBeInTheDocument();
    expect(ticket.getByRole("timer", { name: "Time left to leave the bet" })).toBeInTheDocument();
    for (const other of bet.choices.filter((choice) => choice !== "No")) {
      expect(ticket.getByRole("button", { name: other })).toBeDisabled();
    }
    fireEvent.click(ticket.getByRole("button", { name: "No", pressed: true }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/bets/${bet.id}/pick`,
        "DELETE",
        expect.any(String),
        undefined,
      ),
    );
  });

  it("preserves an uncertain proposal and retries the same key after remount", async () => {
    vi.mocked(mutationRequest)
      .mockRejectedValueOnce(new TypeError("disconnected"))
      .mockResolvedValueOnce(new Response(JSON.stringify(bet)));
    const first = renderApp();
    await startU2Pick("Who wins?");
    await previewOnceChecked();
    fireEvent.click(await screen.findByRole("button", { name: /Send/ }));
    expect(await screen.findByText(/outcome is unknown/)).toBeInTheDocument();
    const key = vi.mocked(mutationRequest).mock.calls[0]?.[2];
    first.unmount();
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "Retry same action" }));
    await waitFor(() => expect(mutationRequest).toHaveBeenCalledTimes(2));
    expect(vi.mocked(mutationRequest).mock.calls[1]?.[2]).toBe(key);
    // Success is silent; the action is done once its saved retry is cleared.
    await waitFor(() => expect(localStorage.getItem(`p2picks:bet-action:${user.id}`)).toBeNull());
  });

  it("disables proposing and picking when betting permission is revoked", async () => {
    const revoked = {
      ...table,
      disabledPermissions: { [user.id]: ["bets" as const] },
      betting: betting({ pick: "The host turned off betting for you at this table." }),
    };
    vi.mocked(getTable).mockResolvedValue(revoked);
    vi.mocked(listTables).mockResolvedValue([summaryOf(revoked, user.id)]);
    // The server says so: no join for you here.
    vi.mocked(listTableBets).mockResolvedValue([{ ...bet, viewerCanJoin: false }]);
    const page = renderApp();
    expect(await screen.findByRole("button", { name: "New Bet" })).toBeDisabled();
    page.unmount();
    const ticket = await openTicket();
    expect(ticket.getByRole("button", { name: "Yes" })).toBeDisabled();
    expect(ticket.getByText(/The host turned off betting for you/)).toBeInTheDocument();
    expect(mutationRequest).not.toHaveBeenCalled();
  });

  it("lets an eligible member call the result or wash a locked bet", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(new Response(null, { status: 204 }));
    vi.mocked(listTableBets).mockResolvedValue([{ ...locked, viewerCanCall: true }]);
    const ticket = await openTicket("PENDING");
    expect(ticket.getByText("1 in")).toBeInTheDocument();
    expect(ticket.getByRole("button", { name: /Yes/ })).toBeDisabled();
    await callIt("Yes");
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/bets/${bet.id}/settle`,
        "POST",
        expect.any(String),
        { winningChoice: "Yes" },
      ),
    );
    // Success is silent; the action is done once its saved retry is cleared.
    await waitFor(() => expect(localStorage.getItem(`p2picks:bet-action:${user.id}`)).toBeNull());
    await callIt("None of these (wash)");
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenLastCalledWith(
        `/bets/${bet.id}/settle`,
        "POST",
        expect.any(String),
        { winningChoice: null },
      ),
    );
  });

  it("says who calls the result when the viewer cannot", async () => {
    vi.mocked(listTableBets).mockResolvedValue([{ ...locked, settledBy: "hosts" }]);
    vi.mocked(getTable).mockResolvedValue({ ...table, hostId: table.id });
    const ticket = await openTicket("PENDING");
    expect(ticket.getByText(/Waiting on/)).toHaveTextContent("Waiting on the host");
    expect(screen.queryByRole("button", { name: "Call it" })).not.toBeInTheDocument();
  });

  it("shows what comes back if your pick wins once it locks, in place of the pot", async () => {
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...locked,
        myPick: "Yes",
        myParticipation: "picked",
        potCents: 300,
        viewerIfWin: { upCents: 150 },
      },
    ]);
    const ticket = await openTicket("PENDING");
    // Your 1.00 back plus your 1.50 share, once on the ticket.
    expect(ticket.getAllByText("If you win")).toHaveLength(1);
    expect(ticket.getByText("If you win").nextElementSibling).toHaveTextContent("+2.50");
    expect(ticket.queryByText("Pot")).not.toBeInTheDocument();
  });

  it("shows how many are in when you have nothing riding on a locked bet", async () => {
    vi.mocked(listTableBets).mockResolvedValue([{ ...locked, potCents: 100 }]);
    const ticket = await openTicket("PENDING");
    expect(ticket.getByText("Participants")).toBeInTheDocument();
    expect(ticket.queryByText("If you win")).not.toBeInTheDocument();
  });

  it("shows your result on a resolved ticket", async () => {
    route.pathname = "/tickets";
    const resolved = {
      ...locked,
      status: "SETTLED" as const,
      winningChoice: "Yes",
      myPick: "Yes",
      myParticipation: "picked" as const,
      deltasCents: { [user.id]: 150 },
    };
    vi.mocked(listMyBets).mockImplementation(async ({ status }) => ({
      items: status === "SETTLED" ? [resolved] : [],
      nextCursor: null,
    }));
    renderApp();
    // Tickets opens on Active.
    fireEvent.click(await screen.findByRole("tab", { name: "Resolved" }));
    expect(await screen.findByText("You won")).toBeInTheDocument();
    expect(screen.getByText("+1.50 pts")).toBeInTheDocument();
  });

  it("holds your seat at an open bet you haven't picked; you join by picking a side, not a Join button", async () => {
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    expect(await felt.findByRole("button", { name: "Your profile" })).toBeInTheDocument();
    expect(await felt.findByRole("group", { name: "Pick a side" })).toBeInTheDocument();
    expect(felt.queryByRole("button", { name: /^Join bet/ })).not.toBeInTheDocument();
  });

  it("brings the bet a ticket's table name links to (?bet=) to the felt, not the newest", async () => {
    const older: Bet = {
      ...bet,
      id: "123e4567-e89b-42d3-a456-426614174003",
      question: "Older one?",
      createdAt: new Date(Date.now() - 5 * 60_000).toISOString(),
    };
    vi.mocked(listTableBets).mockResolvedValue([bet, older]);
    route.search = { bet: older.id };
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    expect(await felt.findByRole("heading", { name: "Older one?" })).toBeInTheDocument();
  });

  it("picks a side right on the felt: it asks to confirm, without opening the ticket", async () => {
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    const sides = within(await felt.findByRole("group", { name: "Pick a side" }));
    fireEvent.click(sides.getByRole("button", { name: "No" }));
    const confirm = await screen.findByRole("alertdialog");
    expect(confirm).toHaveTextContent("No");
    expect(within(confirm).getByRole("button", { name: /Confirm/ })).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("lights your side the moment you confirm; the server's refusal puts it back", async () => {
    let refuse: (error: unknown) => void = () => {};
    vi.mocked(mutationRequest).mockReturnValue(
      new Promise<Response>((_, reject) => {
        refuse = reject;
      }),
    );
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    const sides = within(await felt.findByRole("group", { name: "Pick a side" }));
    fireEvent.click(sides.getByRole("button", { name: "No" }));
    fireEvent.click(
      within(await screen.findByRole("alertdialog")).getByRole("button", { name: /Confirm/ }),
    );
    // Before the server answers.
    expect(await sides.findByRole("button", { name: "No", pressed: true })).toBeInTheDocument();
    await act(async () =>
      refuse(new BackendError("Refused", 409, "conflict", "Picks are locked for this bet.")),
    );
    expect(await screen.findByText("Picks are locked for this bet.")).toBeInTheDocument();
    expect(sides.getByRole("button", { name: "No", pressed: false })).toBeInTheDocument();
  });

  it("clears your side with a second tap on the felt, without asking", async () => {
    vi.mocked(listTableBets).mockResolvedValue([
      { ...bet, myPick: "Yes", myParticipation: "picked", pickCount: 1 },
    ]);
    vi.mocked(mutationRequest).mockResolvedValue(new Response(null, { status: 204 }));
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    const sides = within(await felt.findByRole("group", { name: "Pick a side" }));
    fireEvent.click(sides.getByRole("button", { name: "Yes", pressed: true }));
    expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
    expect(sides.getByRole("button", { name: "Yes", pressed: false })).toBeInTheDocument();
    await waitFor(() =>
      expect(vi.mocked(mutationRequest)).toHaveBeenCalledWith(
        `/bets/${bet.id}/pick`,
        "DELETE",
        expect.any(String),
        undefined,
      ),
    );
  });

  it("offers no Join once picks lock", async () => {
    vi.mocked(listTableBets).mockResolvedValue([{ ...locked, participantIds: [table.id] }]);
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    await felt.findByRole("heading", { name: "Who wins?" });
    expect(felt.getByRole("button", { name: "Open ticket: Who wins?" })).toBeInTheDocument();
  });

  it("keeps the sides on the felt once picks lock, with the split and your side", async () => {
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...locked,
        myPick: "Yes",
        myParticipation: "picked",
        pickCount: 3,
        picks: [
          { userId: user.id, choice: "Yes" },
          { userId: "123e4567-e89b-42d3-a456-426614174101", choice: "No" },
          { userId: "123e4567-e89b-42d3-a456-426614174102", choice: "No" },
        ],
      },
    ]);
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    const sides = within(await felt.findByRole("list", { name: "Sides" }));
    expect(sides.getByRole("listitem", { name: "Yes, 1 pick, your side" })).toBeInTheDocument();
    expect(sides.getByRole("listitem", { name: "No, 2 picks" })).toBeInTheDocument();
    expect(felt.queryByRole("group", { name: "Pick a side" })).not.toBeInTheDocument();
  });

  it("lights the winning side on the felt once it's called", async () => {
    vi.mocked(listTableBets).mockResolvedValue([
      {
        ...locked,
        status: "SETTLED",
        winningChoice: "No",
        closedAt: new Date().toISOString(),
        myPick: "Yes",
        myParticipation: "picked",
        picks: [
          { userId: user.id, choice: "Yes" },
          { userId: "123e4567-e89b-42d3-a456-426614174101", choice: "No" },
        ],
      },
    ]);
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    const sides = within(await felt.findByRole("list", { name: "Sides" }));
    expect(sides.getByRole("listitem", { name: "No, 1 pick, won" })).toBeInTheDocument();
    expect(sides.getByRole("listitem", { name: "Yes, 1 pick, your side" })).toHaveClass(
      "opacity-60",
    );
  });

  it("offers no Join when a host turned betting off for you", async () => {
    vi.mocked(getTable).mockResolvedValue({
      ...table,
      disabledPermissions: { [user.id]: ["bets"] },
      betting: betting({ pick: "The host turned off betting for you at this table." }),
    });
    // The server says so: no join for you here.
    vi.mocked(listTableBets).mockResolvedValue([{ ...bet, viewerCanJoin: false }]);
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    await felt.findByRole("heading", { name: "Who wins?" });
    expect(felt.getByRole("button", { name: "Open ticket: Who wins?" })).toBeInTheDocument();
    expect(felt.queryByRole("group", { name: "Pick a side" })).not.toBeInTheDocument();
  });

  it("opens the felt's ticket on Tickets, at its tab and filtered to the table", async () => {
    renderApp();
    const felt = within(await screen.findByRole("region", { name: "Table" }));
    fireEvent.click(await felt.findByRole("button", { name: "Open ticket: Who wins?" }));
    await waitFor(() =>
      expect(navigate).toHaveBeenCalledWith({
        to: "/tickets",
        search: { table: table.id, bet: bet.id, status: "ACTIVE" },
      }),
    );
  });

  it("links a ticket's table name to its bet on the table's felt", async () => {
    const ticket = await openTicket();
    const link = ticket.getByRole("link", { name: /Test table/ });
    expect(link).toHaveAttribute("data-to", "/tables/$tableId");
    expect(JSON.parse(link.getAttribute("data-search")!)).toEqual({ bet: bet.id });
  });

  it("opens Tickets on the linked ticket's tab and scrolls to it", async () => {
    const scrolled = vi.fn();
    Element.prototype.scrollIntoView = scrolled;
    route.pathname = "/tickets";
    const resolved = { ...locked, status: "SETTLED" as const, winningChoice: "Yes" };
    route.search = { table: table.id, bet: resolved.id, status: "SETTLED" };
    vi.mocked(listMyBets).mockImplementation(async ({ status }) => ({
      items: status === "SETTLED" ? [resolved] : [],
      nextCursor: null,
    }));
    renderApp();
    expect(
      await screen.findByRole("tab", { name: "Resolved", selected: true }),
    ).toBeInTheDocument();
    await waitFor(() => expect(scrolled).toHaveBeenCalled());
    expect(scrolled.mock.contexts[0]).toHaveAttribute("data-ticket-id", resolved.id);
  });

  it("opens a ticket linked without its status (from chat) on the tab the server says", async () => {
    route.pathname = "/tickets";
    const resolved = { ...locked, status: "SETTLED" as const, winningChoice: "Yes" };
    route.search = { table: table.id, bet: resolved.id };
    vi.mocked(getBet).mockResolvedValue(resolved);
    vi.mocked(listMyBets).mockImplementation(async ({ status }) => ({
      items: status === "SETTLED" ? [resolved] : [],
      nextCursor: null,
    }));
    renderApp();
    expect(
      await screen.findByRole("tab", { name: "Resolved", selected: true }),
    ).toBeInTheDocument();
  });

  it("searches the open tab on the server, a page at a time", async () => {
    route.pathname = "/tickets";
    vi.mocked(listMyBets).mockImplementation(async ({ status, q }) => ({
      items: status === "ACTIVE" && !q ? [bet] : [],
      nextCursor: null,
    }));
    renderApp();
    expect(await screen.findByRole("heading", { name: "Who wins?" })).toBeInTheDocument();
    fireEvent.change(screen.getByRole("searchbox", { name: "Search tickets" }), {
      target: { value: "  lebron " },
    });
    expect(await screen.findByText("No tickets match.")).toBeInTheDocument();
    expect(listMyBets).toHaveBeenCalledWith(
      expect.objectContaining({ status: "ACTIVE", q: "lebron" }),
      expect.anything(),
    );
  });

  it("lets a host settle the table", async () => {
    vi.mocked(mutationRequest).mockResolvedValue(new Response("{}", { status: 201 }));
    vi.mocked(listTableBets).mockResolvedValue([
      { ...locked, status: "SETTLED", winningChoice: "Yes" },
      { ...locked, id: "123e4567-e89b-42d3-a456-426614174003", status: "WASHED" },
    ]);
    renderApp();
    await openTab("Host");
    // On once the server says there's something to settle.
    const settle = await screen.findByRole("button", { name: "Settle table" });
    await waitFor(() => expect(settle).toBeEnabled());
    fireEvent.click(settle);
    const dialog = await screen.findByRole("alertdialog");
    fireEvent.click(within(dialog).getByRole("button", { name: "Settle table" }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/tables/${table.id}/settle-points`,
        "POST",
        expect.any(String),
      ),
    );
  });

  it("keeps Settle table off with the server's reason when nothing has moved", async () => {
    const note =
      "No points have moved since the last settle, so settle once a bet with points ends.";
    vi.mocked(listSettles).mockResolvedValue({
      items: [],
      nextCursor: null,
      viewerCanSettle: false,
      settleNote: note,
    });
    renderApp();
    await openTab("Host");
    expect(await screen.findByText(note)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Settle table" })).toBeDisabled();
  });

  it("opens a past settle over the page: its standings, then its tickets, and back", async () => {
    vi.mocked(listSettles).mockResolvedValue({
      items: [
        {
          id: "123e4567-e89b-42d3-a456-426614174201",
          hostId: user.id,
          createdAt: "2026-12-22T20:00:00Z",
          standings: [{ userId: user.id, netCents: 250n, topUpsCents: 0n }],
        },
      ],
      nextCursor: null,
      viewerCanSettle: false,
      settleNote: null,
    });
    vi.mocked(listSettleTickets).mockResolvedValue({
      items: [
        {
          betId: locked.id,
          mode: "u2pick",
          question: "Who brings the snacks?",
          status: "SETTLED",
          winningChoice: "Yes",
          recordedAt: "2026-12-22T19:00:00Z",
          results: [{ userId: user.id, deltaCents: 250n }],
        },
      ],
      nextCursor: null,
    });
    renderApp();
    await openTab("Host");
    fireEvent.click(await screen.findByRole("button", { name: /1 player/ }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Table settled")).toBeInTheDocument();
    expect(await within(dialog).findByText("Who brings the snacks?")).toBeInTheDocument();
    expect(listSettleTickets).toHaveBeenCalledWith(
      table.id,
      "123e4567-e89b-42d3-a456-426614174201",
      null,
      expect.anything(),
    );
    fireEvent.click(within(dialog).getByRole("button", { name: "Back" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });

  it("hides Settle table from members who are not hosts", async () => {
    vi.mocked(getTable).mockResolvedValue({ ...table, hostId: table.id });
    vi.mocked(listTableBets).mockResolvedValue([{ ...locked, status: "SETTLED" }]);
    renderApp();
    await openTab("About");
    expect(await screen.findByText("Host settings")).toBeInTheDocument();
    expect(screen.queryByRole("tab", { name: "Host" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Settle table" })).not.toBeInTheDocument();
  });

  it("blocks new actions while another tab has an uncertain one", async () => {
    const ticket = await openTicket();
    expect(ticket.getByRole("button", { name: "Yes" })).toBeEnabled();
    const storageKey = `p2picks:bet-action:${user.id}`;
    const saved = JSON.stringify({
      intent: { kind: "pick", tableId: table.id, betId: bet.id, choice: "Yes" },
      key: "123e4567-e89b-42d3-a456-426614174009",
      createdAt: Date.now(),
    });
    localStorage.setItem(storageKey, saved);
    act(() => {
      window.dispatchEvent(new StorageEvent("storage", { key: storageKey, newValue: saved }));
    });
    expect(
      await screen.findByRole("button", { name: "Retry same action", hidden: true }),
    ).toBeInTheDocument();
    expect(ticket.getByRole("button", { name: "Yes" })).toBeDisabled();
    localStorage.removeItem(storageKey);
    act(() => {
      window.dispatchEvent(new StorageEvent("storage", { key: storageKey, newValue: null }));
    });
    await waitFor(() => expect(ticket.getByRole("button", { name: "Yes" })).toBeEnabled());
  });
});

describe("Suggested bets", () => {
  const suggestion = {
    suggestionId: "123e4567-e89b-42d3-a456-426614174777",
    position: 1,
    modeId: "totals" as const,
    league: "NBA" as const,
    gameId: liveGame.id,
    config: { line: 224.5 },
    rules: null,
    includesOvertime: true,
    question: "NYK @ BOS: over or under 224.5 points?",
    choices: ["Over", "Under"],
    wagerCents: 300,
    windowSec: 120,
  };

  it("opens on For you, and a ticket's arrow opens its Preview, sent from there linked to it", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue({
      canSend: true,
      items: [suggestion],
      more: false,
      note: "That's every suggestion for now. Type a bet, or write your own in U2Pick.",
      filters: { leagues: [{ id: "NBA", label: "NBA" }], games: [], modes: [] },
    });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "totals", gameId: liveGame.id })),
    );
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "For you" })).toHaveAttribute("aria-selected", "true");
    expect(screen.queryByRole("button", { name: /^U2Pick/ })).not.toBeInTheDocument();
    expect(nextSuggestedBets).toHaveBeenCalledWith(table.id, expect.any(String), {});
    // A suggestion's choices can't be picked: it isn't a bet yet.
    for (const choice of suggestion.choices)
      expect(screen.getByRole("button", { name: choice })).toBeDisabled();

    fireEvent.click(screen.getByRole("button", { name: "Preview bet" }));
    // Nothing goes out until it's sent from Preview.
    expect(mutationRequest).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole("button", { name: /Send 3.00 pts/ }, DRAFT_WAIT));
    await waitFor(() => expect(mutationRequest).toHaveBeenCalledOnce());
    expect(mutationRequest).toHaveBeenCalledWith(
      `/tables/${table.id}/bets`,
      "POST",
      expect.any(String),
      expect.objectContaining({
        modeId: "totals",
        gameId: liveGame.id,
        wagerCents: 300,
        durationSec: 120,
        suggestionId: suggestion.suggestionId,
        config: { line: 224.5 },
      }),
    );
  }, 15_000);

  it("edits a suggested bet on its setup and sends it linked to the suggestion", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue({ ...noSuggestions, items: [suggestion] });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "totals", gameId: liveGame.id })),
    );
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Edit bet" }));
    // Its mode's setup, filled in from the ticket: the line, the wager on its chip.
    expect(await screen.findByText("Totals", { selector: "h2" })).toBeInTheDocument();
    await waitFor(
      () => expect(screen.getByLabelText("Total points line")).toHaveTextContent(/^224.5/),
      DRAFT_WAIT,
    );
    fireEvent.click(screen.getByRole("button", { name: "Increase Total points line" }));
    await previewOnceChecked();
    fireEvent.click(screen.getByRole("button", { name: /Send 3.00 pts/ }));
    await waitFor(() => expect(mutationRequest).toHaveBeenCalledOnce());
    expect(mutationRequest).toHaveBeenCalledWith(
      `/tables/${table.id}/bets`,
      "POST",
      expect.any(String),
      expect.objectContaining({
        modeId: "totals",
        gameId: liveGame.id,
        wagerCents: 300,
        suggestionId: suggestion.suggestionId,
        config: { line: 225 },
      }),
    );
  }, 15_000);

  it("comes back to For you from an edited bet's setup, and another mode drops the link", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue({ ...noSuggestions, items: [suggestion] });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "totals", gameId: liveGame.id })),
    );
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Edit bet" }));
    fireEvent.click(await screen.findByRole("button", { name: "Back to For you" }));
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "For you" })).toHaveAttribute("aria-selected", "true");
    // Set up afresh from the mode list (U2Pick, then back): no suggestion goes with it.
    fireEvent.click(screen.getByRole("tab", { name: "U2Pick" }));
    fireEvent.click(await screen.findByRole("button", { name: "Back to modes" }));
    const totals = await screen.findByRole("button", { name: /Totals/ });
    await waitFor(() => expect(totals).toBeEnabled());
    fireEvent.click(totals);
    await previewOnceChecked();
    fireEvent.click(screen.getByRole("button", { name: /Send/ }));
    await waitFor(() => expect(mutationRequest).toHaveBeenCalledOnce());
    expect(vi.mocked(mutationRequest).mock.calls[0]![3]).not.toHaveProperty("suggestionId");
  }, 15_000);

  it("isn't offered where the player can't propose", async () => {
    vi.mocked(nextSuggestedBets).mockResolvedValue({ ...noSuggestions, canSend: false });
    renderApp();
    await openPropose();
    expect(screen.queryByRole("tab", { name: "For you" })).not.toBeInTheDocument();
  });

  /** The Propose sheet's tabs, in order. */
  const startTabs = () =>
    within(screen.getByRole("tablist", { name: "How to start a bet" }))
      .getAllByRole("tab")
      .map((tab) => tab.textContent);

  it("keeps For you, Type a bet and U2Pick in tabs, opening on For you with the card games pinned", async () => {
    vi.mocked(getBetBox).mockResolvedValue({ available: true, maxChars: 1000, tips: ["Name it."] });
    vi.mocked(nextSuggestedBets).mockResolvedValue({ ...noSuggestions, items: [suggestion] });
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();
    expect(startTabs()).toEqual(["For you", "Type a bet", "U2Pick"]);
    expect(screen.getByRole("tab", { name: "For you" })).toHaveAttribute("aria-selected", "true");
    expect(screen.getAllByText("Deal a game")).toHaveLength(2);
    expect(screen.queryByLabelText("Type a bet")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("tab", { name: "Type a bet" }));
    expect(await screen.findByLabelText("Type a bet")).toBeInTheDocument();
    expect(screen.queryByText(suggestion.question)).not.toBeInTheDocument();
    // U2Pick opens its setup; back from it is every mode, under the tabs.
    fireEvent.click(screen.getByRole("tab", { name: "U2Pick" }));
    expect(await screen.findByLabelText("Bet question")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Back to modes" }));
    expect(await screen.findByRole("button", { name: /^U2Pick/ })).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "U2Pick" })).toHaveAttribute("aria-selected", "true");
    expect(screen.queryByLabelText("Type a bet")).not.toBeInTheDocument();
  });

  it("explains the open tab from the (i) beside Propose a bet, with the typing tips on Type a bet", async () => {
    vi.mocked(getBetBox).mockResolvedValue({ available: true, maxChars: 1000, tips: ["Name it."] });
    vi.mocked(nextSuggestedBets).mockResolvedValue({ ...noSuggestions, items: [suggestion] });
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "About For you" }));
    expect(await screen.findByText(/^Bets picked for this table/)).toBeInTheDocument();
    expect(screen.queryByText(suggestion.question)).not.toBeInTheDocument();
    expect(screen.queryByRole("tablist", { name: "How to start a bet" })).not.toBeInTheDocument();
    expect(screen.queryByText("Name it.")).not.toBeInTheDocument();
    // The header's arrow and the footer's button both go back to the tab.
    const backs = screen.getAllByRole("button", { name: "Back" });
    expect(backs).toHaveLength(2);
    fireEvent.click(backs[0] as HTMLElement);
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();

    fireEvent.click(screen.getByRole("tab", { name: "Type a bet" }));
    fireEvent.click(screen.getByRole("button", { name: "About Type a bet" }));
    expect(await screen.findByText("Name it.")).toBeInTheDocument();
    expect(screen.getByText(/^Describe a bet in your own words/)).toBeInTheDocument();
    fireEvent.click(screen.getAllByRole("button", { name: "Back" })[1] as HTMLElement);
    expect(await screen.findByLabelText("Type a bet")).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "Type a bet" })).toHaveAttribute(
      "aria-selected",
      "true",
    );
  });

  it("keeps League, Game and Mode the same in For you and Type a bet", async () => {
    vi.mocked(getBetBox).mockResolvedValue({ available: true, maxChars: 1000, tips: ["Name it."] });
    vi.mocked(nextSuggestedBets).mockResolvedValue({
      ...noSuggestions,
      items: [suggestion],
      filters: {
        leagues: [{ id: "NBA", label: "NBA" }],
        games: [],
        modes: [{ id: "totals", label: "Totals" }],
      },
    });
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    expect(await screen.findByText(suggestion.question)).toBeInTheDocument();
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Suggested league" }), { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: "NBA" }));
    await waitFor(() =>
      expect(nextSuggestedBets).toHaveBeenLastCalledWith(table.id, expect.any(String), {
        league: "NBA",
      }),
    );

    // Set in For you, shown in Type a bet; a mode chosen there (one For you doesn't list) comes back by name.
    fireEvent.click(screen.getByRole("tab", { name: "Type a bet" }));
    expect(await screen.findByRole("combobox", { name: "League" })).toHaveTextContent("NBA");
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Mode" }), { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: "Spreads" }));
    fireEvent.click(screen.getByRole("tab", { name: "For you" }));
    expect(await screen.findByRole("combobox", { name: "Suggested mode" })).toHaveTextContent(
      "Spreads",
    );
    expect(screen.getByRole("combobox", { name: "Suggested league" })).toHaveTextContent("NBA");
    await waitFor(() =>
      expect(nextSuggestedBets).toHaveBeenLastCalledWith(table.id, expect.any(String), {
        league: "NBA",
        mode: "spreads",
      }),
    );
  });

  it("moves on to Type a bet when the table has no suggestions, or to U2Pick without typing", async () => {
    vi.mocked(getBetBox).mockResolvedValue({ available: true, maxChars: 1000, tips: ["Name it."] });
    const { unmount } = renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    expect(await screen.findByLabelText("Type a bet")).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "Type a bet" })).toHaveAttribute(
      "aria-selected",
      "true",
    );
    unmount();

    vi.mocked(getBetBox).mockResolvedValue({ available: false, maxChars: 1000, tips: [] });
    renderApp();
    await openPropose();
    expect(startTabs()).toEqual(["For you", "U2Pick"]);
    expect(screen.getByRole("tab", { name: "U2Pick" })).toHaveAttribute("aria-selected", "true");
  });
});

describe("Typing a bet", () => {
  const entryId = "123e4567-e89b-42d3-a456-426614174099";
  const tips = [
    "Name the team.",
    "Say the points.",
    "Nicknames work.",
    "Anything else.",
    "Read wrong?",
  ];
  /** "Celtics -4.5, 2 points": the server's reading, landing on the preview unless a test says otherwise. */
  const spreads = (over: Partial<BetBoxFill> = {}): BetBoxFill => ({
    mode: "spreads",
    landing: "preview",
    seed: {
      modeId: "spreads",
      gameId: liveGame.id,
      includesOvertime: true,
      config: { line: -4.5 },
      question: null,
      choices: null,
      settledBy: null,
      wagerCents: 200,
      durationSec: 120,
      rules: null,
    },
    needs: [],
    notes: [],
    ...over,
  });
  const totals: BetBoxFill = {
    ...spreads(),
    mode: "totals",
    landing: "setup",
    seed: { ...spreads().seed, modeId: "totals", config: { line: 224.5 } },
  };

  beforeEach(() => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    vi.mocked(listTableBets).mockResolvedValue([bet]);
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    vi.mocked(listTableBalances).mockResolvedValue([]);
    vi.mocked(listStandings).mockResolvedValue({ items: [], nextCursor: null });
    vi.mocked(getChatUnread).mockResolvedValue({ firstUnreadMessageId: null, unreadCount: 0 });
    vi.mocked(getChatWindow).mockResolvedValue({
      items: [],
      previousCursor: null,
      nextCursor: null,
    });
    vi.mocked(getTicker).mockResolvedValue([liveGame]);
    vi.mocked(listLatestMessages).mockResolvedValue([{ tableId: table.id, message: null }]);
    vi.mocked(listInvites).mockResolvedValue([]);
    vi.mocked(getProposalOptions).mockResolvedValue(proposalOptions);
    vi.mocked(getBetBox).mockResolvedValue({ available: true, maxChars: 1000, tips });
    vi.mocked(reportBetBoxStep).mockResolvedValue();
  });

  /** Opens the proposal sheet on its Type a bet tab and sends `text` from the bet box (Enter sends). */
  async function typeBet(text: string) {
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    fireEvent.click(await screen.findByRole("tab", { name: "Type a bet" }));
    const box = await screen.findByLabelText("Type a bet");
    fireEvent.change(box, { target: { value: text } });
    fireEvent.keyDown(box, { key: "Enter" });
  }

  it("lands a typed spread on its preview with the notes as toasts, and reports it sent as is", async () => {
    vi.mocked(readBetBox).mockResolvedValue({
      entryId,
      landing: "preview",
      message: null,
      fill: spreads({ notes: ["Using the suggested line."] }),
      alternative: null,
    });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "spreads", gameId: liveGame.id })),
    );
    renderApp();
    await typeBet("Celtics -4.5, 2 points");
    await waitFor(() =>
      expect(readBetBox).toHaveBeenCalledWith(table.id, "Celtics -4.5, 2 points", {}),
    );
    expect(
      await screen.findByText("Preview", { selector: "h2" }, { timeout: 5000 }),
    ).toBeInTheDocument();
    expect(screen.getByText("BOS -4.5 vs NYK?")).toBeInTheDocument();
    expect(await screen.findByText("Using the suggested line.")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Send 2.00 pts/ }));
    await waitFor(() =>
      expect(mutationRequest).toHaveBeenCalledWith(
        `/tables/${table.id}/bets`,
        "POST",
        expect.any(String),
        {
          modeId: "spreads",
          gameId: liveGame.id,
          config: { line: -4.5 },
          includesOvertime: true,
          wagerCents: 200,
          durationSec: 120,
        },
      ),
    );
    expect(reportBetBoxStep).toHaveBeenCalledExactlyOnceWith(table.id, entryId, "sent");
  }, 15_000);

  it("steers the reading with the dropdowns; a league hides the card games and turns off the game", async () => {
    vi.mocked(readBetBox).mockResolvedValue({
      entryId,
      landing: "refused",
      message: "No bet can be set up here right now.",
      fill: null,
      alternative: null,
    });
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "New Bet" }));
    fireEvent.click(await screen.findByRole("tab", { name: "Type a bet" }));
    const league = await screen.findByRole("combobox", { name: "League" });
    fireEvent.keyDown(league, { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: "NBA" }));
    // The NBA league has its sports modes and U2Pick, and no card games.
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Mode" }), { key: "Enter" });
    expect(screen.queryByRole("option", { name: "Jackblack" })).not.toBeInTheDocument();
    expect(screen.queryByRole("option", { name: "Predict Drive" })).not.toBeInTheDocument();
    expect(screen.getByRole("option", { name: "U2Pick" })).toBeInTheDocument();
    fireEvent.click(await screen.findByRole("option", { name: "Spreads" }));
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Game" }), { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: /NYK @ BOS/ }));
    expect(screen.getByRole("combobox", { name: "Game" })).toHaveTextContent("NYK @ BOS");
    const box = screen.getByLabelText("Type a bet");
    fireEvent.change(box, { target: { value: "Celtics -4.5" } });
    fireEvent.keyDown(box, { key: "Enter" });
    await waitFor(() =>
      expect(readBetBox).toHaveBeenCalledWith(table.id, "Celtics -4.5", {
        league: "NBA",
        mode: "spreads",
        gameId: liveGame.id,
      }),
    );
    // A refusal shows the server's words under the box, which stays on its tab.
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "No bet can be set up here right now.",
    );
    expect(screen.getByRole("tab", { name: "Type a bet" })).toHaveAttribute(
      "aria-selected",
      "true",
    );
    expect(screen.getByLabelText("Type a bet")).toBeInTheDocument();
    // The Card games league leaves only the card games, so Spreads goes back to any.
    fireEvent.keyDown(screen.getByRole("combobox", { name: "League" }), { key: "Enter" });
    expect(screen.getByRole("option", { name: "Custom" })).toBeInTheDocument();
    fireEvent.click(await screen.findByRole("option", { name: "Card games" }));
    expect(screen.getByRole("combobox", { name: "Mode" })).toHaveTextContent("Mode");
    // Card games have no game: the Game dropdown is off and back to any.
    expect(screen.getByRole("combobox", { name: "Game" })).toBeDisabled();
    expect(screen.getByRole("combobox", { name: "Game" })).toHaveTextContent("Game");
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Mode" }), { key: "Enter" });
    expect(screen.queryByRole("option", { name: "U2Pick" })).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole("option", { name: "Jackblack" }));
    // A mode outside the chosen league puts the league back to any.
    fireEvent.keyDown(screen.getByRole("combobox", { name: "League" }), { key: "Enter" });
    fireEvent.click(await screen.findByRole("option", { name: "NFL" }));
    expect(screen.getByRole("combobox", { name: "Mode" })).toHaveTextContent("Mode");
  });

  it("opens a close call on the likelier mode's setup, marks what to check, and switches", async () => {
    vi.mocked(readBetBox).mockResolvedValue({
      entryId,
      landing: "setup",
      message: null,
      fill: spreads({
        landing: "setup",
        seed: { ...spreads().seed, wagerCents: null },
        needs: ["wager"],
        notes: ["Check the options."],
      }),
      alternative: totals,
    });
    vi.mocked(mutationRequest).mockResolvedValue(
      new Response(JSON.stringify({ ...bet, modeId: "totals", gameId: liveGame.id })),
    );
    renderApp();
    await typeBet("Celtics 4.5");
    expect(await screen.findByText("Spreads", { selector: "h2" })).toBeInTheDocument();
    expect(await screen.findByText("Check the options.")).toBeInTheDocument();
    expect(
      screen.getByRole("heading", { name: "Wager (points each) (check this)" }),
    ).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Game" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("tab", { name: "Totals" }));
    expect(await screen.findByText("Totals", { selector: "h2" })).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByLabelText("Total points line")).toHaveTextContent(/^224.5/),
    );
    await previewOnceChecked();
    fireEvent.click(screen.getByRole("button", { name: /Send 2.00 pts/ }));
    await waitFor(() => expect(mutationRequest).toHaveBeenCalledOnce());
    expect(reportBetBoxStep).toHaveBeenCalledExactlyOnceWith(table.id, entryId, "edited");
  }, 15_000);

  it("reports a typed bet the player backs out of, once", async () => {
    vi.mocked(readBetBox).mockResolvedValue({
      entryId,
      landing: "setup",
      message: null,
      fill: spreads({ landing: "setup" }),
      alternative: null,
    });
    renderApp();
    await typeBet("Celtics -4.5");
    expect(await screen.findByText("Spreads", { selector: "h2" })).toBeInTheDocument();
    expect(screen.queryByRole("tab", { name: "Totals" })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Back to Type a bet" }));
    fireEvent.click(await screen.findByRole("button", { name: "Close" }));
    await waitFor(() =>
      expect(reportBetBoxStep).toHaveBeenCalledExactlyOnceWith(table.id, entryId, "backed_out"),
    );
  });

  it("has no box when the server doesn't offer typing", async () => {
    vi.mocked(getBetBox).mockResolvedValue({ available: false, maxChars: 1000, tips: [] });
    renderApp();
    await openPropose();
    expect(await screen.findByRole("button", { name: /^U2Pick/ })).toBeInTheDocument();
    expect(screen.queryByLabelText("Type a bet")).not.toBeInTheDocument();
  });
});

describe("desktop home", () => {
  it("lists tickets live first and marks tables where you picked", async () => {
    vi.spyOn(window, "matchMedia").mockImplementation(
      (query) =>
        ({
          matches: query === LG_UP,
          media: query,
          onchange: null,
          addListener: () => {},
          removeListener: () => {},
          addEventListener: () => {},
          removeEventListener: () => {},
          dispatchEvent: () => false,
        }) as MediaQueryList,
    );
    route.pathname = "/";
    const picked: Bet = { ...bet, pickCount: 1, myPick: "Yes", myParticipation: "picked" };
    const waiting: Bet = {
      ...locked,
      id: "123e4567-e89b-42d3-a456-426614174003",
      question: "Rain?",
    };
    vi.mocked(listMyBets).mockImplementation(async ({ status }) => ({
      items: status === "ACTIVE" ? [picked] : status === "PENDING" ? [waiting] : [],
      nextCursor: null,
    }));
    renderApp();
    // Home shows the score strip (the game page and table pages don't).
    expect(await screen.findByRole("region", { name: "Live games" })).toBeInTheDocument();
    const column = (await screen.findByRole("heading", { name: "Tickets" })).closest("section")!;
    await waitFor(() =>
      expect(
        within(column)
          .getAllByRole("heading", { level: 3 })
          .map((heading) => heading.textContent),
      ).toEqual(["Who wins?", "Rain?"]),
    );
    await waitFor(() =>
      expect(listMyBets).toHaveBeenCalledWith({ status: "WASHED" }, expect.any(AbortSignal)),
    );
    expect(await screen.findByText("In play")).toBeInTheDocument();
    vi.mocked(window.matchMedia).mockRestore();
  });
});
