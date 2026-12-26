import { onSessionExpired } from "@/lib/session-expiry";
import { signInForTests } from "@/test/signed-in";
import { renderWithQuery } from "@/test/render";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getProfile } from "@/features/people/api";
import {
  type Table,
  addMembers,
  createTable,
  deleteTable,
  listTables,
  removeMember,
  handOverHost,
  setPermission,
  setStartingPoints,
  topUpMember,
  setStandingSettled,
  listStandings,
  type Standing,
  type TableBalance,
  updateTableSettings,
} from "./api";
import { FriendsPage } from "@/features/social/friends";
import { CreateTableDialog } from "@/features/tables/components/create-table-dialog";
import { TableCards } from "@/features/tables/components/table-cards";
import { SidebarTables } from "@/features/tables/components/sidebar-tables";
import { AboutPanel, HostPanel } from "@/features/tables/components/host-panel";
import { useBetActions } from "@/features/bets/actions";
import { addablePeople, addableStatus } from "./rules";
import { peopleIn, searchTerm } from "@/features/social/rules";
import {
  getRelationships,
  getSharedTables,
  listInvites,
  respondToInvite,
  searchUsers,
  setBlock,
  setFollow,
} from "@/features/social/api";
import { describeOutcomes, useTableActions } from "./actions";
import { summaryOf, betting } from "@/test/api-fixtures";

vi.mock("@/features/people/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/people/api")>()),
  getProfile: vi.fn(),
}));
vi.mock("@/features/social/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/social/api")>()),
  getRelationships: vi.fn(),
  getSharedTables: vi.fn(),
  listInvites: vi.fn(),
  searchUsers: vi.fn(),
  setFollow: vi.fn(),
  setBlock: vi.fn(),
  respondToInvite: vi.fn(),
}));
vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  createTable: vi.fn(),
  updateTableProfile: vi.fn(),
  updateTableSettings: vi.fn(),
  deleteTable: vi.fn(),
  addMembers: vi.fn(),
  removeMember: vi.fn(),
  handOverHost: vi.fn(),
  setPermission: vi.fn(),
  setStartingPoints: vi.fn(),
  topUpMember: vi.fn(),
  setStandingSettled: vi.fn(),
  listStandings: vi.fn(),
  listTables: vi.fn(),
}));
vi.mock("@/features/chat/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/chat/api")>()),
  listLatestMessages: vi.fn(async () => []),
}));
vi.mock("@/lib/realtime", () => ({ useRealtimeFeed: () => {} }));
const { navigate } = vi.hoisted(() => ({ navigate: vi.fn() }));
vi.mock("@tanstack/react-router", () => ({
  Link: ({ children }: { children: ReactNode }) => <a>{children}</a>,
  useNavigate: () => navigate,
}));

const me = { id: "123e4567-e89b-42d3-a456-426614174000", username: "me", hue: 1 };
beforeEach(() => signInForTests(me));
const friend = "123e4567-e89b-42d3-a456-426614174001";
const fan = "123e4567-e89b-42d3-a456-426614174002";
const stranger = "123e4567-e89b-42d3-a456-426614174003";
const names: Record<string, string> = { [friend]: "friend", [fan]: "fan", [stranger]: "stranger" };
const table: Table = {
  id: "123e4567-e89b-42d3-a456-426614174010",
  name: "Game Night",
  emoji: "🎲",
  memberIds: [me.id, friend],
  hostId: me.id,
  hostsOnlyBets: false,
  u2pickEnabled: true,
  pollsEnabled: true,
  jackblackEnabled: true,
  holdemEnabled: true,
  sportsModesOff: [] as (
    "totals" | "spreads" | "player_props" | "king_of_the_hill" | "next_score"
  )[],
  leaguesOff: [] as ("NBA" | "NFL")[],
  disabledPermissions: { [friend]: ["gifs"] },
  startingPointsCents: 100000,
  betting: betting(),
};
const expire = vi.fn();
// A 401 anywhere ends the session through the app-wide handler.
beforeEach(() => onSessionExpired(expire));

function wrap(children: ReactNode) {
  return renderWithQuery(children);
}

function Members({ value, balances = [] }: { value: Table; balances?: TableBalance[] }) {
  const tableActions = useTableActions();
  const betActions = useBetActions();
  const props = {
    table: value,
    bets: [],
    balances,
    tableActions,
    betActions,
    user: me,
  };
  return value.hostId === me.id ? <HostPanel {...props} /> : <AboutPanel {...props} />;
}

beforeEach(() => {
  localStorage.clear();
  vi.clearAllMocks();
  vi.mocked(getProfile).mockImplementation(async (id) => ({
    id,
    username: names[id] ?? "?",
    hue: 1,
  }));
  vi.mocked(getRelationships).mockResolvedValue({
    followingIds: [friend, stranger],
    followerIds: [friend, fan],
    friendIds: [friend],
    blockedIds: [],
    openFollowingIds: [],
  });
  vi.mocked(listInvites).mockResolvedValue([]);
  vi.mocked(listStandings).mockResolvedValue({ items: [], nextCursor: null });
});

