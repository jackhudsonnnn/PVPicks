import type { ReactNode } from "react";
import { Link, useRouterState } from "@tanstack/react-router";
import type { Bet } from "@/features/bets/api";

/**
 * The bottom of every ticket (pick modes, sports and card games alike): the table it's at, and the ticket's numbers on
 * the right (Wager and Participants, or Pot after lock; Ante and Participants). The table's name links to the table
 * with this ticket on the felt (if it's still there), unless the ticket is open on that table's own page: there "View more tickets" links to this ticket on the Tickets
 * page instead (its status's tab, filtered to the table). A preview links nowhere.
 */
export function TicketFooter({
  table,
  bet,
  preview,
  stats,
}: {
  table: { id: string; name: string; emoji: string };
  bet: Pick<Bet, "id" | "status">;
  preview: boolean;
  stats: { label: string; value: ReactNode }[];
}) {
  const atTable = useRouterState({
    select: (state) => state.location.pathname === `/tables/${table.id}`,
  });
  return (
    <div className="flex items-center justify-between gap-3 border-t border-ticket-foreground/10 pt-3">
      <p className="flex min-w-0 items-center gap-1.5 text-xs">
        <span
          aria-hidden
          className="flex size-6 shrink-0 items-center justify-center rounded-full bg-ticket-foreground/10 text-sm"
        >
          {table.emoji}
        </span>
        {preview ? (
          <span className="truncate font-semibold text-ticket-foreground">{table.name}</span>
        ) : (
          <Link
            {...(atTable
              ? {
                  to: "/tickets",
                  search: { table: table.id, bet: bet.id, status: bet.status },
                }
              : { to: "/tables/$tableId", params: { tableId: table.id }, search: { bet: bet.id } })}
            className="truncate font-semibold text-ticket-foreground underline underline-offset-2"
          >
            {atTable ? "View more tickets" : table.name}
          </Link>
        )}
      </p>
      <dl className="flex gap-4 text-right font-mono text-[11px] uppercase tracking-wider text-ticket-muted">
        {stats.map((stat) => (
          <div key={stat.label}>
            <dt>{stat.label}</dt>
            <dd className="scoreboard text-base text-ticket-foreground">{stat.value}</dd>
          </div>
        ))}
      </dl>
    </div>
  );
}
