import { useEffect, useMemo, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useRouterState } from "@tanstack/react-router";
import { Crown, Info, MessageCircle, Spade, Users } from "lucide-react";
import { Button } from "@/components/ui/button";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { cn } from "@/lib/utils";
import { backendErrorMessage, isUnauthorized } from "@/lib/api-client";
import { getTable, type Table, listTableBalances } from "@/features/tables/api";
import { BalanceDialog } from "./balance-dialog";
import { OthersDialog } from "./others-dialog";
import {
  listTableBets,
  ProposeBetSheet,
  PickConfirm,
  useBetActions,
  type Bet,
  rematchToFollow,
  useBet,
  BetDetailsDialog,
  useCanJoin,
  useFeltGameControls,
  joinIntent,
  withSentPick,
  ReportBetContext,
} from "@/features/bets";
import { usePerson, useUser } from "@/features/people";
import type { SocialActions } from "@/features/social";
import { ActionStatus } from "@/components/action-status";
import { AboutPanel, HostPanel } from "./host-panel";
import { standingsKey } from "@/features/tables/standings";
import { ProfileDialog, ReportDialog, useSocialActions } from "@/features/social";
import { TableChat } from "@/features/chat";
import { Felt } from "./felt";
import { PeersPanel } from "./peers";
import { keys } from "@/lib/query-keys";
import { useRealtimeFeed } from "@/lib/realtime";
import { tableBetsFeed, tableViewFeed } from "@/lib/realtime-connection";
import { leavesFeltAt, openBets } from "@/features/tables/seating";
import { useFeltFocus } from "@/features/tables/felt-focus";
import { useTableActions } from "@/features/tables/actions";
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
export function TablePage({ tableId }: { tableId: string }) {
  const user = useUser();
  const queryClient = useQueryClient();
  const key = keys.table(user.id, tableId);
  const query = useQuery({
    queryKey: key,
    queryFn: ({ signal }) => getTable(tableId, signal),
  });
  // Only the table itself; its bets and chat have their own feeds.
  useRealtimeFeed(tableViewFeed(tableId), (event) => {
    if (event.type === "table.changed") {
      void queryClient.invalidateQueries({ queryKey: key, exact: true });
      // A Settle table, a Settled tick or someone leaving changes the standings here.
      void queryClient.invalidateQueries({ queryKey: standingsKey(user.id, tableId) });
    }
  });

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
  return <TableLayout table={query.data} />;
}

