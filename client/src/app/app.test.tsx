import { testQueryClient } from "@/test/render";
import { summaryOf, betting } from "@/test/api-fixtures";
import { QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./app";
import { BackendError } from "@/lib/api-client";
import { currentUser, signInAs, signOut } from "@/features/auth/api";
import { getProfile } from "@/features/people/api";
import { getTable, listTables, listTableBalances } from "@/features/tables/api";
import { listMyBets, listTableBets, type Bet } from "@/features/bets/api";
import { getRelationships, listInvites, openShareLink } from "@/features/social/api";
import type { Invalidation } from "@/lib/realtime-connection";
import { getChatUnread, getChatWindow } from "@/features/chat/api";
import { getDemo, getDevSports } from "@/features/devdata/api";
import { getConfig } from "@/lib/config-api";
import { testConfig } from "@/test/form-rules";

// Several components may listen to one destination (the table view feed, for one), so keep each component's latest
// listener.
const feeds = vi.hoisted(() => new Map<string, Map<unknown, (event: Invalidation) => void>>());
vi.mock("@/lib/realtime", async () => {
  const { useRef } = await import("react");
  return {
    RealtimeProvider: ({ children }: { children: ReactNode }) => children,
    useRealtimeStatus: () => "live",
    useRealtimeFeed: (destination: string | null, listener: (event: Invalidation) => void) => {
      const owner = useRef({});
      if (!destination) return;
      if (!feeds.has(destination)) feeds.set(destination, new Map());
      feeds.get(destination)!.set(owner.current, listener);
    },
  };
});

function deliver(destination: string, event: Partial<Invalidation>) {
  const listeners = feeds.get(destination);
  if (!listeners?.size) throw new Error(`Nothing listens to ${destination}`);
  for (const listener of listeners.values())
    act(() =>
      listener({
        eventId: "123e4567-e89b-42d3-a456-426614174099",
        schemaVersion: 1,
        occurredAt: "2026-11-13T12:00:00Z",
        type: "tables.changed",
        ...event,
      }),
    );
}

const route = vi.hoisted(() => ({ pathname: "/", search: {} as Record<string, string> }));
const navigate = vi.hoisted(() => vi.fn(() => Promise.resolve()));
vi.mock("@tanstack/react-router", () => ({
  Link: ({ children, to, ...props }: { children: ReactNode; to: string }) => (
    <a href={to} {...props}>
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
// Production with Google sign-in unless a test says otherwise; signing in goes through dev's stand-in.
vi.mock("@/lib/config-api", () => ({ getConfig: vi.fn() }));
vi.mock("@/features/auth/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/auth/api")>()),
  currentUser: vi.fn(),
  signInAs: vi.fn(),
  signOut: vi.fn(),
}));
vi.mock("@/features/tables/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/tables/api")>()),
  listTables: vi.fn(),
  getTable: vi.fn(),
  listTableBalances: vi.fn(),
}));
vi.mock("@/features/bets/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/bets/api")>()),
  listTableBets: vi.fn(),
  listMyBets: vi.fn(),
}));
vi.mock("@/features/people/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/people/api")>()),
  getProfile: vi.fn(),
}));
vi.mock("@/features/chat/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/chat/api")>()),
  getChatUnread: vi.fn(),
  getChatWindow: vi.fn(),
  markRead: vi.fn(),
  listLatestMessages: vi.fn(async () => []),
}));
vi.mock("@/features/social/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/social/api")>()),
  getRelationships: vi.fn(),
  listInvites: vi.fn(),
  searchUsers: vi.fn(),
  setFollow: vi.fn(),
  setBlock: vi.fn(),
  respondToInvite: vi.fn(),
  openShareLink: vi.fn(),
}));
vi.mock("@/features/devdata/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/devdata/api")>()),
  getDemo: vi.fn(),
  getDevSports: vi.fn(),
}));