describe("rules", () => {
  it("validates search terms like the server", () => {
    expect(searchTerm(" Pro ")).toBe("pro");
    expect(searchTerm("no spaces")).toBeNull();
    expect(searchTerm("x".repeat(16))).toBeNull();
  });

  it("derives people lists and who can be added", () => {
    const relationships = {
      followingIds: [friend, stranger],
      followerIds: [friend, fan],
      friendIds: [friend],
      blockedIds: [],
      openFollowingIds: [],
    };
    expect(peopleIn("followers", relationships)).toEqual([friend, fan]);
    expect(peopleIn("following", relationships)).toEqual([friend, stranger]);
    // Followers first, then people you follow who opened "Hosts who follow you"; members and blocks left out.
    const opener = "00000000-0000-4000-8000-0000000000aa";
    const withOpen = {
      ...relationships,
      blockedIds: [stranger],
      openFollowingIds: [stranger, opener, fan],
    };
    expect(addablePeople(withOpen, table.memberIds)).toEqual(
      table.memberIds.includes(friend) ? [fan, opener] : [friend, fan, opener],
    );
    expect(addableStatus(withOpen, friend)).toBe("friend");
    expect(addableStatus(withOpen, fan)).toBe("follower");
    expect(addableStatus(withOpen, opener)).toBe("following");
    expect(
      describeOutcomes([
        { userId: friend, outcome: "added" },
        { userId: fan, outcome: "invited" },
        { userId: stranger, outcome: "not_added" },
      ]),
    ).toEqual({
      text: "1 added. Request sent: their settings say Request. 1 couldn't be added.",
      changed: true,
    });
    expect(
      describeOutcomes([
        { userId: friend, outcome: "not_accepting" },
        { userId: fan, outcome: "not_accepting" },
      ]),
    ).toEqual({ text: "2 not added: they aren't taking table adds right now.", changed: false });
  });
});

describe("table invite link", () => {
  const button = { name: "Copy a table invite link" };
  it("is at the top of the Host tab only", () => {
    const { unmount } = wrap(<Members value={{ ...table, hostId: me.id }} />);
    expect(screen.getAllByRole("button")[0]).toBe(screen.getByRole("button", button));
    unmount();
    wrap(<Members value={{ ...table, hostId: friend }} />);
    expect(screen.queryByRole("button", button)).not.toBeInTheDocument();
  });
});

