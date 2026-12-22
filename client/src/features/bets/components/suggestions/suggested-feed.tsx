import { useEffect, useRef } from "react";
import { Check } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { LoadingList, Spinner } from "@/components/loading";
import type { ProposalOptions, SuggestedBet } from "@/features/bets/api";
import type { FilterName, ProposeFilterState } from "@/features/bets/use-propose-filters";
import type { SendState, SuggestedFeed as Feed } from "@/features/bets/use-suggested-feed";
import type { Table } from "@/features/tables";
import { SuggestedTicket } from "./suggested-ticket";

const ANY = "any";
/** Most of a ticket on screen counts as seen (or, for one taller than the screen, most of the screen). */
const SEEN_SHARE = 0.6;
/** The next page loads while this much of the list is still below the screen. */
const PREFETCH_PX = 800;

/**
 * The Propose sheet's For you: the table's suggested bets, best first, a ticket at a time with its send arrow. Three
 * filters (League, Game, Mode, always shown, Any by default) narrow them; the choices are the server's. A sent ticket
 * shrinks to a line with Undo while its toast runs. A ticket's Edit button hands it to the sheet (`onEdit`), which opens
 * its setup; back from there, the list is where it was, at that ticket (`returnTo`). The next page loads before the
 * end; the server's note ends it.
 */