const user = {
  id: "123e4567-e89b-42d3-a456-426614174000",
  username: "testuser",
  hue: 2,
  role: "PLAYER" as const,
};
const table = {
  id: "123e4567-e89b-42d3-a456-426614174001",
  name: "Test table",
  emoji: "🏟️",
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
  wagerCents: 125,
  forFun: false,
  status: "ACTIVE",
  locksAt: "2026-11-11T12:00:00Z",
  createdAt: "2026-11-11T11:58:00Z",
  resultFinal: false,
  pickCount: 2,
  myPick: "Yes",
  myParticipation: "picked",
  viewerCanCall: false,
  viewerCanOverride: false,
  viewerCanJoin: false,
  viewerCanRematch: false,
  viewerCanVote: false,
  participantIds: [user.id],
};

function renderApp() {
  const client = testQueryClient();
  return render(
    <QueryClientProvider client={client}>
      <App />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  feeds.clear();
  vi.resetAllMocks();
  route.pathname = "/";
  route.search = {};
  vi.mocked(getDemo).mockResolvedValue(null);
  vi.mocked(getConfig).mockResolvedValue(testConfig("prod", true));
  vi.mocked(getDevSports).mockResolvedValue(null);
  vi.mocked(listTableBets).mockResolvedValue([]);
  vi.mocked(listMyBets).mockResolvedValue({ items: [], nextCursor: null });
  vi.mocked(getRelationships).mockResolvedValue({
    followingIds: [],
    followerIds: [],
    friendIds: [],
    blockedIds: [],
    openFollowingIds: [],
  });
  vi.mocked(listInvites).mockResolvedValue([]);
  vi.mocked(listTables).mockResolvedValue([]);
  vi.mocked(listTableBalances).mockResolvedValue([]);
  vi.mocked(getChatUnread).mockResolvedValue({ firstUnreadMessageId: null, unreadCount: 0 });
  vi.mocked(getChatWindow).mockResolvedValue({ items: [], previousCursor: null, nextCursor: null });
});

/** Shows a bet's ticket where tickets live, on Tickets at its tab, and returns it. */
async function openTicket(shown: Bet, show: () => unknown = renderApp) {
  route.pathname = "/tickets";
  route.search = { status: shown.status };
  vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
  vi.mocked(listMyBets).mockImplementation(async ({ status }) => ({
    items: status === shown.status ? [shown] : [],
    nextCursor: null,
  }));
  show();
  const ticket = (await screen.findByRole("heading", { name: shown.question })).closest("article");
  return within(ticket as HTMLElement);
}

/** A dev backend with the demo on, whose Continue with Google stand-in signs in as `user`. */
function standIn() {
  vi.mocked(getConfig).mockResolvedValue(testConfig("dev"));
  vi.mocked(getDemo).mockResolvedValue({ users: 4, follows: 0, blocks: 0, tables: 1, bots: null });
  vi.mocked(signInAs).mockResolvedValue(user);
}

/** The sidebar and the phone top bar each have a Sign out button; only one shows at a time. */
const signOutButton = () => screen.getAllByRole("button", { name: /sign out/i })[0]!;

