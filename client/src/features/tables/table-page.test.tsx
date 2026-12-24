import { signInForTests } from "@/test/signed-in";
import { renderWithQuery } from "@/test/render";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { getProfile } from "@/features/people/api";
import { type Table, getMemberBalance, searchTableMembers } from "./api";
import { TableChat } from "@/features/chat/chat";
import { PeersPanel } from "@/features/tables/components/peers";
import { BalanceDialog } from "@/features/tables/components/balance-dialog";
import { ProfileDialog } from "@/features/social/profile";
import { getChatUnread, getChatWindow, markRead } from "@/features/chat/api";
import { useSocialActions } from "@/features/social/actions";
import { getRelationships, setFollow, submitReport } from "@/features/social/api";
import { Felt } from "./components/felt";
import { bet as baseBet, betting } from "@/test/api-fixtures";
import type { Bet } from "@/features/bets/api";
import { ReportDialog } from "@/features/social/safety";

vi.mock("@/features/people/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/people/api")>()),
  getProfile: vi.fn(),
}));
vi.mock("@/features/chat/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/chat/api")>()),
  getChatUnread: vi.fn(),
  getChatWindow: vi.fn(),
  markRead: vi.fn(),
}));
vi.mock("@/features/social/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/social/api")>()),
  getRelationships: vi.fn(),
  submitReport: vi.fn(),
  setFollow: vi.fn(),
}));
vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  searchTableMembers: vi.fn(),
  getMemberBalance: vi.fn(),
}));
vi.mock("@/features/bets/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/bets/api")>()),
  getMemberRecord: vi.fn(async () => ({ played: 0, won: 0, lost: 0, netCents: 0 })),
  listMemberBets: vi.fn(async () => ({ items: [], nextCursor: null })),
}));
vi.mock("@/lib/realtime", () => ({
  useRealtimeStatus: () => "live",
  useRealtimeFeed: () => {},
}));

const me = { id: "123e4567-e89b-42d3-a456-426614174000", username: "me", hue: 1 };
beforeEach(() => signInForTests(me));
const friend = "123e4567-e89b-42d3-a456-426614174001";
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
  disabledPermissions: {},
  startingPointsCents: 100000,
  betting: betting(),
};

function wrap(children: ReactNode) {
  return renderWithQuery(children);
}

function Chat() {
  const social = useSocialActions();
  return <TableChat table={table} social={social} />;
}

function Profile({ onOpenChange }: { onOpenChange: (open: boolean) => void }) {
  const social = useSocialActions();
  return (
    <ProfileDialog
      userId={friend}
      table={table}
      social={social}
      onOpenBet={() => {}}
      onOpenChange={onOpenChange}
    />
  );
}

beforeEach(() => {
  localStorage.clear();
  vi.clearAllMocks();
  vi.mocked(getProfile).mockImplementation(async (id) => ({ id, username: "friend", hue: 2 }));
  vi.mocked(getRelationships).mockResolvedValue({
    followingIds: [],
    followerIds: [],
    friendIds: [],
    blockedIds: [],
    openFollowingIds: [],
  });
  vi.mocked(submitReport).mockResolvedValue();
  vi.mocked(markRead).mockResolvedValue();
});