export function SuggestedFeed({
  feed,
  filters,
  table,
  offer,
  scrollRoot,
  onEdit,
  returnTo,
}: {
  feed: Feed;
  /** League, Game and Mode, shared with the bet box (Type a bet). */
  filters: ProposeFilterState;
  table: Table;
  offer: ProposalOptions | undefined;
  /** The sheet's scrolling box, which decides what's on screen. */
  scrollRoot: HTMLElement | null;
  /** A ticket's Edit button: the suggestion, with the wager and window on its chips. */
  onEdit: (item: SuggestedBet, wagerCents: number, windowSec: number) => void;
  /** The ticket last opened for editing: the list comes back scrolled to it. */
  returnTo: string | null;
}) {
  const list = useRef<HTMLDivElement>(null);

  // Back from a ticket's setup: at that ticket again, not the top of the list.
  useEffect(() => {
    if (!returnTo) return;
    // A UUID (the feed's schema checks it), so it needs no escaping in the selector.
    const ticket = list.current?.querySelector(`[data-suggestion="${returnTo}"]`);
    ticket?.scrollIntoView?.({ block: "start" });
  }, [returnTo]);
  const end = useRef<HTMLDivElement>(null);
  const { setOnScreen, loadMore } = feed;

  // Which tickets are on screen, for the time each was seen (quick skips steer the next page).
  useEffect(() => {
    const box = list.current;
    if (!box || !scrollRoot) return;
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          const id = (entry.target as HTMLElement).dataset["suggestion"];
          if (!id) continue;
          const rootHeight = entry.rootBounds?.height ?? Infinity;
          const showing =
            entry.isIntersecting &&
            (entry.intersectionRatio >= SEEN_SHARE ||
              entry.intersectionRect.height >= rootHeight * SEEN_SHARE);
          setOnScreen(id, showing);
        }
      },
      { root: scrollRoot, threshold: [0, SEEN_SHARE, 1] },
    );
    for (const child of Array.from(box.children)) observer.observe(child);
    return () => {
      // What was on screen stops counting when the list redraws; it starts again as it's observed anew.
      for (const child of Array.from(box.children)) {
        const id = (child as HTMLElement).dataset["suggestion"];
        if (id) setOnScreen(id, false);
      }
      observer.disconnect();
    };
  }, [feed.items, scrollRoot, setOnScreen]);

  // The next page, before the list runs out.
  useEffect(() => {
    const marker = end.current;
    if (!marker || !scrollRoot || !feed.more || feed.error) return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) void loadMore();
      },
      { root: scrollRoot, rootMargin: `0px 0px ${PREFETCH_PX}px 0px` },
    );
    observer.observe(marker);
    return () => observer.disconnect();
  }, [scrollRoot, feed.more, feed.error, feed.items.length, loadMore]);

  const steer = "h-8 min-w-0 gap-1 bg-background px-2 text-xs [&>svg]:size-3.5";
  const filter = (
    name: FilterName,
    placeholder: string,
    any: string,
    choices: readonly { id: string; label: string }[],
  ) => {
    const chosen = filters.filters[name];
    const value = chosen?.id ?? ANY;
    // A chosen value stays listed even when this feed doesn't offer it (set in Type a bet, or gone from the latest
    // page), so it can be read and set back.
    const shown =
      !chosen || choices.some((c) => c.id === chosen.id) ? choices : [...choices, chosen];
    return (
      <Select
        value={value}
        onValueChange={(v) => filters.choose(name, shown.find((c) => c.id === v) ?? null)}
      >
        <SelectTrigger className={steer} aria-label={`Suggested ${placeholder.toLowerCase()}`}>
          <SelectValue>{value === ANY ? placeholder : undefined}</SelectValue>
        </SelectTrigger>
        <SelectContent>
          <SelectItem value={ANY}>{any}</SelectItem>
          {shown.map((c) => (
            <SelectItem key={c.id} value={c.id}>
              {c.label}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    );
  };

  const firstLoad = feed.items.length === 0 && feed.more && !feed.error;
  return (
    <div className="space-y-3">
      <div className="grid snap-start scroll-mt-5 grid-cols-3 gap-1.5">
        {filter("league", "League", "Any league", feed.choices.leagues)}
        {filter("game", "Game", "Any game", feed.choices.games)}
        {filter("mode", "Mode", "Any mode", feed.choices.modes)}
      </div>

      <div ref={list} className="space-y-3">
        {feed.items.map((item) => {
          const sent = feed.sends.get(item.suggestionId);
          return (
            <div
              key={item.suggestionId}
              data-suggestion={item.suggestionId}
              className="snap-start scroll-mt-5"
            >
              {sent ? (
                <SentRow table={table} state={sent} onUndo={() => feed.undo(item.suggestionId)} />
              ) : (
                <SuggestedTicket
                  item={item}
                  table={table}
                  offer={offer}
                  canSend={feed.canSend}
                  onSend={(intent) => feed.send(item.suggestionId, intent)}
                  onEdit={(wagerCents, windowSec) => onEdit(item, wagerCents, windowSec)}
                />
              )}
            </div>
          );
        })}
      </div>

      {firstLoad ? (
        <LoadingList label="Loading suggested bets" rows={2} rowClassName="h-56" />
      ) : feed.error ? (
        <div className="space-y-2 py-2 text-center">
          <p className="text-sm text-muted-foreground">{feed.error}</p>
          <Button variant="outline" size="sm" onClick={() => void loadMore()}>
            Try again
          </Button>
        </div>
      ) : feed.loading ? (
        <div
          role="status"
          aria-label="Loading more suggested bets"
          className="flex justify-center py-3"
        >
          <Spinner className="size-5 text-muted-foreground" />
        </div>
      ) : (
        !feed.more &&
        feed.note && <p className="py-2 text-center text-sm text-muted-foreground">{feed.note}</p>
      )}
      <div ref={end} aria-hidden className="h-px" />
    </div>
  );
}

/** A sent suggestion: one line where its ticket was, with Undo until it's proposed. */
function SentRow({ table, state, onUndo }: { table: Table; state: SendState; onUndo: () => void }) {
  return (
    <div className="flex min-h-12 items-center justify-between gap-2 rounded-xl border border-dashed px-4 py-2 text-sm text-muted-foreground">
      <span className="flex min-w-0 items-center gap-2">
        <Check aria-hidden className="size-4 shrink-0" />
        <span className="truncate">Sent to {table.name}.</span>
      </span>
      {state === "waiting" && (
        <Button variant="ghost" size="sm" onClick={onUndo}>
          Undo
        </Button>
      )}
    </div>
  );
}
