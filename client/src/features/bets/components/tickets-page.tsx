import { useEffect, useRef, useState } from "react";
import { plural } from "@/lib/plural";
import { ArrowUp, Search } from "lucide-react";
import { useInfiniteQuery, useQueries, useQuery } from "@tanstack/react-query";
import { useNavigate, useRouterState } from "@tanstack/react-router";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useDebounced } from "@/lib/use-debounced";
import { cn } from "@/lib/utils";
import { EmptyState } from "@/components/empty-state";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { AnimatedItem, AnimatedList } from "@/components/animated-list";
import { backendErrorMessage } from "@/lib/api-client";
import { getBet, listMyBets, type Bet } from "@/features/bets/api";
import { STATUS_ORDER, STATUSES } from "@/features/bets/statuses";
import { listTables } from "@/features/tables";
import { useUser } from "@/features/people";
import { ActionStatus } from "@/components/action-status";
import { BetTicket } from "./ticket";
import { ticketTab } from "@/features/bets/ticket-tabs";
import { useHeldFeed } from "@/features/bets/held-feed";
import { useBetActions } from "@/features/bets/actions";
import { keys } from "@/lib/query-keys";
import { LoadingList, Spinner } from "@/components/loading";

type Status = Bet["status"];

const TABS = STATUS_ORDER.map((id) => ({ ...STATUSES[id], id }));

/**
 * Every bet at your tables by status, newest first; `?table=` narrows it to one table, and `?bet=` opens that ticket's
 * tab (`?status=`, or looked up when the link doesn't say) scrolled to it: the table's Open ticket, chat and profiles
 * link here. The search box keeps the tab's tickets whose question or players match, searched on the server and paged
 * like the rest.
 */