describe("reports", () => {
  it("reports a message from the chat's ⋯ menu with the message as context", async () => {
    vi.mocked(getChatUnread).mockResolvedValue({ firstUnreadMessageId: null, unreadCount: 0 });
    vi.mocked(getChatWindow).mockResolvedValue({
      items: [
        {
          id: "123e4567-e89b-42d3-a456-426614174020",
          tableId: table.id,
          kind: "text",
          authorId: friend,
          text: "you stink",
          createdAt: "2026-11-13T12:00:00Z",
        },
      ],
      previousCursor: null,
      nextCursor: null,
    });
    wrap(<Chat />);
    const menu = await screen.findByRole("button", { name: "More options for friend" });
    fireEvent.keyDown(menu, { key: "Enter" });
    fireEvent.click(await screen.findByRole("menuitem", { name: /Report/ }));
    const dialog = within(await screen.findByRole("dialog"));
    expect(dialog.getByText("“you stink”")).toBeInTheDocument();
    fireEvent.click(dialog.getByRole("tab", { name: "Spam" }));
    fireEvent.click(dialog.getByRole("button", { name: /Send report/ }));
    await waitFor(() =>
      expect(submitReport).toHaveBeenCalledWith(
        {
          targetId: friend,
          reason: "spam",
          note: "",
          tableId: table.id,
          messageId: "123e4567-e89b-42d3-a456-426614174020",
        },
        expect.any(String),
      ),
    );
    expect(await screen.findByText("Report sent")).toBeInTheDocument();
  });

  it("sends a bet with the report, as its question", async () => {
    function BetReport() {
      const social = useSocialActions();
      return (
        <ReportDialog
          userId={friend}
          name="friend"
          viewerId={me.id}
          actions={social}
          context={{ tableId: table.id, betId: baseBet.id, messageText: "Bet: Who wins?" }}
          open
          onOpenChange={() => {}}
        />
      );
    }
    wrap(<BetReport />);
    const dialog = within(await screen.findByRole("dialog"));
    expect(dialog.getByText(/^About this bet\./)).toBeInTheDocument();
    expect(dialog.getByText("“Bet: Who wins?”")).toBeInTheDocument();
    fireEvent.click(dialog.getByRole("button", { name: /Send report/ }));
    await waitFor(() =>
      expect(submitReport).toHaveBeenCalledWith(
        { targetId: friend, reason: "harassment", note: "", tableId: table.id, betId: baseBet.id },
        expect.any(String),
      ),
    );
  });

  it("needs details for an 'Other' report", async () => {
    wrap(<Profile onOpenChange={() => {}} />);
    fireEvent.click(await screen.findByRole("button", { name: /Report/ }));
    const dialog = within(screen.getAllByRole("dialog").at(-1)!);
    fireEvent.click(dialog.getByRole("tab", { name: "Other" }));
    expect(dialog.getByRole("button", { name: /Send report/ })).toBeDisabled();
    fireEvent.change(dialog.getByLabelText("Details"), { target: { value: "Spamming links" } });
    expect(dialog.getByRole("button", { name: /Send report/ })).toBeEnabled();
  });
});

describe("follow from a table", () => {
  it("follows someone from their profile, and offers Follow back when they follow you", async () => {
    vi.mocked(setFollow).mockResolvedValue();
    vi.mocked(getRelationships).mockResolvedValue({
      followingIds: [],
      followerIds: [friend],
      friendIds: [],
      blockedIds: [],
      openFollowingIds: [],
    });
    wrap(<Profile onOpenChange={() => {}} />);
    fireEvent.click(await screen.findByRole("button", { name: /Follow back/ }));
    await waitFor(() => expect(setFollow).toHaveBeenCalledWith(friend, true, expect.any(String)));
  });

  it("offers Unfollow once you follow them, and nothing while blocked", async () => {
    vi.mocked(getRelationships).mockResolvedValue({
      followingIds: [friend],
      followerIds: [],
      friendIds: [],
      blockedIds: [],
      openFollowingIds: [],
    });
    const view = wrap(<Profile onOpenChange={() => {}} />);
    expect(await screen.findByRole("button", { name: "Unfollow" })).toBeInTheDocument();
    view.unmount();
    vi.mocked(getRelationships).mockResolvedValue({
      followingIds: [],
      followerIds: [],
      friendIds: [],
      blockedIds: [friend],
      openFollowingIds: [],
    });
    wrap(<Profile onOpenChange={() => {}} />);
    expect(await screen.findByRole("button", { name: /Unblock/ })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Follow/ })).not.toBeInTheDocument();
  });
});