function TableLayout({ table }: { table: Table }) {
  const user = useUser();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const betsKey = keys.tableBets(user.id, table.id);
  // Only this page's own search: leaving for another page with a search of its own (Open ticket's /tickets?bet=)
  // renders this one last time, and must not take that ?bet= for its own and navigate back here.
  const search = useRouterState({
    select: (state) =>
      state.location.pathname === `/tables/${table.id}`
        ? (state.location.search as
            | { tab?: string; profile?: string; resend?: string; game?: string; bet?: string }
            | undefined)
        : undefined,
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
  const [proposing, setProposing] = useState(false);
  const [profileId, setProfileId] = useState<string | null>(null);
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [balanceId, setBalanceId] = useState<string | null>(null);
  // A ticket's player avatars link here with ?tab=peers.
  useEffect(() => {
    if (requestedTab !== "peers") return;
    setTab("peers");
  }, [requestedTab]);
  // A ticket's proposer avatar links here with ?profile=<id> (also a player's picture in Details, so the profile isn't
  // stacked under Details).
  useEffect(() => {
    if (!requestedProfile) return;
    setProfileId(requestedProfile);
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
  });
  // Under the bets key, so every bet change (lock, result, top-up, Settle table) refreshes points too.
  const balances = useQuery({
    queryKey: [...betsKey, "balances"],
    queryFn: ({ signal }) => listTableBalances(table.id, signal),
  });
  useRealtimeFeed(tableBetsFeed(table.id), () => {
    void queryClient.invalidateQueries({ queryKey: betsKey });
    // A result or top-up can make Settle table possible (its availability comes with the past settles).
    void queryClient.invalidateQueries({ queryKey: standingsKey(user.id, table.id, "settles") });
  });
  const unauthorized = [bets.error, balances.error].some(isUnauthorized);

  const betActions = useBetActions();
  // One instance per table page, so every members and settings control shares its pending state.
  const tableActions = useTableActions(() => void navigate({ to: "/" }));

  // One social-actions instance for the page: reports and blocks from chat and profiles share its retry state.
  const socialActions = useSocialActions();
  // A bet reported from its Details (someone else's bet at this table).
  const [reportedBet, setReportedBet] = useState<Bet | null>(null);
  // Re-render when a finished bet's result beat ends, so it leaves the felt.
  const feltNow = useFeltClock(bets.data);
  const deck = openBets(bets.data ?? [], feltNow);
  // The felt's bet: steady while others come and go, remembered across visits, yours when you propose one.
  const { focused: focusedBet, setFocusId } = useFeltFocus(
    table.id,
    user.id,
    deck,
    bets.data !== undefined,
  );
  // A pick or clear on its way shows at once (the server's answer, or its refusal, replaces it).
  const sending = betActions.sending;
  const shownDeck = useMemo(() => deck.map((bet) => withSentPick(bet, sending)), [deck, sending]);
  const focused = focusedBet && withSentPick(focusedBet, sending);
  // A ticket lives on the Tickets page: this one, its table's tickets, its status's tab (the page looks the status up
  // when it isn't known here).
  const openTicket = (betId: string, status?: Bet["status"]) =>
    void navigate({
      to: "/tickets",
      search: { table: table.id, bet: betId, ...(status ? { status } : {}) },
    });
  // A bet opened from a profile: one still on the felt comes to the front there, any other opens its ticket.
  const openBet = (id: string) => {
    if (deck.some((b) => b.id === id)) {
      setFocusId(id);
      setTab("table");
      setProfileId(null);
      return;
    }
    openTicket(id, bets.data?.find((b) => b.id === id)?.status);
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
  const hosting = table.hostId === user.id;
  const block = table.betting.proposeReason;
  // Run it back: the felt moves on to a rematch you're in.
  const follow = rematchToFollow(focusedBet);
  useEffect(() => {
    if (follow) setFocusId(follow);
  }, [follow, setFocusId]);
  const resending = useBet(user.id, table.id, requestedResend, bets.data);
  useEffect(() => {
    if (resending) setProposing(true);
  }, [resending]);
  useEffect(() => {
    if (requestedGame) setProposing(true);
  }, [requestedGame]);
  // You sit at the focused bet while you can still join it. A card game's Join bet takes your seat right there; a pick
  // bet has no Join button, since tapping a side on the felt is the join (owner decisions, 2026-12-08, 2026-12-14).
  const joining = useCanJoin(focused);
  // A side tapped on the felt asks to confirm it right there, without the ticket (owner decisions, 2026-12-09).
  // Offered while you can join, or switch, clear or retake your side while picks are open.
  const [feltPick, setFeltPick] = useState<string | null>(null);
  const pickable =
    !!focused &&
    !joinIntent(focused) &&
    // In the bet (a pick, or none after clearing one): your sides stay while picks are open.
    (joining || (focused.status === "ACTIVE" && focused.myParticipation !== "not_joined"));
  const pickBusy = betActions.busy || !!betActions.pending || !!betActions.storageError;
  // Your side again clears it at once, like on the ticket; another side asks to confirm first.
  const pickOnFelt = (choice: string) => {
    if (pickBusy || !focused) return;
    if (choice === focused.myPick)
      betActions.start({ kind: "clear", tableId: table.id, betId: focused.id });
    else setFeltPick(choice);
  };
  const seat = focused ? joinIntent(focused) : null;
  // While you're playing the focused card game, its ticket's buttons take the felt's bottom row.
  const game = useFeltGameControls(focused, table, betActions);
  // "+N others" on the felt: the focused ticket's Details when the felt shows its players, else who didn't fit.
  const [othersIds, setOthersIds] = useState<string[] | null>(null);
  const tabs = TABS.filter((t) => (t.id === "host" ? hosting : t.id === "about" ? !hosting : true));
  const sideTabs = tabs.filter((t) => t.id !== "table");
  // Falls back to chat if your host role changes while its tab is open.
  const view: TabId = (tab === "host" && !hosting) || (tab === "about" && hosting) ? "chat" : tab;

  return (
    <ReportBetContext.Provider value={setReportedBet}>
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
                pendingText="A follow, report or block may not have been saved."
                checkText="Check your follows and blocks first; reports can be sent again."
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
              bets={shownDeck}
              focused={focused}
              onFocus={setFocusId}
              onOpenTicket={() => focused && openTicket(focused.id, focused.status)}
              onPick={pickable ? pickOnFelt : undefined}
              onDetails={() => setDetailsOpen(true)}
              joining={joining}
              onJoin={seat ? () => betActions.start(seat) : undefined}
              joinDisabled={betActions.busy || !!betActions.pending || !!betActions.storageError}
              gameControls={game.node}
              raisePanel={game.raise}
              // With a bet's players around the felt, "+n" opens that bet's Details (everyone in it).
              onOpenOthers={(rail, fromBet) =>
                fromBet && focused ? setDetailsOpen(true) : setOthersIds(rail)
              }
              onSelectUser={setProfileId}
              onPropose={() => setProposing(true)}
              proposeBlock={block}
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
              />
            ) : view === "host" ? (
              <HostPanel
                table={table}
                bets={bets.data}
                balances={balances.data}
                tableActions={tableActions}
                betActions={betActions}
                className="min-h-0 flex-1"
              />
            ) : view === "about" ? (
              <AboutPanel
                table={table}
                bets={bets.data}
                balances={balances.data}
                tableActions={tableActions}
                betActions={betActions}
                className="min-h-0 flex-1"
              />
            ) : (
              <TableChat table={table} fill onSelectUser={setProfileId} social={socialActions} />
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
          actions={betActions}
        />
        <ProfileDialog
          userId={profileId}
          table={table}
          social={socialActions}
          onOpenBet={openBet}
          onOpenChange={(open) => {
            if (open) return;
            setProfileId(null);
            clearSearch();
          }}
        />
        <OthersDialog
          ids={othersIds ?? []}
          open={othersIds !== null}
          onOpenChange={(open) => !open && setOthersIds(null)}
          onSelectUser={(id) => {
            setOthersIds(null);
            setProfileId(id);
          }}
        />
        {focused && (
          <BetDetailsDialog
            bet={focused}
            table={table}
            open={detailsOpen}
            onOpenChange={setDetailsOpen}
          />
        )}
        <BalanceDialog
          tableId={table.id}
          memberId={balanceId}
          betsKey={betsKey}
          onOpenChange={(open) => !open && setBalanceId(null)}
        />
        {focused && (
          <PickConfirm
            bet={focused}
            tableId={table.id}
            choice={feltPick}
            actions={betActions}
            onClose={() => setFeltPick(null)}
          />
        )}
        {reportedBet && (
          <ReportBet
            bet={reportedBet}
            tableId={table.id}
            social={socialActions}
            onClose={() => setReportedBet(null)}
          />
        )}
      </div>
    </ReportBetContext.Provider>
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

/** The report dialog for a bet from its Details: the proposer is reported, with the bet's question and choices. */
function ReportBet({
  bet,
  tableId,
  social,
  onClose,
}: {
  bet: Bet;
  tableId: string;
  social: SocialActions;
  onClose: () => void;
}) {
  const user = useUser();
  const proposer = usePerson(bet.proposerId);
  return (
    <ReportDialog
      userId={bet.proposerId}
      name={proposer?.name ?? "…"}
      viewerId={user.id}
      actions={social}
      context={{ tableId, betId: bet.id, messageText: `Bet: ${bet.question}` }}
      open
      onOpenChange={(open) => !open && onClose()}
    />
  );
}