describe("home", () => {
  it("creates a table with followers and reports who joined", async () => {
    vi.mocked(createTable).mockResolvedValue({
      tableId: table.id,
      outcomes: [
        { userId: friend, outcome: "added" },
        { userId: fan, outcome: "invited" },
      ],
    });
    wrap(<CreateTableDialog />);
    fireEvent.click(screen.getByRole("button", { name: "New table" }));
    fireEvent.click(await screen.findByRole("button", { name: "Create table" }));
    expect(screen.getByRole("alert")).toHaveTextContent("Give the table a name");
    fireEvent.change(screen.getByLabelText("Table name"), { target: { value: "  Game Night " } });
    // Starting points have no default: the host always enters them.
    fireEvent.click(screen.getByRole("button", { name: "Create table" }));
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Enter the starting points as a whole number.",
    );
    fireEvent.change(screen.getByLabelText("Starting points"), { target: { value: "1,000" } });
    fireEvent.click(screen.getByRole("tab", { name: "🔥" }));
    fireEvent.click(
      within(await screen.findByRole("group", { name: "friend" })).getByRole("button", {
        name: /Add/,
      }),
    );
    fireEvent.click(
      within(await screen.findByRole("group", { name: "fan" })).getByRole("button", {
        name: /Add/,
      }),
    );
    expect(
      within(screen.getByRole("group", { name: "fan" })).getByRole("button", { name: /Added/ }),
    ).toHaveAttribute("aria-pressed", "true");
    fireEvent.click(screen.getByRole("button", { name: "Create table" }));
    await waitFor(() =>
      expect(createTable).toHaveBeenCalledWith(
        { name: "Game Night", emoji: "🔥", startingPointsCents: 100000, memberIds: [friend, fan] },
        expect.any(String),
      ),
    );
    expect(
      await screen.findByText("Table created. 1 added. Request sent: their settings say Request."),
    ).toBeInTheDocument();
  });

  it("rejects names longer than a table card fits", async () => {
    wrap(<CreateTableDialog />);
    fireEvent.click(screen.getByRole("button", { name: "New table" }));
    fireEvent.change(await screen.findByLabelText("Table name"), {
      target: { value: "Fifteen chars!!" },
    });
    expect(screen.getByText("15/14")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Create table" }));
    expect(screen.getByRole("alert")).toHaveTextContent("14 characters or fewer");
    expect(createTable).not.toHaveBeenCalled();
  });

  it("without the sidebar, shows requests and tables as cards, and accepts a request", async () => {
    vi.mocked(listTables).mockResolvedValue([summaryOf({ ...table, name: "Sunday Squad" }, me.id)]);
    vi.mocked(listInvites).mockResolvedValue([
      {
        id: "123e4567-e89b-42d3-a456-426614174020",
        tableId: table.id,
        tableName: "Game Night",
        tableEmoji: "🎲",
        fromId: friend,
        userId: me.id,
        createdAt: "2026-11-13T12:00:00Z",
        memberPreview: [friend],
        memberCount: 1,
      },
    ]);
    vi.mocked(respondToInvite).mockResolvedValue();
    wrap(<TableCards />);
    expect(await screen.findByText("Sunday Squad")).toBeInTheDocument();
    expect(await screen.findByText("No messages yet")).toBeInTheDocument();
    expect(await screen.findByText("friend wants you at this table. Accept?")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Request to join Game Night" }));
    fireEvent.click(await screen.findByRole("button", { name: "Accept" }));
    await waitFor(() =>
      expect(respondToInvite).toHaveBeenCalledWith(
        "123e4567-e89b-42d3-a456-426614174020",
        true,
        expect.any(String),
      ),
    );
    expect(await screen.findByText("Joined the table.")).toBeInTheDocument();
  });
});

describe("table list with the desktop sidebar", () => {
  const request = (id: string, tableName: string, createdAt: string) => ({
    id,
    tableId: table.id,
    tableName,
    tableEmoji: "🎲",
    fromId: friend,
    userId: me.id,
    createdAt,
    memberPreview: [friend],
    memberCount: 1,
  });
  const older = request(
    "123e4567-e89b-42d3-a456-426614174021",
    "Older Ask",
    "2026-11-10T12:00:00Z",
  );
  const newer = request(
    "123e4567-e89b-42d3-a456-426614174022",
    "Newer Ask",
    "2026-11-15T12:00:00Z",
  );
  const quiet = summaryOf(
    { ...table, id: "123e4567-e89b-42d3-a456-426614174031", name: "Quiet" },
    me.id,
  );
  const busy = summaryOf(
    { ...table, id: "123e4567-e89b-42d3-a456-426614174032", name: "Busy" },
    me.id,
    { lastBetAt: "2026-11-16T20:00:00Z" },
  );

  beforeEach(() => {
    vi.spyOn(window, "matchMedia").mockImplementation(
      (query: string) =>
        ({
          matches: query === "(min-width: 68.75rem)",
          media: query,
          addEventListener: () => {},
          removeEventListener: () => {},
        }) as unknown as MediaQueryList,
    );
    vi.mocked(listTables).mockResolvedValue([quiet, busy]);
  });
  afterEach(() => vi.restoreAllMocks());

  it("on Home shows Requests with My tables off, newest first, and answers them from the sidebar", async () => {
    vi.mocked(listInvites).mockResolvedValue([older, newer]);
    vi.mocked(respondToInvite).mockResolvedValue();
    wrap(<SidebarTables pathname="/" />);
    expect(await screen.findByRole("tab", { name: "Requests", selected: true })).toBeEnabled();
    expect(screen.getByRole("tab", { name: "My tables" })).toBeDisabled();
    const rows = await screen.findAllByRole("button", { name: /Request to join/ });
    expect(rows.map((row) => row.getAttribute("aria-label"))).toEqual([
      "Request to join Newer Ask",
      "Request to join Older Ask",
    ]);
    expect(screen.queryByText("Busy")).not.toBeInTheDocument();
    fireEvent.click(rows[0]!);
    fireEvent.click(await screen.findByRole("button", { name: "Accept" }));
    await waitFor(() =>
      expect(respondToInvite).toHaveBeenCalledWith(newer.id, true, expect.any(String)),
    );
    await waitFor(() =>
      expect(navigate).toHaveBeenCalledWith({
        to: "/tables/$tableId",
        params: { tableId: newer.tableId },
      }),
    );
  });

  it("on Home shows nothing without requests", async () => {
    const { container } = wrap(<SidebarTables pathname="/" />);
    await waitFor(() => expect(listInvites).toHaveBeenCalled());
    await waitFor(() => expect(listTables).toHaveBeenCalled());
    expect(screen.queryByText("Requests")).not.toBeInTheDocument();
    expect(screen.queryByText("Busy")).not.toBeInTheDocument();
    expect(container).toBeEmptyDOMElement();
  });

  it("elsewhere switches between My tables (by most recent bet) and Requests", async () => {
    vi.mocked(listInvites).mockResolvedValue([older, newer]);
    wrap(<SidebarTables pathname="/friends" />);
    expect(
      await screen.findByRole("tab", { name: "My tables", selected: true }),
    ).toBeInTheDocument();
    const busyRow = await screen.findByText("Busy");
    expect(busyRow.compareDocumentPosition(screen.getByText("Quiet"))).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
    fireEvent.click(screen.getByRole("tab", { name: "Requests" }));
    expect(
      await screen.findByRole("button", { name: "Request to join Newer Ask" }),
    ).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText("Busy")).not.toBeInTheDocument());
  });

  it("elsewhere turns Requests off when there are none", async () => {
    wrap(<SidebarTables pathname="/friends" />);
    expect(await screen.findByText("Busy")).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "My tables", selected: true })).toBeEnabled();
    expect(screen.getByRole("tab", { name: "Requests" })).toBeDisabled();
  });

  it("pages a long table list 20 at a time", async () => {
    const many = Array.from({ length: 25 }, (_, i) =>
      summaryOf(
        {
          ...table,
          id: `123e4567-e89b-42d3-a456-4266141741${String(i).padStart(2, "0")}`,
          name: `Table ${i}`,
        },
        me.id,
        { joinedAt: `2026-11-${String(25 - i).padStart(2, "0")}T00:00:00Z` },
      ),
    );
    vi.mocked(listTables).mockResolvedValue(many);
    wrap(<SidebarTables pathname="/friends" />);
    expect(await screen.findByText("Table 0")).toBeInTheDocument();
    expect(screen.getByText("Table 19")).toBeInTheDocument();
    expect(screen.queryByText("Table 20")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "More tables" }));
    expect(await screen.findByText("Table 24")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "More tables" })).not.toBeInTheDocument();
  });

  it("leaves requests off Home's table cards", async () => {
    vi.mocked(listInvites).mockResolvedValue([newer]);
    wrap(<TableCards />);
    expect(await screen.findByText("Busy")).toBeInTheDocument();
    expect(screen.queryByText("Newer Ask")).not.toBeInTheDocument();
  });
});