describe("peers", () => {
  it("searches a big table's members on the server and shows only the matches", async () => {
    const crowd = Array.from(
      { length: 30 },
      (_, i) => `123e4567-e89b-42d3-a456-4266141742${String(i).padStart(2, "0")}`,
    );
    const names = new Map(crowd.map((id, i) => [id, `crowd${i}`]));
    names.set(friend, "friend");
    vi.mocked(getProfile).mockImplementation(async (id) => ({
      id,
      username: names.get(id) ?? "me",
      hue: 1,
    }));
    vi.mocked(searchTableMembers).mockResolvedValue({ items: [crowd[7]!], nextCursor: null });
    wrap(
      <PeersPanel
        table={{ ...table, memberIds: [me.id, friend, ...crowd] }}
        balances={{ data: [], error: null }}
        onSelectUser={() => {}}
        onSelectBalance={() => {}}
      />,
    );
    expect(await screen.findByText("crowd0")).toBeInTheDocument();
    expect(screen.queryByText("crowd25")).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Search members"), { target: { value: "Crowd7" } });
    expect(await screen.findByText("crowd7")).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText("crowd0")).not.toBeInTheDocument());
    expect(searchTableMembers).toHaveBeenCalledWith(table.id, "crowd7", null, expect.anything());
    fireEvent.change(screen.getByLabelText("Search members"), { target: { value: "no spaces" } });
    expect(await screen.findByText(/up to 15 letters/)).toBeInTheDocument();
  });

  it("opens a peer's profile from their name and their points' what-if from the points", async () => {
    vi.mocked(getProfile).mockImplementation(async (id) => ({
      id,
      username: id === friend ? "friend" : "me",
      hue: 1,
    }));
    const onSelectUser = vi.fn();
    const onSelectBalance = vi.fn();
    wrap(
      <PeersPanel
        table={table}
        balances={{
          data: [
            {
              userId: me.id,
              pointsCents: 100000n,
              resultsCents: 0n,
              topUpsCents: 0n,
              topUpAvailableCents: 0n,
            },
            {
              userId: friend,
              pointsCents: 99750n,
              resultsCents: 50n,
              topUpsCents: 0n,
              topUpAvailableCents: 0n,
            },
          ],
          error: null,
        }}
        onSelectUser={onSelectUser}
        onSelectBalance={onSelectBalance}
      />,
    );
    fireEvent.click(await screen.findByRole("button", { name: "friend's profile" }));
    expect(onSelectUser).toHaveBeenCalledWith(friend);
    fireEvent.click(screen.getByRole("button", { name: "friend's points, 997.50" }));
    expect(onSelectBalance).toHaveBeenCalledWith(friend);
    expect(onSelectUser).toHaveBeenCalledTimes(1);
    // One number per person: no Settle/True split.
    expect(screen.queryByText("True")).not.toBeInTheDocument();
  });

  it("adds each checked ticket's win to the points, with all win and all lose", async () => {
    vi.mocked(getProfile).mockResolvedValue({ id: friend, username: "friend", hue: 1 });
    vi.mocked(getMemberBalance).mockResolvedValue({
      userId: friend,
      pointsCents: 8950n,
      resultsCents: 150n,
      topUpsCents: 0n,
      tickets: [
        {
          betId: "123e4567-e89b-42d3-a456-426614174020",
          mode: "u2pick",
          question: "Rain today?",
          choice: "Yes",
          loseCents: -300n,
          winCents: 450n,
        },
        {
          betId: "123e4567-e89b-42d3-a456-426614174021",
          mode: "jackblack",
          question: "Jackblack",
          loseCents: -800n,
          winCents: 800n,
        },
      ],
    });
    wrap(
      <BalanceDialog
        tableId={table.id}
        memberId={friend}
        betsKey={["backend-tables", me.id, table.id, "bets"]}
        onOpenChange={() => {}}
      />,
    );
    const dialog = within(await screen.findByRole("dialog"));
    expect(await dialog.findByText("Rain today?")).toBeInTheDocument();
    expect(getMemberBalance).toHaveBeenCalledWith(table.id, friend, expect.anything());
    expect(dialog.getByText("Win?")).toBeInTheDocument();
    // Nothing checked: the what-if is the points, every ticket at its loss.
    expect(dialog.getAllByText("89.50")).toHaveLength(2);
    expect(dialog.getByText("Worst case")).toBeInTheDocument();

    fireEvent.click(dialog.getByLabelText("Rain today?: wins"));
    expect(dialog.getByText("89.50")).toBeInTheDocument();
    expect(dialog.getByText("97.00")).toBeInTheDocument();
    expect(dialog.getByText("+4.50")).toBeInTheDocument();

    fireEvent.click(dialog.getByRole("button", { name: "All win" }));
    expect(dialog.getByText("If all win")).toBeInTheDocument();
    expect(dialog.getByText("113.00")).toBeInTheDocument();
    expect(dialog.getByText("Best case")).toBeInTheDocument();
    expect(dialog.getByRole("button", { name: "All win" })).toBeDisabled();

    fireEvent.click(dialog.getByRole("button", { name: "All lose" }));
    expect(dialog.getAllByText("89.50")).toHaveLength(2);
    expect(dialog.getByRole("button", { name: "All lose" })).toBeDisabled();
  });
});