export function TicketsPage() {
  const user = useUser();
  const navigate = useNavigate();
  const requested = useRouterState({
    select: (state) => (state.location.search as { table?: string } | undefined)?.table,
  });
  const tables = useQuery({
    queryKey: keys.tables(user.id),
    queryFn: ({ signal }) => listTables(signal),
  });
  const tableId = tables.data?.some((t) => t.id === requested) ? requested : undefined;
  const target = useRouterState({
    select: (state) => (state.location.search as { bet?: string } | undefined)?.bet,
  });
  const requestedStatus = useRouterState({
    select: (state) => (state.location.search as { status?: Status } | undefined)?.status,
  });
  const [picked, setTab] = useState<Status>(requestedStatus ?? "ACTIVE");
  // A link without a status (a bet named in chat): its tab is the bet's status, read once.
  const linked = useQuery({
    queryKey: [...keys.tableBets(user.id, requested ?? ""), "bet", target ?? ""],
    queryFn: ({ signal }) => getBet(requested!, target!, signal),
    enabled: !!target && !!requested && !requestedStatus,
  });
  const linkedStatus = linked.data?.status;
  const opened = useRef<string | null>(null);
  if (linkedStatus && target && opened.current !== target) {
    opened.current = target;
    setTab(linkedStatus);
  }
  const [query, setQuery] = useState("");
  const q = useDebounced(query.trim(), 300);
  // One ticket per status says which tabs have any; empty ones are disabled, and if yours empties (your last
  // Active ticket locks) you move to the next one with tickets. Refreshed with the list (same "my-bets" prefix).
  const probes = useQueries({
    queries: STATUS_ORDER.map((status) => ({
      queryKey: keys.myBets(user.id, tableId ?? "all", status, "any"),
      queryFn: ({ signal }: { signal: AbortSignal }) =>
        listMyBets({ status, limit: 1, ...(tableId ? { tableId } : {}) }, signal),
    })),
  });
  const empty = new Set(STATUS_ORDER.filter((_, i) => probes[i]!.data?.items.length === 0));
  const tab = ticketTab(STATUS_ORDER, picked, empty);
  if (tab !== picked) setTab(tab);
  const key = q
    ? keys.myBets(user.id, tableId ?? "all", tab, "search", q)
    : keys.myBets(user.id, tableId ?? "all", tab);
  const bets = useInfiniteQuery({
    queryKey: key,
    queryFn: ({ pageParam, signal }) =>
      listMyBets(
        {
          status: tab,
          ...(tableId ? { tableId } : {}),
          ...(q ? { q } : {}),
          ...(pageParam ? { cursor: pageParam } : {}),
        },
        signal,
      ),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
  const actions = useBetActions();
  const all = bets.data?.pages.flatMap((page) => page.items) ?? [];
  // Scrolled down, the list holds still: new tickets wait behind a pill instead of pushing everything down.
  const { shown, held, showNew } = useHeldFeed(all, key.join(":"));
  const byId = new Map((tables.data ?? []).map((t) => [t.id, t]));
  const flash = useScrollToTicket(
    target,
    shown.map((b) => b.id),
    bets,
  );

  return (
    <div className="space-y-6">
      <div className="space-y-6">
        <h1 className="sr-only">Tickets</h1>
        <SegmentedTabs
          ariaLabel="Ticket status"
          size="sm"
          fitContent
          tabs={TABS.map((t) => ({
            id: t.id,
            label: t.label,
            disabled: t.id !== tab && empty.has(t.id),
          }))}
          value={tab}
          onChange={setTab}
        />
        <div className="relative">
          <Search
            aria-hidden
            className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground"
          />
          <Input
            type="search"
            aria-label="Search tickets"
            placeholder="Search questions or players"
            maxLength={100}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            className="pl-9"
          />
        </div>
        {/* The tab's hint and which table: stacked on phones (filter first, full width), one row on bigger
            screens with the hint on the left and a fixed-width filter on the right. */}
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between sm:gap-6">
          <p className="order-last text-sm text-muted-foreground sm:order-none">
            {TABS.find((t) => t.id === tab)!.hint}
          </p>
          {(tables.data?.length ?? 0) > 1 && (
            <SegmentedTabs
              className="w-full shrink-0 sm:w-64"
              ariaLabel="Filter by table"
              size="sm"
              dropdownOnly
              tabs={[
                { id: "all", label: "All" },
                ...(tables.data ?? []).map((t) => ({ id: t.id, label: t.name })),
              ]}
              value={tableId ?? "all"}
              onChange={(id) => {
                void navigate({
                  to: "/tickets",
                  search: id === "all" ? {} : { table: id },
                  replace: true,
                });
              }}
            />
          )}
        </div>
      </div>
      <ActionStatus
        actions={actions}
        pendingText="A bet action may not have been saved."
        checkText="Check the table's bets and your pick first."
      />
      {bets.isPending ? (
        <LoadingList label="Loading tickets" rows={4} rowClassName="h-28" />
      ) : bets.isError ? (
        <div className="space-y-3">
          <p role="alert">{backendErrorMessage(bets.error)}</p>
          <Button variant="outline" onClick={() => void bets.refetch()}>
            Try again
          </Button>
        </div>
      ) : shown.length === 0 ? (
        <EmptyState boxed>{q ? "No tickets match." : "Nothing here yet."}</EmptyState>
      ) : (
        <div className="space-y-4">
          {held > 0 && (
            // Pinned to the screen, so showing it doesn't move the list.
            <div className="pointer-events-none fixed inset-x-0 top-[calc(var(--app-top-height,3.5rem)+0.75rem)] z-30 flex justify-center nav:left-64">
              <Button
                size="sm"
                className="pointer-events-auto rounded-full shadow-lg"
                onClick={showNew}
              >
                <ArrowUp /> {plural(held, "new ticket")}
              </Button>
            </div>
          )}
          <div className="gap-4 [columns:20rem_2]">
            <AnimatedList key={key.join(":")}>
              {shown.map((bet) => {
                const table = byId.get(bet.tableId);
                return table ? (
                  <AnimatedItem
                    key={bet.id}
                    // Tickets are heavy: no gliding neighbours (measuring them all on each change).
                    layout={false}
                    data-ticket-id={bet.id}
                    className={cn(
                      "mb-4 min-w-0 break-inside-avoid rounded-2xl transition-shadow duration-500",
                      flash === bet.id &&
                        "ring-4 ring-primary ring-offset-2 ring-offset-background",
                    )}
                  >
                    <BetTicket bet={bet} table={table} actions={actions} className="max-w-none" />
                  </AnimatedItem>
                ) : null;
              })}
            </AnimatedList>
          </div>
          {bets.hasNextPage && (
            <Button
              variant="outline"
              className="w-full"
              disabled={bets.isFetchingNextPage}
              onClick={() => void bets.fetchNextPage()}
            >
              {bets.isFetchingNextPage && <Spinner />} Load more
            </Button>
          )}
        </div>
      )}
    </div>
  );
}

/** How many more pages of a tab are read looking for a linked ticket before giving up (it's left at the top). */
const FIND_PAGES = 5;

/**
 * The ticket `?bet=` points at: once it's in the list it's scrolled to the middle of the screen and highlighted for a
 * moment (the id returned). Older tickets are found by loading a few more pages, as Load more would.
 */
function useScrollToTicket(
  target: string | undefined,
  ids: string[],
  pages: {
    hasNextPage: boolean;
    isFetchingNextPage: boolean;
    fetchNextPage: () => Promise<unknown>;
  },
) {
  const [flash, setFlash] = useState<string | null>(null);
  const found = useRef<string | null>(null);
  const loaded = useRef(0);
  const here = !!target && ids.includes(target);
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = pages;
  useEffect(() => {
    if (!target || found.current === target) return;
    if (here) {
      found.current = target;
      const smooth = !window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
      requestAnimationFrame(() =>
        document
          .querySelector(`[data-ticket-id="${target}"]`)
          ?.scrollIntoView?.({ block: "center", behavior: smooth ? "smooth" : "auto" }),
      );
      setFlash(target);
    } else if (hasNextPage && !isFetchingNextPage && loaded.current < FIND_PAGES) {
      loaded.current += 1;
      void fetchNextPage();
    }
  }, [target, here, hasNextPage, isFetchingNextPage, fetchNextPage]);
  useEffect(() => {
    if (!flash) return;
    const timer = setTimeout(() => setFlash(null), 2500);
    return () => clearTimeout(timer);
  }, [flash]);
  return flash;
}