describe("Home table cards without the sidebar", () => {
  it("puts requests (newest first) before your tables, which go by most recent bet", async () => {
    const request = (id: string, tableName: string, createdAt: string) => ({
      id,
      tableId: table.id,
      tableName,
      tableEmoji: "🎲",
      fromId: friend,
      userId: me.id,
      createdAt,
      memberPreview: [friend],
      memberCount: 120,
    });
    vi.mocked(listInvites).mockResolvedValue([
      request("123e4567-e89b-42d3-a456-426614174041", "Old Ask", "2026-11-01T00:00:00Z"),
      request("123e4567-e89b-42d3-a456-426614174042", "New Ask", "2026-11-15T00:00:00Z"),
    ]);
    vi.mocked(listTables).mockResolvedValue([
      summaryOf({ ...table, id: "123e4567-e89b-42d3-a456-426614174051", name: "Quiet" }, me.id),
      summaryOf({ ...table, id: "123e4567-e89b-42d3-a456-426614174052", name: "Busy" }, me.id, {
        lastBetAt: "2026-11-16T00:00:00Z",
      }),
    ]);
    wrap(<TableCards />);
    expect(await screen.findByRole("heading", { name: "Tables" })).toBeInTheDocument();
    const requests = within(await screen.findByRole("group", { name: "Requests" }));
    expect(
      requests
        .getAllByRole("button", { name: /Request to join/ })
        .map((b) => b.getAttribute("aria-label")),
    ).toEqual(["Request to join New Ask", "Request to join Old Ask"]);
    const tables = within(screen.getByRole("group", { name: "Tables" }));
    const busy = await tables.findByText("Busy");
    expect(busy.compareDocumentPosition(tables.getByText("Quiet"))).toBe(
      Node.DOCUMENT_POSITION_FOLLOWING,
    );
    // The request card counts everyone at the table, not just the preview.
    expect(requests.getAllByText("+119")).toHaveLength(2);
  });
});

