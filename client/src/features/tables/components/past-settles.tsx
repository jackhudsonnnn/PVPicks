/**
 * Past settles at a table (domain rules, "Starting points"), in the host's Settle section and in About: every Settle
 * table, newest first. Tapping one opens it over the page, with a back button: its standings as the card showed them,
 * then the tickets it covered, each with every player's result.
 */
import { useState } from "react";
import { ArrowLeft, ChevronRight } from "lucide-react";
import { useInfiniteQuery } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { LoadingList } from "@/components/loading";
import { PageEdge } from "@/components/client-pages";
import { ScrollContainer } from "@/components/scroll-container";
import { backendErrorMessage } from "@/lib/api-client";
import { formatCents } from "@/lib/money";
import { dateTimeLabel } from "@/lib/time";
import { MODES } from "@/features/bets";
import { PersonAvatar, usePerson, useUser } from "@/features/people";
import { listSettleTickets, type PastSettle, type SettleTicket } from "@/features/tables/api";
import { standingsKey, useSettles } from "@/features/tables/standings";
import { PersonLabel } from "./host-panel";
import { ResultAmount } from "./host-settle";

/** The list of past settles; each opens over the page. */
export function PastSettles({ tableId }: { tableId: string }) {
  const user = useUser();
  const query = useSettles(tableId);
  const [open, setOpen] = useState<PastSettle | null>(null);
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  if (query.isPending)
    return <LoadingList label="Loading past settles" rows={2} rowClassName="h-8" />;
  if (query.isError) return <p role="alert">{backendErrorMessage(query.error)}</p>;
  if (items.length === 0) {
    return <p className="text-sm text-muted-foreground">The table hasn't been settled yet.</p>;
  }
  return (
    <>
      <ul className="divide-y">
        {items.map((settle) => {
          const mine = settle.standings.find((line) => line.userId === user.id);
          return (
            <li key={settle.id}>
              <button
                type="button"
                className="flex w-full items-center gap-2.5 py-2 text-left text-sm hover:bg-sidebar/60"
                onClick={() => setOpen(settle)}
              >
                <span className="min-w-0 flex-1">
                  <span className="block font-semibold">{dateTimeLabel(settle.createdAt)}</span>
                  <span className="block text-xs text-muted-foreground">
                    {settle.standings.length} {settle.standings.length === 1 ? "player" : "players"}
                  </span>
                </span>
                {mine && <ResultAmount cents={mine.netCents} />}
                <ChevronRight className="size-4 shrink-0 text-muted-foreground" aria-hidden />
              </button>
            </li>
          );
        })}
      </ul>
      {query.hasNextPage && !query.isFetchingNextPage && (
        <PageEdge onMore={() => void query.fetchNextPage()} label="More past settles" />
      )}
      <Dialog open={open !== null} onOpenChange={(next) => !next && setOpen(null)}>
        <DialogContent className="flex max-h-[85dvh] max-w-md flex-col gap-4">
          {open && <SettleBody tableId={tableId} settle={open} onBack={() => setOpen(null)} />}
        </DialogContent>
      </Dialog>
    </>
  );
}

function SettleBody({
  tableId,
  settle,
  onBack,
}: {
  tableId: string;
  settle: PastSettle;
  onBack: () => void;
}) {
  const user = useUser();
  const host = usePerson(settle.hostId);
  const tickets = useInfiniteQuery({
    queryKey: [...standingsKey(user.id, tableId, "settles"), settle.id, "tickets"],
    queryFn: ({ pageParam, signal }) => listSettleTickets(tableId, settle.id, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
  const items = tickets.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <>
      <DialogHeader>
        <div className="flex items-center gap-2">
          <Button variant="ghost" size="icon" aria-label="Back" onClick={onBack}>
            <ArrowLeft />
          </Button>
          <div className="min-w-0 text-left">
            <DialogTitle>Table settled</DialogTitle>
            <DialogDescription>
              {dateTimeLabel(settle.createdAt)}
              {host ? `, by ${host.name}` : ""}
            </DialogDescription>
          </div>
        </div>
      </DialogHeader>
      <ScrollContainer className="-mx-1 min-h-0 flex-1 px-1">
        <ul className="divide-y">
          {settle.standings.map((line) => (
            <li key={line.userId} className="flex items-center gap-2.5 py-2 text-sm">
              <PersonAvatar id={line.userId} size="xs" />
              <span className="min-w-0 flex-1 break-words">
                <PersonLabel id={line.userId} />
                {(line.departed || line.topUpsCents > 0n) && (
                  <span className="block text-xs text-muted-foreground">
                    {[
                      line.departed === "left"
                        ? "Left"
                        : line.departed === "removed"
                          ? "Removed"
                          : null,
                      line.topUpsCents > 0n ? `topped up ${formatCents(line.topUpsCents)}` : null,
                    ]
                      .filter(Boolean)
                      .join(" · ")}
                  </span>
                )}
              </span>
              <ResultAmount cents={line.netCents} />
            </li>
          ))}
        </ul>
        <h3 className="mt-4 border-t pt-3 font-mono text-[10px] font-bold uppercase tracking-widest text-muted-foreground">
          Tickets
        </h3>
        {tickets.isPending ? (
          <LoadingList label="Loading tickets" rows={3} rowClassName="h-12" />
        ) : tickets.isError ? (
          <p role="alert" className="text-sm">
            {backendErrorMessage(tickets.error)}
          </p>
        ) : items.length === 0 ? (
          <p className="py-2 text-sm text-muted-foreground">No tickets with points in this one.</p>
        ) : (
          <>
            <ul className="divide-y">
              {items.map((ticket) => (
                <TicketRow key={ticket.betId} ticket={ticket} />
              ))}
            </ul>
            {tickets.hasNextPage && !tickets.isFetchingNextPage && (
              <PageEdge onMore={() => void tickets.fetchNextPage()} label="More tickets" />
            )}
          </>
        )}
      </ScrollContainer>
    </>
  );
}

/** One ticket: what it asked, how it ended, and each player's result. */
function TicketRow({ ticket }: { ticket: SettleTicket }) {
  const mode = MODES.find((m) => m.id === ticket.mode)?.name ?? ticket.mode;
  return (
    <li className="space-y-1.5 py-2.5 text-sm">
      <p className="break-words font-semibold leading-snug">{ticket.question}</p>
      <p className="font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
        {mode}
        {ticket.winningChoice ? ` · ${ticket.winningChoice}` : ""}
      </p>
      <ul className="flex flex-wrap gap-x-3 gap-y-1">
        {ticket.results.map((result) => (
          <li key={result.userId} className="flex items-center gap-1.5 text-xs">
            <PersonAvatar id={result.userId} size="xs" />
            <PersonLabel id={result.userId} />
            <ResultAmount cents={result.deltaCents} className="text-xs" />
          </li>
        ))}
      </ul>
    </li>
  );
}
