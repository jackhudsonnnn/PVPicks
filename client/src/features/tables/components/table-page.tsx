import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useRouterState } from "@tanstack/react-router";
import { Crown, Info, MessageCircle, Spade, Users } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { cn } from "@/lib/utils";
import { backendErrorMessage } from "@/lib/api-client";
import { getTable, type Table, listTableBalances } from "@/features/tables/api";
import { BalanceDialog } from "./balance-dialog";
import { OthersDialog } from "./others-dialog";
import {
  listTableBets,
  ProposeBetSheet,
  BetTicket,
  PickConfirm,
  useBetActions,
  type Bet,
  proposeBlock,
  rematchToFollow,
  useBet,
  BetDetailsDialog,
  useCanJoin,
  useFeltGameControls,
  joinIntent,
} from "@/features/bets";
import type { User } from "@/features/people";
import { ActionStatus } from "@/components/action-status";
import { AboutPanel, HostPanel } from "./host-panel";
import { ProfileDialog, useSocialActions } from "@/features/social";
import { TableChat } from "@/features/chat";
import { Felt } from "./felt";
import { PeersPanel } from "./peers";
import { userKey } from "@/lib/query-keys";
import { useRealtimeFeed } from "@/lib/realtime";
import { tableBetsFeed, tableViewFeed } from "@/lib/realtime-connection";
import { arrangeSeats, leavesFeltAt, openBets } from "@/features/tables/seating";
import { useFeltFocus } from "@/features/tables/felt-focus";
import { useTableActions } from "@/features/tables/actions";
import { useExpireOnUnauthorized } from "@/lib/use-session-expiry";
import { LoadingPage } from "@/components/loading";

type TabId = "table" | "chat" | "peers" | "host" | "about";

const TABS = [
  { id: "table", label: "Table", icon: Spade },
  { id: "chat", label: "Chat", icon: MessageCircle },
  { id: "peers", label: "Peers", icon: Users },
  { id: "host", label: "Host", icon: Crown },
  { id: "about", label: "About", icon: Info },
] as const;

/** Loads the table, then lays out the felt and its side panel. */
export function TablePage({
  user,
  tableId,
  expire,
}: {
  user: User;
  tableId: string;
  expire: () => void;
}) {
  const queryClient = useQueryClient();
  const key = userKey(user.id, tableId);
  const query = useQuery({
    queryKey: key,
    queryFn: ({ signal }) => getTable(tableId, signal),
    retry: false,
  });
  // Only the table itself; its bets and chat have their own feeds.
  useRealtimeFeed(tableViewFeed(tableId), (event) => {
    if (event.type === "table.changed")
      void queryClient.invalidateQueries({ queryKey: key, exact: true });
  });
  useExpireOnUnauthorized([query.error], expire);

  if (query.isPending) return <LoadingPage label="Loading table" />;
  if (query.isError) {
    return (
      <div className="mx-auto max-w-md space-y-3 px-4 py-20 text-center">
        <h1 className="font-display text-4xl font-black uppercase">Table unavailable</h1>
        <p role="alert">{backendErrorMessage(query.error)}</p>
        <div className="flex justify-center gap-2">
          <Button variant="outline" onClick={() => void query.refetch()}>
            Try again
          </Button>
          <Button asChild>
            <Link to="/">Back home</Link>
          </Button>
        </div>
      </div>
    );
  }
  return <TableLayout user={user} table={query.data} expire={expire} />;
}