describe("friends", () => {
  it("opens on Find, then lists followers to follow back, with no counts or Friends tab", async () => {
    vi.mocked(setFollow).mockResolvedValue();
    vi.mocked(setBlock).mockResolvedValue();
    wrap(<FriendsPage />);
    const tabs = await screen.findAllByRole("tab");
    expect(tabs.map((tab) => tab.textContent)).toEqual(
      expect.arrayContaining(["Find", "Followers", "Following", "Blocked"]),
    );
    expect(screen.getByRole("tab", { name: "Find" })).toHaveAttribute("aria-selected", "true");
    expect(screen.queryByRole("tab", { name: /Friends|Requests|\(\d+\)/ })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "My network" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("tab", { name: "Followers" }));
    // Cards in a sideways row.
    const row = await screen.findByLabelText("Followers", { selector: "[data-scroll-direction]" });
    expect(row).toHaveAttribute("data-scroll-direction", "horizontal");
    expect(await within(row).findByText("friend")).toBeInTheDocument();
    expect(await within(row).findByText("fan")).toBeInTheDocument();
    // Following is easy to undo, so it doesn't ask.
    fireEvent.click(screen.getByRole("button", { name: "Follow" }));
    await waitFor(() => expect(setFollow).toHaveBeenCalledWith(fan, true, expect.any(String)));
    // Followers come newest first: friend, then fan. The confirm says what happens at tables you share.
    vi.mocked(getSharedTables).mockResolvedValue(2);
    fireEvent.click(screen.getAllByRole("button", { name: "Block" }).at(-1)!);
    const confirm = await screen.findByRole("alertdialog");
    expect(
      await within(confirm).findByText(
        "You're both at 2 tables. Their chat is hidden there; bets and points go on.",
      ),
    ).toBeInTheDocument();
    expect(getSharedTables).toHaveBeenCalledWith(fan, expect.anything());
    fireEvent.click(within(confirm).getByRole("button", { name: "Block" }));
    await waitFor(() => expect(setBlock).toHaveBeenCalledWith(fan, true, expect.any(String)));
  });

  it("asks before unfollowing or unblocking", async () => {
    vi.mocked(getRelationships).mockResolvedValue({
      followingIds: [friend],
      followerIds: [friend],
      friendIds: [friend],
      blockedIds: [stranger],
      openFollowingIds: [],
    });
    vi.mocked(setFollow).mockResolvedValue();
    vi.mocked(setBlock).mockResolvedValue();
    wrap(<FriendsPage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Following" }));
    fireEvent.click(await screen.findByRole("button", { name: "Unfollow" }));
    expect(await screen.findByText(/no longer be friends/)).toBeInTheDocument();
    expect(setFollow).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Confirm" }));
    await waitFor(() => expect(setFollow).toHaveBeenCalledWith(friend, false, expect.any(String)));
    fireEvent.click(screen.getByRole("tab", { name: "Blocked" }));
    fireEvent.click(await screen.findByRole("button", { name: "Unblock" }));
    expect(await screen.findByText(/aren't restored/)).toBeInTheDocument();
    expect(setBlock).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Confirm" }));
    await waitFor(() => expect(setBlock).toHaveBeenCalledWith(stranger, false, expect.any(String)));
  });

  it("searches valid usernames only", async () => {
    vi.mocked(searchUsers).mockResolvedValue({
      items: [{ id: stranger, username: "stranger", hue: 2 }],
      nextCursor: null,
    });
    wrap(<FriendsPage />);
    fireEvent.click(await screen.findByRole("tab", { name: "Find" }));
    fireEvent.change(screen.getByLabelText("Search usernames"), { target: { value: "bad name!" } });
    expect(screen.getByText(/up to 15 letters/)).toBeInTheDocument();
    expect(searchUsers).not.toHaveBeenCalled();
    const box = screen.getByLabelText("Search usernames");
    fireEvent.change(box, { target: { value: "st" } });
    expect(screen.getByText(/at least 3 characters/)).toBeInTheDocument();
    // Typing quickly searches once, after the pause.
    fireEvent.change(box, { target: { value: "Str" } });
    fireEvent.change(box, { target: { value: "Stra" } });
    fireEvent.change(box, { target: { value: "Stran" } });
    expect(searchUsers).not.toHaveBeenCalled();
    expect(await screen.findByText("stranger", {}, { timeout: 2000 })).toBeInTheDocument();
    expect(searchUsers).toHaveBeenCalledOnce();
    expect(searchUsers).toHaveBeenCalledWith("stran", null, expect.any(AbortSignal));
  });
});

describe("table members", () => {
  it("lets the host manage permissions and membership, and hand over hosting after a confirm", async () => {
    vi.mocked(handOverHost).mockResolvedValue();
    vi.mocked(setPermission).mockResolvedValue();
    vi.mocked(removeMember).mockResolvedValue();
    wrap(<Members value={table} />);
    expect(await screen.findByText(/1 limit/)).toBeInTheDocument();
    fireEvent.click(await screen.findByRole("button", { name: "Settings for friend" }));
    const dialog = within(await screen.findByRole("dialog"));
    fireEvent.click(dialog.getByLabelText(/^GIFs/));
    await waitFor(() =>
      expect(setPermission).toHaveBeenCalledWith(
        table.id,
        friend,
        "gifs",
        true,
        expect.any(String),
      ),
    );
    fireEvent.click(dialog.getByRole("button", { name: /Make host/ }));
    expect(await screen.findByText("Make friend the host?")).toBeInTheDocument();
    expect(handOverHost).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    fireEvent.click(dialog.getByRole("button", { name: /Remove from table/ }));
    fireEvent.click(await screen.findByRole("button", { name: "Remove" }));
    await waitFor(() =>
      expect(removeMember).toHaveBeenCalledWith(table.id, friend, expect.any(String)),
    );
  });

  it("adds followers who are not members yet", async () => {
    vi.mocked(addMembers).mockResolvedValue([{ userId: fan, outcome: "invited" }]);
    wrap(<Members value={table} />);
    expect(await screen.findByText("fan")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    await waitFor(() =>
      expect(addMembers).toHaveBeenCalledWith(table.id, [fan], expect.any(String)),
    );
    expect(
      await screen.findByText("Request sent: their settings say Request."),
    ).toBeInTheDocument();
  });

  it("moves people into Members at once, one after another, and puts back only who's refused", async () => {
    const { BackendError } = await import("@/lib/api-client");
    const answers: { resolve: () => void; reject: (error: Error) => void }[] = [];
    vi.mocked(addMembers).mockImplementation(
      (_table, [userId]) =>
        new Promise((resolve, reject) =>
          answers.push({
            resolve: () => resolve([{ userId: userId!, outcome: "added" }]),
            reject,
          }),
        ),
    );
    vi.mocked(getRelationships).mockResolvedValue({
      followingIds: [],
      followerIds: [fan, stranger],
      friendIds: [],
      blockedIds: [],
      openFollowingIds: [],
    });
    wrap(<Members value={table} />);
    const members = () => within(screen.getByLabelText("Members"));
    const add = (name: string) =>
      fireEvent.click(
        within(
          within(screen.getByLabelText("Players to add")).getByRole("group", { name }),
        ).getByRole("button", { name: "Add" }),
      );
    await screen.findByRole("group", { name: "fan" });
    await screen.findByRole("group", { name: "stranger" });
    add("fan");
    expect(members().getByRole("group", { name: "fan" })).toHaveTextContent("Adding…");
    expect(members().getByRole("button", { name: "Settings for fan" })).toBeDisabled();
    // No wait before the next one.
    add("stranger");
    expect(members().getByRole("group", { name: "stranger" })).toBeInTheDocument();
    expect(screen.getByText(/Nobody left to add/)).toBeInTheDocument();
    expect(addMembers).toHaveBeenCalledTimes(1);

    await act(async () =>
      answers[0]!.reject(new BackendError("x", 409, "x", "This table is full.")),
    );
    expect(await screen.findByText("This table is full.")).toBeInTheDocument();
    await waitFor(() =>
      expect(members().queryByRole("group", { name: "fan" })).not.toBeInTheDocument(),
    );
    expect(
      within(screen.getByLabelText("Players to add")).getByRole("group", { name: "fan" }),
    ).toBeInTheDocument();
    // The one behind it still goes.
    await waitFor(() =>
      expect(addMembers).toHaveBeenLastCalledWith(table.id, [stranger], expect.any(String)),
    );
    expect(members().getByRole("group", { name: "stranger" })).toBeInTheDocument();
    await act(async () => answers[1]!.resolve());
    expect(await screen.findByText("1 added.")).toBeInTheDocument();
  });

  it("flips switches at once and flips a refused one back", async () => {
    const { BackendError } = await import("@/lib/api-client");
    vi.mocked(updateTableSettings).mockRejectedValue(
      new BackendError("x", 409, "x", "Only the host can change that."),
    );
    wrap(<Members value={table} />);
    const flip = screen.getByRole("switch", { name: /^Allow polls/ });
    expect(flip).toBeChecked();
    fireEvent.click(flip);
    expect(flip).not.toBeChecked();
    expect(flip).toBeEnabled();
    expect(await screen.findByText("Only the host can change that.")).toBeInTheDocument();
    expect(flip).toBeChecked();
  });

  it("says when someone's settings don't allow adds, plainly, and marks them Can't add", async () => {
    vi.mocked(addMembers).mockResolvedValue([{ userId: fan, outcome: "not_accepting" }]);
    // A friend this time, so the row keeps saying so.
    vi.mocked(getRelationships).mockResolvedValue({
      followingIds: [friend, fan],
      followerIds: [friend, fan],
      friendIds: [friend, fan],
      blockedIds: [],
      openFollowingIds: [],
    });
    wrap(<Members value={table} />);
    expect(await screen.findByText("fan")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Add" }));
    const note = await screen.findByText("Not added: they aren't taking table adds right now.");
    // Nobody joined: no success check.
    expect(note.closest("[data-sonner-toast]")).not.toHaveAttribute("data-type", "success");
    expect(await screen.findByText("Can't add")).toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByRole("group", { name: "fan" })).toHaveLength(1));
    // Still labelled by who they are to the host, and out of the All buttons.
    expect(
      within(screen.getByRole("group", { name: "fan" })).getByText("Friend"),
    ).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: /All followers \(0\)/ })).toBeDisabled();
    expect(screen.getByRole("button", { name: /All friends \(0\)/ })).toBeDisabled();
  });

  it("shows someone with a request from the host as Requested", async () => {
    wrap(<Members value={{ ...table, invitedIds: [fan] }} />);
    expect(await screen.findByText("fan")).toBeInTheDocument();
    expect(screen.getByText("Requested")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Add" })).not.toBeInTheDocument();
  });

  it("asks before adding every follower at once", async () => {
    vi.mocked(addMembers).mockResolvedValue([{ userId: fan, outcome: "invited" }]);
    wrap(<Members value={table} />);
    expect(await screen.findByText("fan")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /All followers \(1\)/ }));
    const confirm = within(await screen.findByRole("alertdialog"));
    expect(confirm.getByText("Add 1 follower?")).toBeInTheDocument();
    fireEvent.click(confirm.getByRole("button", { name: "Cancel" }));
    expect(addMembers).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: /All followers \(1\)/ }));
    fireEvent.click(
      within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Add 1" }),
    );
    await waitFor(() =>
      expect(addMembers).toHaveBeenCalledWith(table.id, [fan], expect.any(String)),
    );
  });

  it("changes settings and deletes the table, explaining blocked deletions", async () => {
    vi.mocked(updateTableSettings).mockResolvedValue();
    const { BackendError } = await import("@/lib/api-client");
    vi.mocked(deleteTable).mockRejectedValue(
      new BackendError(
        "x",
        409,
        "table_archive_open_bets",
        "Bets here are still open or in play. Delete the table once they end.",
      ),
    );
    wrap(<Members value={table} />);
    fireEvent.click(screen.getByLabelText(/^Only the host starts bets/));
    await waitFor(() =>
      expect(updateTableSettings).toHaveBeenCalledWith(
        table.id,
        { hostsOnlyBets: true },
        expect.any(String),
      ),
    );
    expect(screen.queryByText(/Leftover cents/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Delete table/ }));
    fireEvent.click(await screen.findByRole("button", { name: "Delete" }));
    expect(await screen.findByText(/Bets here are still open or in play/)).toBeInTheDocument();
  });

  it("hands over hosting once confirmed", async () => {
    vi.mocked(handOverHost).mockResolvedValue();
    wrap(<Members value={table} />);
    fireEvent.click(await screen.findByRole("button", { name: "Settings for friend" }));
    fireEvent.click(
      within(await screen.findByRole("dialog")).getByRole("button", { name: /Make host/ }),
    );
    fireEvent.click(await screen.findByRole("button", { name: "Make host" }));
    await waitFor(() =>
      expect(handOverHost).toHaveBeenCalledWith(table.id, friend, expect.any(String)),
    );
  });

  it("lets a member leave, and names who takes over when the host leaves", async () => {
    vi.mocked(removeMember).mockResolvedValue();
    const { unmount } = wrap(<Members value={{ ...table, hostId: friend }} />);
    fireEvent.click(screen.getByRole("button", { name: /Leave table/ }));
    expect(await screen.findByText("Leave Game Night?")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Leave" }));
    await waitFor(() =>
      expect(removeMember).toHaveBeenCalledWith(table.id, me.id, expect.any(String)),
    );
    unmount();

    wrap(<Members value={{ ...table, nextHostId: friend }} />);
    fireEvent.click(screen.getByRole("button", { name: /Leave table/ }));
    expect(
      await screen.findByText(/friend becomes the host, as the longest-standing player here/),
    ).toBeInTheDocument();
  });

  it("keeps the host from leaving when nobody else could host", async () => {
    wrap(<Members value={table} />);
    expect(
      screen.getByText("Nobody else here could host, so delete the table instead."),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Leave table/ })).toBeDisabled();
  });

  it("shows members read-only settings without host controls", async () => {
    wrap(<Members value={{ ...table, hostId: friend }} />);
    expect(screen.getByText("Your permissions")).toBeInTheDocument();
    expect(screen.queryByLabelText(/^Only the host starts bets/)).not.toBeInTheDocument();
    expect(screen.queryByLabelText("This table's")).not.toBeInTheDocument();
    expect(screen.queryByText("Add players")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Delete table/ })).not.toBeInTheDocument();
  });
});

