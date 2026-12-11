import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { type User, PersonAvatar, usePerson } from "@/features/people";
import { signed } from "@/features/bets/cards";
import { useNow } from "@/lib/use-now";
import { formatClock } from "@/features/bets/ticket-model";
import { formatCents } from "@/lib/money";
import { DrainRing } from "@/features/bets/components/widgets/drain-ring";

/**
 * The play area both card-game tickets (Jackblack, Hold'em) share (owner decisions, 2026-11-23), inside the ticket's
 * frame (`TicketFrame`): the same fixed regions in every phase, so the card keeps its height from the join window to
 * the final standings. Anything wider scrolls sideways (`PlayRow`), never down. It sits on the ticket's paper, with
 * only the table row on a small patch of the table's felt (owner decisions, 2026-12-09).
 */

/**
 * The play area's four regions, each a fixed height: the table (the dealer's hand or the board, with the deck), a row of
 * people (seats, players, results or standings, scrolling sideways), one status line, and the controls (an empty
 * bar when there's nothing to press). `takeover` replaces those last three with one panel of exactly their combined
 * height (Hold'em's raise), so the card never changes height.
 */
export function PlayArea({
  table,
  people,
  status,
  controls,
  takeover,
}: {
  table: ReactNode;
  people: ReactNode;
  status: ReactNode;
  controls?: ReactNode;
  takeover?: ReactNode;
}) {
  return (
    <div className="relative grid gap-2">
      {/* The table on a small patch of the table's felt, so white cards stand out on the paper (owner decision,
          2026-12-09). */}
      <div className="on-felt flex h-[5.5rem] items-center rounded-lg bg-felt px-3 text-foreground shadow-inner">
        {table}
      </div>
      {takeover ? (
        // People (7.5rem) + gap + status (1px rule, 0.5rem padding, 1.25rem line) + gap + controls (2.25rem).
        <div className="h-[calc(12.5rem+1px)] min-w-0 overflow-hidden">{takeover}</div>
      ) : (
        <>
          <div className="h-[7.5rem] min-w-0">{people}</div>
          <div className="border-t border-border pt-2">
            <p
              className="h-5 truncate text-center text-sm font-semibold leading-5 text-foreground"
              aria-live="polite"
            >
              {status}
            </p>
          </div>
          <div className="h-9">{controls}</div>
        </>
      )}
    </div>
  );
}

/** A row that scrolls sideways inside the people region, at its full height. */
export function PlayRow({
  label,
  children,
  className,
}: {
  label: string;
  children: ReactNode;
  className?: string;
}) {
  return (
    <ul
      aria-label={label}
      className={cn(
        "scrollbar-none flex h-full snap-x items-stretch gap-2 overflow-x-auto overflow-y-hidden overscroll-x-contain",
        className,
      )}
    >
      {children}
    </ul>
  );
}

/** A quiet message filling the people region (washed, watching, nobody yet). */
export function PlayNote({ children }: { children: ReactNode }) {
  return (
    <p className="flex h-full items-center justify-center rounded-lg bg-muted px-4 text-center text-xs text-muted-foreground">
      {children}
    </p>
  );
}

/**
 * A ring around a player's avatar that drains as their turn timer runs out (green, then red in the last quarter), so
 * whose clock is running shows at a glance in the people row.
 */
export function TimerRing({ fraction, children }: { fraction: number; children: ReactNode }) {
  return (
    <span className="relative inline-flex items-center justify-center p-1">
      <DrainRing
        share={fraction}
        urgent={fraction <= 0.25}
        thickness={7}
        track
        className="absolute inset-0"
      />
      {children}
    </span>
  );
}

/**
 * The game's outline buttons, shared by the ticket (on paper) and the table's felt: see-through, in whatever colors
 * they sit on (`on-paper`, `on-felt`).
 */
export const GAME_OUTLINE =
  "border-foreground/25 bg-transparent text-foreground hover:bg-foreground/10 hover:text-foreground";

/** What naming and drawing players needs: the viewer and the people cache. */
export interface People {
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
}

/** A player's name, or "You". */
export function PlayerName({ id, user, expire, peopleKey }: People & { id: string }) {
  const person = usePerson(id, user, expire, peopleKey);
  return <>{id === user.id ? "You" : (person?.name ?? "…")}</>;
}