describe("backend app", () => {
  it("signs in, reads tables and invitations, and revokes the session", async () => {
    vi.mocked(currentUser).mockResolvedValue(null);
    standIn();
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    vi.mocked(signOut).mockResolvedValue();
    vi.mocked(listInvites).mockResolvedValue([
      {
        id: "123e4567-e89b-42d3-a456-426614174090",
        tableId: "123e4567-e89b-42d3-a456-426614174091",
        tableName: "Invited table",
        tableEmoji: "🎲",
        fromId: "123e4567-e89b-42d3-a456-426614174092",
        userId: user.id,
        createdAt: "2026-11-13T12:00:00Z",
        memberPreview: [],
        memberCount: 1,
      },
    ]);
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "Continue with Google" }));
    // A narrow screen (tests don't match the sidebar's media query): tables and requests are on Home only.
    expect(await screen.findAllByText("Test table")).toHaveLength(1);
    expect(signInAs).toHaveBeenCalledOnce();
    expect(
      await screen.findByRole("button", { name: "Request to join Invited table" }),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "New table" })).toBeInTheDocument();
    fireEvent.click(signOutButton());
    expect(await screen.findByRole("button", { name: "Continue with Google" })).toBeInTheDocument();
    expect(signOut).toHaveBeenCalledOnce();
  });

  it("offers the friend link beside Sign out, except on a table page", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    vi.mocked(getTable).mockResolvedValue(table);
    const home = renderApp();
    // The sidebar's and the phone top bar's, each just before Sign out.
    const links = await screen.findAllByRole("button", { name: "Copy a friend link" });
    expect(links).toHaveLength(2);
    for (const link of links) expect(link.nextElementSibling).toHaveAccessibleName("Sign out");
    home.unmount();
    route.pathname = `/tables/${table.id}`;
    renderApp();
    await screen.findAllByRole("button", { name: "Sign out" });
    expect(screen.queryByRole("button", { name: "Copy a friend link" })).not.toBeInTheDocument();
  });

  it("greys out Tickets until there's a bet at one of your tables", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    renderApp();
    await waitFor(() =>
      expect(listMyBets).toHaveBeenCalledWith({ limit: 1 }, expect.any(AbortSignal)),
    );
    await waitFor(() =>
      expect(screen.queryByRole("link", { name: /^Tickets$/i })).not.toBeInTheDocument(),
    );
    expect(screen.getAllByText("Tickets")[0]!.closest("[aria-disabled]")).not.toBeNull();
  });

  it("sends a newcomer with no friends, tables or tickets to find friends instead of New table", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    renderApp();
    await waitFor(() =>
      expect(listMyBets).toHaveBeenCalledWith({ limit: 1 }, expect.any(AbortSignal)),
    );
    fireEvent.click(await screen.findByRole("button", { name: "New table" }));
    const dialog = within(await screen.findByRole("dialog"));
    expect(dialog.getByRole("heading", { name: "Add friends first" })).toBeInTheDocument();
    expect(dialog.getByRole("link", { name: "Find friends" })).toHaveAttribute("href", "/friends");
    expect(dialog.queryByLabelText("Table name")).not.toBeInTheDocument();
  });

  it("opens New table as usual once you have a friend", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getRelationships).mockResolvedValue({
      followingIds: ["123e4567-e89b-42d3-a456-426614174004"],
      followerIds: ["123e4567-e89b-42d3-a456-426614174004"],
      friendIds: ["123e4567-e89b-42d3-a456-426614174004"],
      blockedIds: [],
      openFollowingIds: [],
    });
    renderApp();
    await waitFor(() => expect(getRelationships).toHaveBeenCalled());
    fireEvent.click(await screen.findByRole("button", { name: "New table" }));
    expect(await screen.findByLabelText("Table name")).toBeInTheDocument();
  });

  it("links Tickets once there's a bet", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    vi.mocked(listMyBets).mockResolvedValue({ items: [bet], nextCursor: null });
    renderApp();
    expect(await screen.findAllByRole("link", { name: /^Tickets$/i })).not.toHaveLength(0);
  });

  it("starts every sign-in on Home, not the page the last session left open", async () => {
    vi.mocked(currentUser).mockResolvedValue(null);
    standIn();
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    route.pathname = "/tables/123e4567-e89b-42d3-a456-426614174099";
    renderApp();
    fireEvent.click(await screen.findByRole("button", { name: "Continue with Google" }));
    await waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: "/", replace: true }));
  });

  it("keeps a link opened signed out until someone signs in, then shows what it does", async () => {
    const token = "123e4567-e89b-42d3-a456-4266141740aa";
    vi.mocked(currentUser).mockResolvedValue(null);
    standIn();
    vi.mocked(openShareLink).mockResolvedValue({ fromId: user.id, table: null, done: false });
    route.pathname = `/invite/${token}`;
    const first = renderApp();
    await waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: "/", replace: true }));
    first.unmount();
    // Google sends the browser away and back: a new page load, no longer on the link's address.
    route.pathname = "/";
    renderApp();
    expect(await screen.findByText("Sign in to open your link.")).toBeInTheDocument();
    expect(openShareLink).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    const notNow = await screen.findByRole("button", { name: "Not now" });
    // Shown to someone signed in, so it isn't left for the next person on this browser.
    expect(localStorage.getItem("p2picks.opened-link")).toBe("null");
    fireEvent.click(notNow);
    expect(openShareLink).toHaveBeenCalledWith(token, expect.any(AbortSignal));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });

  it("offers the Dev page and the docs on a dev backend, even signed out", async () => {
    vi.mocked(currentUser).mockResolvedValue(null);
    vi.mocked(getConfig).mockResolvedValue(testConfig("dev"));
    vi.mocked(getDemo).mockResolvedValue({
      users: 204,
      follows: 0,
      blocks: 0,
      tables: 18,
      bots: null,
    });
    renderApp();
    expect(await screen.findByRole("link", { name: "Docs (opens in a new tab)" })).toHaveAttribute(
      "href",
      "/docs/",
    );
    expect(screen.getByRole("link", { name: "Dev data" })).toBeInTheDocument();
  });

  it("never reads the dev data off a dev backend (production refuses it with a 401, which would sign you out)", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    vi.mocked(getDemo).mockRejectedValue(new BackendError("unauthorized", 401));
    renderApp();
    expect(await screen.findAllByText("Test table")).not.toHaveLength(0);
    await act(async () => new Promise((done) => setTimeout(done, 50)));
    expect(getDemo).not.toHaveBeenCalled();
    expect(screen.queryByText(/signed out/i)).not.toBeInTheDocument();
  });

  it("opens the Dev page without signing in", async () => {
    vi.mocked(currentUser).mockResolvedValue(null);
    vi.mocked(getConfig).mockResolvedValue(testConfig("dev"));
    vi.mocked(getDemo).mockResolvedValue({
      users: 204,
      follows: 0,
      blocks: 0,
      tables: 18,
      bots: null,
    });
    route.pathname = "/dev";
    renderApp();
    expect(await screen.findByText(/204 people, 18 tables/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Sign in" })).toBeInTheDocument();
  });

  it("signs admins in at /admin the same way as players", async () => {
    vi.mocked(currentUser).mockResolvedValue(null);
    route.pathname = "/admin";
    renderApp();
    expect(await screen.findByRole("button", { name: "Continue with Google" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Password")).not.toBeInTheDocument();
  });

  it("shows the sign-in form without dev icons on a backend without dev data", async () => {
    vi.mocked(currentUser).mockResolvedValue(null);
    route.pathname = "/dev";
    renderApp();
    expect(await screen.findByRole("button", { name: "Continue with Google" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Dev data" })).not.toBeInTheDocument();
  });

  it("loads the requested table independently and reports inaccessible tables", async () => {
    route.pathname = `/tables/${table.id}`;
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    const { rerender } = renderApp();
    expect(await screen.findByText(/Test table/)).toBeInTheDocument();
    expect(getTable).toHaveBeenCalledWith(table.id, expect.any(AbortSignal));
    route.pathname = "/tables/123e4567-e89b-42d3-a456-426614174002";
    vi.mocked(getTable).mockRejectedValue(new BackendError("not found", 404));
    rerender(
      <QueryClientProvider client={testQueryClient()}>
        <App />
      </QueryClientProvider>,
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("isn't here anymore");
  });

  it("surfaces table failures and returns to sign-in when a session expires", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(listTables).mockRejectedValue(
      new BackendError("forbidden", 403, "forbidden", "You can't open this table."),
    );
    const first = renderApp();
    expect(await screen.findByRole("alert")).toHaveTextContent("You can't open this table.");
    first.unmount();
    vi.mocked(listTables).mockRejectedValue(new BackendError("expired", 401));
    renderApp();
    await waitFor(() => expect(screen.getByText(/signed out/i)).toBeInTheDocument());
  });

  it("shows bets as tickets without exposing other active picks", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    const ticket = await openTicket(bet);
    expect(ticket.getByRole("button", { name: "Yes", pressed: true })).toBeInTheDocument();
    expect(ticket.getByText("1.25")).toBeInTheDocument();
    expect(ticket.queryByText(/^\d+%$/)).not.toBeInTheDocument();
    fireEvent.click(ticket.getByRole("button", { name: "Details" }));
    // Who's in is public; which side anyone else picked isn't until lock.
    const details = within(await screen.findByRole("dialog"));
    expect(await details.findByText("1 Joined")).toBeInTheDocument();
    expect(details.getByText("Yes")).toBeInTheDocument();
    expect(getProfile).not.toHaveBeenCalled();
  });

  it("shows locked picks and a resolved outcome's result in Details", async () => {
    const locked: Bet = {
      ...bet,
      status: "SETTLED",
      picks: [
        { userId: user.id, choice: "Yes" },
        { userId: "123e4567-e89b-42d3-a456-426614174004", choice: "No" },
      ],
      participantIds: [user.id, "123e4567-e89b-42d3-a456-426614174004"],
      winningChoice: "Yes",
      deltasCents: { [user.id]: 125, "123e4567-e89b-42d3-a456-426614174004": -125 },
    };
    // Closed bets live on the Tickets page.
    route.pathname = "/tickets";
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(listTables).mockResolvedValue([summaryOf(table, user.id)]);
    vi.mocked(listMyBets).mockImplementation(async ({ status }) => ({
      items: status === "SETTLED" ? [locked] : [],
      nextCursor: null,
    }));
    vi.mocked(getProfile).mockImplementation(async (id) =>
      id.endsWith("004")
        ? { id, displayName: "Deleted user", deleted: true }
        : { id, username: "otherplayer", hue: 3 },
    );
    renderApp();
    // Tickets opens on Active.
    fireEvent.click(await screen.findByRole("tab", { name: "Resolved" }));
    expect(await screen.findByText("You won")).toBeInTheDocument();
    expect(screen.getByText("+1.25 pts")).toBeInTheDocument();
    expect(screen.getAllByText("1 in")).toHaveLength(2);
    expect(listMyBets).toHaveBeenCalledWith({ status: "SETTLED" }, expect.any(AbortSignal));
    fireEvent.click(screen.getByRole("button", { name: "Details" }));
    const dialog = await screen.findByRole("dialog");
    expect(await within(dialog).findByText("Deleted user")).toBeInTheDocument();
    expect(within(dialog).getByText("No")).toBeInTheDocument();
    expect(within(dialog).getByText("-1.25")).toBeInTheDocument();
    expect(within(dialog).queryByText("Points settled")).not.toBeInTheDocument();
    expect(getProfile).toHaveBeenCalledTimes(1);
  });

  it("shows a profile lookup error and retries without hiding the bet", async () => {
    const memberId = "123e4567-e89b-42d3-a456-426614174003";
    const locked: Bet = {
      ...bet,
      status: "PENDING",
      proposerId: memberId,
      picks: [{ userId: memberId, choice: "No" }],
    };
    route.pathname = `/tables/${table.id}`;
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    vi.mocked(listTableBets).mockResolvedValue([locked]);
    let available = false;
    vi.mocked(getProfile).mockImplementation(async () => {
      if (!available) throw new BackendError("not found", 404);
      return { id: memberId, username: "player", hue: 1 };
    });
    const ticket = await openTicket(locked);
    fireEvent.click(ticket.getByRole("button", { name: "Details" }));
    // Details names the person twice (proposer and pick), and each name shows the lookup error.
    const alerts = await screen.findAllByRole("alert");
    for (const alert of alerts) {
      expect(alert).toHaveTextContent(`Profile ${memberId}:`);
      expect(alert).toHaveTextContent("isn't here anymore");
    }
    expect(screen.getByText("Who wins?", { selector: "h3" })).toBeInTheDocument();
    available = true;
    fireEvent.click(screen.getAllByRole("button", { name: "Retry profile" })[0]!);
    const details = screen.getAllByRole("dialog").at(-1)!;
    expect(await within(details).findAllByText("player")).not.toHaveLength(0);
  });

  it("expires the session when a profile lookup returns 401", async () => {
    const locked: Bet = {
      ...bet,
      status: "PENDING",
      proposerId: "123e4567-e89b-42d3-a456-426614174003",
      picks: [{ userId: "123e4567-e89b-42d3-a456-426614174003", choice: "No" }],
    };
    route.pathname = `/tables/${table.id}`;
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    vi.mocked(listTableBets).mockResolvedValue([locked]);
    vi.mocked(getProfile).mockRejectedValue(new BackendError("expired", 401));
    renderApp();
    // The felt's seats look the people up as soon as the table shows.
    expect(await screen.findByText(/signed out/i)).toBeInTheDocument();
  });

  it("clears cached participant profiles on logout", async () => {
    const client = testQueryClient();
    const memberId = "123e4567-e89b-42d3-a456-426614174003";
    const locked: Bet = {
      ...bet,
      status: "PENDING",
      proposerId: memberId,
      picks: [{ userId: memberId, choice: "No" }],
    };
    route.pathname = `/tables/${table.id}`;
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    vi.mocked(listTableBets).mockResolvedValue([locked]);
    vi.mocked(getProfile).mockResolvedValue({ id: memberId, username: "player", hue: 1 });
    vi.mocked(signOut).mockResolvedValue();
    const ticket = await openTicket(locked, () =>
      render(
        <QueryClientProvider client={client}>
          <App />
        </QueryClientProvider>,
      ),
    );
    fireEvent.click(ticket.getByRole("button", { name: "Details" }));
    const profileKey = ["backend-tables", user.id, "profile", memberId];
    await waitFor(() =>
      expect(client.getQueryData(profileKey)).toMatchObject({ username: "player" }),
    );
    fireEvent.keyDown(screen.getByRole("dialog"), { key: "Escape" });
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    fireEvent.click(signOutButton());
    await screen.findByRole("button", { name: "Continue with Google" });
    expect(client.getQueryData(profileKey)).toBeUndefined();
    expect(
      client
        .getQueriesData({ queryKey: ["backend-tables"] })
        .every(([, data]) => data === undefined),
    ).toBe(true);
  });

  it("surfaces bet list errors and supports retry", async () => {
    route.pathname = `/tables/${table.id}`;
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    vi.mocked(listTableBets)
      .mockRejectedValueOnce(new BackendError("failed", 503))
      .mockResolvedValueOnce([bet]);
    renderApp();
    expect(await screen.findByRole("alert")).toHaveTextContent("our side");
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(
      await screen.findByRole("button", { name: /^(Open ticket|Join bet): Who wins\?$/ }),
    ).toBeInTheDocument();
  });

  it("returns to sign-in when the bet list says the session expired", async () => {
    route.pathname = `/tables/${table.id}`;
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    vi.mocked(listTableBets).mockRejectedValue(new BackendError("expired", 401));
    renderApp();
    expect(await screen.findByText(/signed out/i)).toBeInTheDocument();
  });

  it("refreshes the table list, the open table and displayed names from realtime feeds", async () => {
    const memberId = "123e4567-e89b-42d3-a456-426614174003";
    const locked: Bet = {
      ...bet,
      status: "PENDING",
      picks: [{ userId: memberId, choice: "No" }],
    };
    route.pathname = `/tables/${table.id}`;
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(getTable).mockResolvedValue(table);
    vi.mocked(listTableBets).mockResolvedValue([locked]);
    vi.mocked(getProfile).mockResolvedValue({ id: memberId, username: "player", hue: 1 });
    const ticket = await openTicket(locked);
    fireEvent.click(ticket.getByRole("button", { name: "Details" }));
    const dialog = screen.getAllByRole("dialog").at(-1)!;
    expect(await within(dialog).findByText("player")).toBeInTheDocument();

    vi.mocked(getProfile).mockResolvedValue({ id: memberId, username: "renamed", hue: 1 });
    deliver("/user/queue/me", { type: "profile.changed", resourceId: memberId });
    expect(await within(dialog).findByText("renamed")).toBeInTheDocument();
    cleanup();

    // The table's own page follows its feed.
    route.pathname = `/tables/${table.id}`;
    route.search = {};
    renderApp();
    await screen.findByRole("heading", { name: /Test table/ });
    vi.mocked(getTable).mockResolvedValue({ ...table, name: "Renamed table" });
    deliver(`/user/queue/tables/${table.id}`, { type: "table.changed", tableId: table.id });
    // The open dialogs hide the page from the accessibility tree.
    expect(
      await screen.findByRole("heading", { name: /Renamed table/, hidden: true }),
    ).toBeInTheDocument();
    expect(listTableBets).toHaveBeenCalledTimes(1);
  });

  it("reloads the table list when the personal feed says it changed", async () => {
    vi.mocked(currentUser).mockResolvedValue(user);
    vi.mocked(listTables)
      .mockResolvedValueOnce([summaryOf(table, user.id)])
      .mockResolvedValue([]);
    renderApp();
    expect(await screen.findAllByText("Test table")).toHaveLength(1);
    deliver("/user/queue/me", { type: "tables.changed" });
    expect(await screen.findByText(/No tables yet/)).toBeInTheDocument();
  });
});