describe("starting points", () => {
  const balance = (
    userId: string,
    points: number,
    results: number,
    topUps = 0,
    available = 0,
  ): TableBalance => ({
    userId,
    pointsCents: BigInt(points),
    resultsCents: BigInt(results),
    topUpsCents: BigInt(topUps),
    topUpAvailableCents: BigInt(available),
  });
  const standing = (over: Partial<Standing>): Standing => ({
    id: "123e4567-e89b-42d3-a456-426614174090",
    userId: friend,
    hostId: me.id,
    reason: "settle",
    netCents: -250n,
    topUpsCents: 0n,
    createdAt: "2026-12-20T20:00:00Z",
    settled: false,
    ...over,
  });

  it("lets the host change the starting points and shows the server's refusal", async () => {
    const { BackendError } = await import("@/lib/api-client");
    vi.mocked(setStartingPoints).mockRejectedValue(
      new BackendError(
        "x",
        409,
        "starting_points_too_low",
        "Someone here has more riding than that, so the starting points can't go below 10.",
      ),
    );
    wrap(<Members value={table} />);
    expect(screen.getByText("1,000.00")).toBeInTheDocument();
    const input = screen.getByLabelText("New starting points");
    fireEvent.change(input, { target: { value: "2.5" } });
    fireEvent.click(within(input.closest("form")!).getByRole("button", { name: "Change" }));
    expect(
      await screen.findByText("Enter the starting points as a whole number."),
    ).toBeInTheDocument();
    expect(setStartingPoints).not.toHaveBeenCalled();
    fireEvent.change(input, { target: { value: "5" } });
    fireEvent.click(within(input.closest("form")!).getByRole("button", { name: "Change" }));
    await waitFor(() =>
      expect(setStartingPoints).toHaveBeenCalledWith(table.id, 500, expect.any(String)),
    );
    expect(await screen.findByText(/can't go below 10/)).toBeInTheDocument();
  });

  it("offers Top up only where the server says a player is down, and shows each result", async () => {
    vi.mocked(topUpMember).mockResolvedValue({ amountCents: 30000 });
    wrap(
      <Members
        value={table}
        balances={[
          // The host is down too, but the server offers them no top-up: their way back is Settle table.
          balance(me.id, 50000, -50000),
          balance(friend, 70000, -40000, 10000, 30000),
          // Below the start only because of what's in play: nothing to top up.
          balance(stranger, 99000, 0),
        ]}
      />,
    );
    expect(await screen.findByText("down 500.00")).toBeInTheDocument();
    expect(screen.getByText("down 400.00")).toBeInTheDocument();
    expect(screen.getByText(/topped up 100\.00/)).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: /^Top up/ })).toHaveLength(1);
    fireEvent.click(await screen.findByRole("button", { name: "Top up friend" }));
    await waitFor(() =>
      expect(topUpMember).toHaveBeenCalledWith(table.id, friend, expect.any(String)),
    );
  });

  it("lists the host's standings still to tick and ticks Settled", async () => {
    vi.mocked(listStandings).mockImplementation(async (_table, options) => ({
      items: options.open ? [standing({})] : [],
      nextCursor: null,
    }));
    vi.mocked(setStandingSettled).mockResolvedValue();
    wrap(<Members value={table} />);
    expect(await screen.findByText("Not settled yet")).toBeInTheDocument();
    const box = await screen.findByRole("checkbox", { name: "Settled" });
    expect(screen.getByText("down 2.50")).toBeInTheDocument();
    fireEvent.click(box);
    await waitFor(() =>
      expect(setStandingSettled).toHaveBeenCalledWith(
        "123e4567-e89b-42d3-a456-426614174090",
        true,
        expect.any(String),
      ),
    );
    expect(listStandings).toHaveBeenCalledWith(
      table.id,
      expect.objectContaining({ open: true }),
      expect.anything(),
    );
  });

  it("shows a member the starting points, their points and their results with each Settled state", async () => {
    vi.mocked(listStandings).mockResolvedValue({
      items: [
        standing({ id: "123e4567-e89b-42d3-a456-426614174091", userId: me.id, hostId: friend }),
        standing({
          id: "123e4567-e89b-42d3-a456-426614174092",
          userId: me.id,
          hostId: friend,
          netCents: 125n,
          settled: true,
          reason: "left",
        }),
      ],
      nextCursor: null,
    });
    wrap(
      <Members value={{ ...table, hostId: friend }} balances={[balance(me.id, 97550, -2450)]} />,
    );
    expect(screen.getByText("Starting points")).toBeInTheDocument();
    expect(screen.getByText("975.50")).toBeInTheDocument();
    expect(await screen.findByText("down 2.50")).toBeInTheDocument();
    expect(screen.getByText("up 1.25")).toBeInTheDocument();
    expect(screen.getByText("Not settled")).toBeInTheDocument();
    expect(screen.getByText("Settled")).toBeInTheDocument();
    expect(screen.getByText("Left")).toBeInTheDocument();
    expect(screen.queryByRole("checkbox", { name: "Settled" })).not.toBeInTheDocument();
    expect(listStandings).toHaveBeenCalledWith(
      table.id,
      expect.objectContaining({ mine: true }),
      expect.anything(),
    );
    // Members don't get the host's tools.
    expect(screen.queryByRole("button", { name: "Settle table" })).not.toBeInTheDocument();
  });
});