/** A tile in the people row: someone's avatar and name, and a line under it. */
export function Tile({
  id,
  line,
  tone,
  highlight,
  ...people
}: People & {
  id: string;
  line: ReactNode;
  tone?: "win" | "loss" | "muted" | "live";
  highlight?: boolean;
}) {
  return (
    <li
      className={cn(
        "flex w-20 shrink-0 snap-start flex-col items-center justify-center gap-1 rounded-lg border border-border bg-muted p-1.5 text-center",
        highlight && "border-primary/70 bg-primary/10",
      )}
    >
      <PersonAvatar
        id={id}
        size="sm"
        user={people.user}
        expire={people.expire}
        queryKey={people.peopleKey}
      />
      <span className="w-full truncate text-[11px] font-semibold text-foreground">
        <PlayerName id={id} {...people} />
      </span>
      <span
        className={cn(
          "w-full truncate font-mono text-[10px] font-bold uppercase",
          tone === "win"
            ? "text-win"
            : tone === "loss"
              ? "text-loss"
              : tone === "live"
                ? "animate-pulse text-primary"
                : "text-muted-foreground",
        )}
      >
        {line}
      </span>
    </li>
  );
}

/** The people row once a game is over: everyone's total, best first. */
export function Standings({
  totals,
  ...people
}: People & { totals: Record<string, number> | undefined }) {
  const ranked = Object.entries(totals ?? {}).sort(([, a], [, b]) => b - a);
  return (
    <PlayRow label="Standings">
      {ranked.map(([id, cents]) => (
        <Tile
          key={id}
          id={id}
          line={cents === 0 ? "Even" : signed(cents)}
          tone={cents > 0 ? "win" : cents < 0 ? "loss" : "muted"}
          highlight={id === people.user.id}
          {...people}
        />
      ))}
    </PlayRow>
  );
}

/**
 * Joining (or leaving) while the join window is open: one button, so the controls bar keeps its height (why you
 * can't, and what joining holds against your limit, are in the status line and Details). Anyone in can leave before
 * the deal, the proposer included.
 */
export function JoinControls({
  joined,
  disabled,
  onJoin,
  onLeave,
}: {
  joined: boolean;
  disabled: boolean;
  onJoin: () => void;
  onLeave: () => void;
}) {
  return (
    <Button
      size="sm"
      variant={joined ? "outline" : "default"}
      className={cn("h-9 w-full", joined && GAME_OUTLINE)}
      disabled={disabled}
      onClick={joined ? onLeave : onJoin}
    >
      {joined ? "Leave the game" : "Join the game"}
    </Button>
  );
}

/**
 * "Run it back" in a finished card game's controls bar (owner decision, 2026-11-24): the first tap starts the same game
 * again with a 30-second join window; once it's running, others tap to join it. Gone once the rematch is dealt. Shown
 * when the server says you can run it back (`viewerCanRematch`), or to say you're in the running rematch.
 */
export function RunItBack({
  rematch,
  canRun,
  disabled,
  onRun,
}: {
  rematch: { status: string; locksAt: string; joined: boolean } | undefined;
  canRun: boolean;
  disabled: boolean;
  onRun: () => void;
}) {
  const now = useNow(rematch?.status === "ACTIVE");
  const inRematch = rematch?.status === "ACTIVE" && rematch.joined;
  if (!canRun && !inRematch) return null;
  const left = rematch ? Math.max(0, Math.ceil((Date.parse(rematch.locksAt) - now) / 1000)) : 0;
  const label = !rematch
    ? "Run it back"
    : rematch.joined
      ? `You're in the rematch, ${formatClock(left)}`
      : `Join the rematch, ${formatClock(left)} left`;
  return (
    <Button
      size="sm"
      variant={rematch?.joined ? "outline" : "default"}
      className={cn("h-9 w-full", rematch?.joined && GAME_OUTLINE)}
      disabled={disabled || rematch?.joined || (left === 0 && !!rematch)}
      onClick={onRun}
    >
      {label}
    </Button>
  );
}

/** The status line while the join window is open, from where you stand. */
export function joinLine(join: { left: number; joined: boolean; full: boolean; canJoin: boolean }) {
  const clock = formatClock(Math.max(0, join.left));
  if (join.joined)
    return join.left > 0 ? `You're in. Deal in ${clock}.` : "You're in. Dealing now.";
  if (join.full) return "The game is full.";
  if (!join.canJoin) return "You can't bet at this table.";
  return `Not in. Join within ${clock}.`;
}

/** The status line once the game is over: how you came out. */
export function finalLine(totals: Record<string, number> | undefined, userId: string) {
  const mine = totals?.[userId];
  if (mine === undefined) return "Game over.";
  return mine === 0
    ? "You came out even."
    : `You ${mine > 0 ? "won" : "lost"} ${formatCents(Math.abs(mine))}.`;
}