function TableLayout({ user, table, expire }: { user: User; table: Table; expire: () => void }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const peopleKey = userKey(user.id, "people");
  const betsKey = userKey(user.id, table.id, "bets");
  const search = useRouterState({
    select: (state) =>
      state.location.search as
        | { tab?: string; profile?: string; resend?: string; game?: string; bet?: string }
        | undefined,
  });
  const requestedTab = search?.tab;
  const requestedProfile = search?.profile;
  // "Resend" on a finished ticket (here, on Home or on Tickets) links here with ?resend=<betId>.
  const requestedResend = search?.resend ?? null;
  // A table on the game page links here with ?game=<game id>: propose on that game.
  const requestedGame = search?.game ?? null;
  // A ticket's table name links here with ?bet=<betId>: that bet on the felt.
  const requestedBet = search?.bet ?? null;
  const [tab, setTab] = useState<TabId>(requestedTab === "peers" ? "peers" : "table");
  const [openId, setOpenId] = useState<string | null>(null);
  const [proposing, setProposing] = useState(false);
  const [profileId, setProfileId] = useState<string | null>(null);
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [balanceId, setBalanceId] = useState<string | null>(null);
  // A ticket's player avatars link here with ?tab=peers, even from this page's own ticket dialog.
  useEffect(() => {
    if (requestedTab !== "peers") return;
    setTab("peers");
    setOpenId(null);
  }, [requestedTab]);
  // A ticket's proposer avatar links here with ?profile=<id>, even from this page's own ticket dialog.
  // (also from a player's picture in Details, so the profile isn't stacked under a ticket or its Details).
  useEffect(() => {
    if (!requestedProfile) return;
    setProfileId(requestedProfile);
    setOpenId(null);
    setDetailsOpen(false);
  }, [requestedProfile]);
  // Switching tabs or closing the profile yourself drops the search, so the same link works again next time.
  const clearSearch = () => {
    if (requestedTab || requestedProfile || requestedResend || requestedGame || requestedBet)
      void navigate({ to: "/tables/$tableId", params: { tableId: table.id }, replace: true });
  };
  const chooseTab = (next: TabId) => {
    setTab(next);
    clearSearch();
  };

  const bets = useQuery({
    queryKey: betsKey,
    queryFn: ({ signal }) => listTableBets(table.id, signal),
    retry: false,
  });
  // Under the bets key, so every bet change (lock, result, points settlement) refreshes balances too.
  const balances = useQuery({
    queryKey: [...betsKey, "balances"],
    queryFn: ({ signal }) => listTableBalances(table.id, signal),
    retry: false,
  });
  useRealtimeFeed(tableBetsFeed(table.id), () => {
    void queryClient.invalidateQueries({ queryKey: betsKey });
  });
  const unauthorized = useExpireOnUnauthorized([bets.error, balances.error], expire);

  const betActions = useBetActions(
    user.id,
    async () => {
      await queryClient.invalidateQueries({ queryKey: userKey(user.id) });
    },
    expire,
  );
  // One instance per table page, so every members and settings control shares its pending state.
  const tableActions = useTableActions(
    user.id,
    async (intent) => {
      if (intent?.kind === "delete") {
        await queryClient.invalidateQueries({ queryKey: userKey(user.id, "list") });
        void navigate({ to: "/" });
        return;
      }
      await queryClient.invalidateQueries({ queryKey: userKey(user.id) });
    },
    expire,
  );

  // One social-actions instance for the page: reports and blocks from chat and profiles share its retry state.
  const socialActions = useSocialActions(
    user.id,
    async () => {
      await queryClient.invalidateQueries({ queryKey: userKey(user.id) });
    },
    expire,
  );
  // Re-render when a finished bet's result beat ends, so it leaves the felt.
  const feltNow = useFeltClock(bets.data);
  const deck = openBets(bets.data ?? [], feltNow);
  // The felt's bet: steady while others come and go, remembered across visits, yours when you propose one.
  const { focused, setFocusId } = useFeltFocus(table.id, user.id, deck, bets.data !== undefined);
  // A bet opened from chat or a profile opens its ticket; one still on the felt is also brought to the front there.
  const openBet = (id: string) => {
    if (deck.some((b) => b.id === id)) {
      setFocusId(id);
      setTab("table");
      setProfileId(null);
    }
    setOpenId(id);
  };
  // ?bet=<id> brings that bet to the felt once the bets are in (a bet no longer on the felt leaves the felt as it was),
  // then drops the search so the felt can move on and the same link works again.
  const betsLoaded = bets.data !== undefined;
  const handledBet = useRef<string | null>(null);
  useEffect(() => {
    if (!requestedBet) handledBet.current = null;
    if (!requestedBet || !betsLoaded || handledBet.current === requestedBet) return;
    handledBet.current = requestedBet;
    if (deck.some((b) => b.id === requestedBet)) {
      setFocusId(requestedBet);
      setTab("table");
    }
    void navigate({ to: "/tables/$tableId", params: { tableId: table.id }, replace: true });
  }, [requestedBet, betsLoaded, deck, setFocusId, navigate, table.id]);
  const hosting = table.hostIds.includes(user.id);
  const block = proposeBlock(table, user.id);
  // Live bets come from the list; older ones (opened from chat or a profile) are fetched.
  const opened = useBet(user.id, table.id, openId, bets.data, expire);
  // Run it back: the open ticket (and the felt) moves on to a rematch you're in, without closing anything.
  const follow = rematchToFollow(opened);
  useEffect(() => {
    if (!follow) return;
    setOpenId(follow);
    setFocusId(follow);
  }, [follow, setFocusId]);
  const resending = useBet(user.id, table.id, requestedResend, bets.data, expire);
  useEffect(() => {
    if (!resending) return;
    setOpenId(null);
    setProposing(true);
  }, [resending]);
  useEffect(() => {
    if (!requestedGame) return;
    setOpenId(null);
    setProposing(true);
  }, [requestedGame]);
  // You sit at the focused bet with Join while you can still join it: a card game takes your seat right there, a pick
  // bet opens its ticket to pick a side (owner decision, 2026-12-08).
  const joining = useCanJoin(focused, user, table);
  // A side tapped on the felt asks to confirm it right there, without the ticket (owner decisions, 2026-12-09).
  // Offered while you can join, or switch the side you're on while picks are open.
  const [feltPick, setFeltPick] = useState<string | null>(null);
  const pickable =
    !!focused &&
    !joinIntent(focused) &&
    (joining || (focused.status === "ACTIVE" && !!focused.myPick));
  const pickBusy = betActions.busy || !!betActions.pending || !!betActions.storageError;
  const pickOnFelt = (choice: string) => {
    if (!pickBusy) setFeltPick(choice);
  };
  const join = () => {
    if (!focused) return;
    const intent = joinIntent(focused);
    if (intent) betActions.start(intent);
    else setOpenId(focused.id);
  };
  // While you're playing the focused card game, its ticket's buttons take the felt's bottom row.
  const game = useFeltGameControls(focused, table, user, betActions);
  // "+N others" on the felt: the focused ticket's Details when the felt shows its players, else who didn't fit.
  const { rail, fromBet } = arrangeSeats(table.memberIds, user.id, focused, { joining });
  const [railOpen, setRailOpen] = useState(false);
  const tabs = TABS.filter((t) => (t.id === "host" ? hosting : t.id === "about" ? !hosting : true));
  const sideTabs = tabs.filter((t) => t.id !== "table");
  // Falls back to chat if your host role changes while its tab is open.
  const view: TabId = (tab === "host" && !hosting) || (tab === "about" && hosting) ? "chat" : tab;

  return (
    <div className="flex h-[calc(100dvh-var(--app-top-height)-var(--app-bottom-height))] min-h-0 flex-col overflow-hidden">
      {/* No header bar here (the felt gets the height); the name stays as the page's heading for screen readers. */}
      <h1 className="sr-only">{table.name}</h1>
      <SegmentedTabs
        ariaLabel="Table sections"
        className="shrink-0 rounded-none border-b split:hidden"
        tabs={tabs}
        value={view}
        onChange={chooseTab}
      />

      <div className="flex min-h-0 flex-1">
        <div
          role="region"
          aria-label="Table"
          className={cn(
            "relative min-h-0 min-w-0 flex-1 overflow-hidden px-2 split:block md:px-6",
            view === "table" ? "block" : "hidden",
          )}
        >
          <div className="absolute inset-x-2 top-2 z-20 md:inset-x-8">
            <ActionStatus
              actions={betActions}
              pendingText="A bet action may not have been saved."
              checkText="Check the table's bets and your pick first."
            />
            <ActionStatus
              actions={socialActions}
              pendingText="A report or block may not have been saved."
              checkText="Check your blocks first; reports can be sent again."
            />
            {bets.isError && !unauthorized && (
              <p role="alert" className="rounded-lg border bg-surface p-3 text-sm">
                {backendErrorMessage(bets.error)}{" "}
                <button className="underline" onClick={() => void bets.refetch()}>
                  Try again
                </button>
              </p>
            )}
          </div>
          <Felt
            table={table}
            bets={deck}
            focused={focused}
            onFocus={setFocusId}
            onOpenTicket={() => focused && setOpenId(focused.id)}
            onPick={pickable ? pickOnFelt : undefined}
            onDetails={() => setDetailsOpen(true)}
            joining={joining}
            onJoin={join}
            joinDisabled={betActions.busy || !!betActions.pending || !!betActions.storageError}
            gameControls={game.node}
            raisePanel={game.raise}
            // With a bet's players around the felt, "+n" opens that bet's Details (everyone in it).
            onOpenOthers={() => (fromBet && focused ? setDetailsOpen(true) : setRailOpen(true))}
            onSelectUser={setProfileId}
            onPropose={() => setProposing(true)}
            proposeBlock={block}
            user={user}
            expire={expire}
            peopleKey={peopleKey}
          />
        </div>

        <aside
          className={cn(
            "min-h-0 w-full flex-col bg-sidebar/60 split:flex split:w-[400px] split:shrink-0 split:border-l",
            view !== "table" ? "flex" : "hidden",
          )}
        >
          <SegmentedTabs
            size="sm"
            ariaLabel="Side panel"
            className="hidden rounded-none border-b bg-transparent split:grid"
            tabs={sideTabs}
            value={view === "table" ? "chat" : view}
            onChange={chooseTab}
          />
          {view === "peers" ? (
            <PeersPanel
              table={table}
              balances={balances}
              onSelectUser={setProfileId}
              onSelectBalance={setBalanceId}
              className="flex-1"
              user={user}
              expire={expire}
              peopleKey={peopleKey}
            />
          ) : view === "host" ? (
            <HostPanel
              table={table}
              bets={bets.data}
              balances={balances.data}
              tableActions={tableActions}
              betActions={betActions}
              user={user}
              expire={expire}
              peopleKey={peopleKey}
              className="min-h-0 flex-1"
            />
          ) : view === "about" ? (
            <AboutPanel
              table={table}
              bets={bets.data}
              balances={balances.data}
              tableActions={tableActions}
              betActions={betActions}
              user={user}
              expire={expire}
              peopleKey={peopleKey}
              className="min-h-0 flex-1"
            />
          ) : (
            <TableChat
              user={user}
              table={table}
              expire={expire}
              fill
              onOpenBet={openBet}
              onSelectUser={setProfileId}
              social={socialActions}
            />
          )}
        </aside>
      </div>

      <ProposeBetSheet
        open={proposing}
        onOpenChange={(next) => {
          setProposing(next);
          if (!next) clearSearch();
        }}
        from={resending}
        forGame={requestedGame}
        table={table}
        user={user}
        expire={expire}
        peopleKey={peopleKey}
        actions={betActions}
      />
      <ProfileDialog
        userId={profileId}
        table={table}
        user={user}
        expire={expire}
        peopleKey={peopleKey}
        social={socialActions}
        onOpenBet={openBet}
        onOpenChange={(open) => {
          if (open) return;
          setProfileId(null);
          clearSearch();
        }}
      />
      <OthersDialog
        ids={rail}
        open={railOpen}
        onOpenChange={setRailOpen}
        onSelectUser={(id) => {
          setRailOpen(false);
          setProfileId(id);
        }}
        user={user}
        expire={expire}
        peopleKey={peopleKey}
      />
      {focused && (
        <BetDetailsDialog
          bet={focused}
          table={table}
          user={user}
          expire={expire}
          peopleKey={peopleKey}
          open={detailsOpen}
          onOpenChange={setDetailsOpen}
        />
      )}
      <BalanceDialog
        tableId={table.id}
        memberId={balanceId}
        betsKey={betsKey}
        onOpenChange={(open) => !open && setBalanceId(null)}
        user={user}
        expire={expire}
        peopleKey={peopleKey}
      />
      <Dialog open={!!opened} onOpenChange={(open) => !open && setOpenId(null)}>
        <DialogContent className="max-h-[90dvh] max-w-md overflow-y-auto border-0 bg-transparent p-0 shadow-none">
          <DialogTitle className="sr-only">{opened?.question ?? "Ticket"}</DialogTitle>
          {opened && (
            <BetTicket
              bet={opened}
              table={table}
              user={user}
              expire={expire}
              peopleKey={peopleKey}
              actions={betActions}
              className="max-w-none"
            />
          )}
        </DialogContent>
      </Dialog>
      {focused && (
        <PickConfirm
          bet={focused}
          tableId={table.id}
          choice={feltPick}
          actions={betActions}
          onClose={() => setFeltPick(null)}
        />
      )}
    </div>
  );
}

/**
 * The time the felt's bets are read at: re-reads when the next finished bet's result beat ends, so it leaves the felt
 * without a ticking clock.
 */
function useFeltClock(bets: Bet[] | undefined) {
  const [now, setNow] = useState(() => Date.now());
  const next = (bets ?? [])
    .map(leavesFeltAt)
    .filter((at): at is number => at !== null && at > now)
    .sort((a, b) => a - b)[0];
  useEffect(() => {
    setNow(Date.now());
  }, [bets]);
  useEffect(() => {
    if (next === undefined) return;
    const id = setTimeout(() => setNow(Date.now()), next - Date.now() + 50);
    return () => clearTimeout(id);
  }, [next]);
  return now;
}
