import type { ReactNode } from "react";
import type { LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";
import type { Bet } from "@/features/bets/api";
import type { TableSummary } from "@/features/tables";
import { MODES } from "@/features/bets/modes";
import {
  EXIT_LABEL,
  exitLeft,
  exitSecondsLeft,
  secondsLeft,
  ticketStatus,
  windowLeft,
} from "@/features/bets/ticket-model";
import { StatusBadge } from "./status-badge";
import { Countdown, PickFuse } from "./countdown";
import { TicketFooter } from "./ticket-footer";

/**
 * Every ticket's frame (pick modes, sports and card games alike): a header with the mode, its status and the clock
 * while it's open, and a line under it (the game's score, who settles it, "Round 2 / 7"); the fuse burning down the
 * window; the mode's own sections; and the footer with the table and the ticket's numbers.
 *
 * The frame owns the spacing (owner decision, 2026-12-09): its sections sit `gap-4` apart and the mode's own parts
 * bring no outer margins. It's the ticket's paper (`on-paper`), so a shared widget drawn here takes paper colors
 * from the theme's own names (foreground, muted, primary, win, loss), the same names that read on the felt.
 */
export function TicketFrame({
  bet,
  table,
  preview,
  now,
  clockLabel,
  subtitle,
  stats,
  className,
  children,
}: {
  bet: Bet;
  table: TableSummary;
  preview: boolean;
  /** The clock the fuse and countdown read (`useNow`, ticking while the ticket's live). */
  now: number;
  /** What the countdown is for: "Time left to change your pick", "Time left to join". */
  clockLabel: string;
  subtitle: ReactNode;
  /** The ticket's numbers in the footer. */
  stats: { label: string; value: ReactNode }[];
  className?: string | undefined;
  children: ReactNode;
}) {
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  const status = ticketStatus(bet);
  // Once picks close, the clock and fuse count down the exit window instead (pick bets only).
  const exit = status === "active" ? exitSecondsLeft(bet, now) : 0;
  const left = exit || secondsLeft(bet, now);
  return (
    <article className={cn("ticket on-paper w-full max-w-md overflow-hidden", className)}>
      <TicketHeader
        icon={mode.icon}
        name={mode.name}
        status={status}
        clock={
          status === "active" ? { seconds: left, label: exit ? EXIT_LABEL : clockLabel } : null
        }
        subtitle={subtitle}
      />
      <PickFuse
        left={
          status === "active" && !preview
            ? exit
              ? exitLeft(bet, now)
              : windowLeft(bet, now)
            : null
        }
        seconds={left}
      />
      <div className="flex flex-col gap-4 p-4">
        {children}
        <TicketFooter table={table} bet={bet} preview={preview} stats={stats} />
      </div>
    </article>
  );
}

/** The mode's icon and name, its status and clock beside it, and a line under them. */
function TicketHeader({
  icon: Icon,
  name,
  status,
  clock,
  subtitle,
}: {
  icon: LucideIcon;
  name: string;
  status: ReturnType<typeof ticketStatus>;
  clock: { seconds: number; label: string } | null;
  subtitle: ReactNode;
}) {
  return (
    <header className="flex min-h-19 items-center gap-3 px-4 py-3">
      <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-ticket-foreground text-ticket">
        <Icon className="size-5" />
      </span>
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <p className="font-display text-lg font-extrabold uppercase leading-none">{name}</p>
          <StatusBadge status={status} />
          {clock && <Countdown seconds={clock.seconds} label={clock.label} className="text-lg" />}
        </div>
        <p className="mt-1 line-clamp-2 break-words font-mono text-[11px] leading-tight text-ticket-muted">
          {subtitle}
        </p>
      </div>
    </header>
  );
}