describe("the felt's rail", () => {
  const ticket = (id: string, question: string, participantIds: string[], at: number) =>
    ({
      ...(baseBet as Bet),
      id,
      tableId: table.id,
      question,
      participantIds,
      proposerId: participantIds[0] ?? me.id,
      createdAt: new Date(Date.UTC(2026, 11, 8, 12, 0, at)).toISOString(),
    }) as Bet;
  const food = ticket(
    "123e4567-e89b-42d3-a456-426614174201",
    "Who orders food first?",
    [friend],
    2,
  );
  const mvp = ticket("123e4567-e89b-42d3-a456-426614174202", "Who is MVP?", [me.id], 1);

  it("lists bets newest first, and search finds them by question or by who's in", async () => {
    vi.mocked(getProfile).mockResolvedValue({ id: friend, username: "pal", hue: 2 });
    const onFocus = vi.fn();
    const onDetails = vi.fn();
    wrap(
      <Felt
        table={table}
        bets={[food, mvp]}
        focused={food}
        onFocus={onFocus}
        onDetails={onDetails}
        onOpenOthers={() => {}}
        onSelectUser={() => {}}
        onPropose={() => {}}
        proposeBlock={null}
        onOpenTicket={() => {}}
        joining={false}
        onJoin={() => {}}
        joinDisabled={false}
      />,
    );
    // The circled i after the felt's question opens the bet's details.
    fireEvent.click(screen.getByRole("button", { name: "Details" }));
    expect(onDetails).toHaveBeenCalled();
    const rail = screen.getByRole("toolbar", { name: "Open bets" });
    expect(
      within(rail)
        .getAllByRole("button")
        .map((b) => b.getAttribute("aria-label")),
    ).toEqual(["U2Pick: Who orders food first?", "U2Pick: Who is MVP?"]);
    await screen.findByText("pal");

    fireEvent.click(screen.getByRole("button", { name: "Search tickets" }));
    const box = screen.getByPlaceholderText("Search modes, status, peers, etc");
    const results = () =>
      within(screen.getByRole("region", { name: "Matching tickets" }))
        .queryAllByRole("button")
        .map((b) => b.textContent);
    fireEvent.change(box, { target: { value: "mvp" } });
    expect(results()).toEqual([expect.stringContaining("Who is MVP?")]);
    fireEvent.change(box, { target: { value: "pal" } });
    expect(results()).toEqual([expect.stringContaining("Who orders food first?")]);
    fireEvent.change(box, { target: { value: "nothing like this" } });
    expect(screen.getByText("No tickets match.")).toBeInTheDocument();
    fireEvent.change(box, { target: { value: "u2pick active" } });
    // Grouped: the one you're in first, though it's older; the one you're only watching after it.
    expect(results()).toEqual([
      expect.stringContaining("Who is MVP?"),
      expect.stringContaining("Who orders food first?"),
    ]);
    expect(
      within(screen.getByRole("region", { name: "Matching tickets" }))
        .getAllByRole("heading")
        .map((h) => h.textContent),
    ).toEqual(["Open", "Watching"]);
    fireEvent.click(
      within(screen.getByRole("region", { name: "Matching tickets" })).getByText("Who is MVP?"),
    );
    expect(onFocus).toHaveBeenCalledWith(mvp.id);
    // Picking closes search; the rail was under it all along.
    await waitFor(() =>
      expect(
        screen.queryByPlaceholderText("Search modes, status, peers, etc"),
      ).not.toBeInTheDocument(),
    );

    fireEvent.click(screen.getByRole("button", { name: "Search tickets" }));
    fireEvent.click(screen.getByRole("button", { name: "Close search" }));
    await waitFor(() =>
      expect(screen.queryByRole("region", { name: "Matching tickets" })).not.toBeInTheDocument(),
    );

    // A tap in the search or its results keeps it open; anywhere else closes it.
    fireEvent.click(screen.getByRole("button", { name: "Search tickets" }));
    fireEvent.pointerDown(screen.getByPlaceholderText("Search modes, status, peers, etc"));
    fireEvent.pointerDown(screen.getByRole("region", { name: "Matching tickets" }));
    expect(screen.getByRole("region", { name: "Matching tickets" })).toBeInTheDocument();
    fireEvent.pointerDown(document.body);
    await waitFor(() =>
      expect(screen.queryByRole("region", { name: "Matching tickets" })).not.toBeInTheDocument(),
    );
  });
});
