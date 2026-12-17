import { useEffect, useRef } from "react";
import { cn } from "@/lib/utils";
import { canTakeBets, tickerStatus, type TickerGame } from "./api";

/**
 * Today's games as a single-choice list: the proposal sheet's game picker and the game page's list. Games that can't
 * take bets any more (over or postponed) show greyed and can't be chosen; one can still be the chosen game when a
 * link asked for it. The chosen game is kept in view inside the list without moving the page around it.
 *
 * `layout`: `stack` rows down; `row` cards side by side (scrolls sideways); `page` cards side by side on phones and
 * rows down from `lg`, for a list that sits in its own column on desktop.
 */
export function GameChoices({
  games,
  value,
  onPick,
  layout,
  className,
}: {
  games: TickerGame[];
  value: string | null;
  onPick: (game: TickerGame) => void;
  layout: "stack" | "row" | "page";
  className?: string;
}) {
  const list = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = list.current;
    const picked = el?.querySelector<HTMLElement>('[aria-checked="true"]');
    if (!el || !picked) return;
    const box = el.getBoundingClientRect();
    const item = picked.getBoundingClientRect();
    const left = item.left - box.left;
    const top = item.top - box.top;
    const sideways = left < 0 || left + item.width > el.clientWidth;
    const down = top < 0 || top + item.height > el.clientHeight;
    if (!sideways && !down) return;
    el.scrollBy({
      left: sideways ? left - 8 : 0,
      top: down ? top - 8 : 0,
      behavior: "smooth",
    });
  }, [value, games.length]);
  const card = "w-40 shrink-0 snap-start flex-col items-start gap-1";
  const row = "items-center justify-between";
  return (
    <div
      ref={list}
      role="radiogroup"
      aria-label="Game"
      className={cn(
        "gap-2",
        layout === "stack" && "grid",
        layout === "row" && "flex snap-x overflow-x-auto overscroll-x-contain pb-1.5",
        layout === "page" &&
          "flex snap-x overflow-x-auto overscroll-x-contain pb-1.5 lg:flex-col lg:overflow-y-auto lg:overflow-x-hidden lg:overscroll-y-auto lg:pb-0",
        className,
      )}
    >
      {games.map((g) => {
        const open = canTakeBets(g);
        const started = g.status === "LIVE" || g.status === "FINAL";
        return (
          <button
            key={g.id}
            type="button"
            role="radio"
            aria-checked={g.id === value}
            disabled={!open}
            title={open ? undefined : "This game can't take new bets."}
            onClick={() => onPick(g)}
            className={cn(
              "flex rounded-lg border px-3 py-2.5 text-sm transition-colors",
              layout === "stack"
                ? row
                : layout === "row"
                  ? card
                  : cn(card, "lg:w-auto lg:flex-row lg:items-center lg:justify-between"),
              g.id === value
                ? "border-primary bg-primary/10"
                : "bg-surface enabled:hover:border-muted-foreground",
              !open && "cursor-not-allowed opacity-50",
            )}
          >
            <span className="scoreboard text-lg">
              {g.away.abbreviation} {started && g.away.score}{" "}
              <span className="text-muted-foreground">@</span> {g.home.abbreviation}{" "}
              {started && g.home.score}
            </span>
            <span className="flex items-center gap-2 font-mono text-[11px] text-muted-foreground">
              {g.status === "LIVE" && (
                <span className="size-1.5 animate-pulse-dot rounded-full bg-loss" />
              )}
              {g.dev && (
                <span className="rounded bg-status-pending/20 px-1 font-bold text-status-pending">
                  DEV
                </span>
              )}
              {layout === "page" && (
                <span className="rounded bg-muted px-1 font-bold">{g.league}</span>
              )}
              {tickerStatus(g)}
            </span>
          </button>
        );
      })}
    </div>
  );
}
