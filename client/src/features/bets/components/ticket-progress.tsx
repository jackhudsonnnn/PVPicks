import { cn } from "@/lib/utils";
import type { Bet } from "@/features/bets/api";
import { useBetLiveStats } from "@/features/bets/live-stats";

/**
 * A pending sports ticket's sweat (owner idea, 2026-11-24): how the numbers it follows are doing right now, on the
 * ticket itself rather than only in Details. A bar toward the line or target (Player Props, Totals, King Of The
 * Hill) or the margin against the spread (Spreads). Next Score has
 * nothing to fill, so it shows nothing. Text wraps across the card when it's long.
 */
export function TicketProgress({
  bet,
  onFelt = false,
}: {
  bet: Bet;
  /** The table's felt, not a ticket. */ onFelt?: boolean;
}) {
  const pending = bet.status === "PENDING" && !!bet.gameId && bet.modeId !== "next_score";
  const live = useBetLiveStats(bet.id, pending);
  if (!pending || !live.data || live.data.rows.length === 0) return null;
  const rows = live.data.rows;
  const muted = onFelt ? "text-muted-foreground" : "text-ticket-muted";

  if (bet.modeId === "spreads") {
    const row = rows[0]!;
    const margin = row.current ?? 0;
    const spread = row.target ?? 0;
    const covering = margin + spread > 0;
    const team = row.label.replace(/ margin$/, "");
    return (
      <p aria-label="Right now" className="text-xs font-semibold">
        {team} by <span className="scoreboard text-sm">{margin > 0 ? `+${margin}` : margin}</span>{" "}
        <span className={muted}>
          (spread {spread > 0 ? `+${spread}` : spread}) ·{" "}
          {covering ? `${team} covering` : `${team} not covering`}
        </span>
      </p>
    );
  }

  return (
    <section aria-label="Right now" className="space-y-2">
      {rows
        .filter((row) => row.target !== null)
        .map((row) => {
          const now = row.current ?? 0;
          const target = row.target!;
          const fill = Math.min(100, Math.max(0, (now / target) * 100));
          return (
            <div key={row.label} className="space-y-1">
              <p className="flex flex-wrap items-baseline justify-between gap-x-3 text-xs font-semibold">
                <span>{row.label}</span>
                <span>
                  <span className="scoreboard text-sm">{now}</span>
                  <span className={muted}> / {target}</span>
                </span>
              </p>
              <div
                className={cn(
                  "h-1.5 overflow-hidden rounded-full",
                  onFelt ? "bg-foreground/15" : "bg-ticket-foreground/10",
                )}
              >
                <div
                  className={cn(
                    "h-full rounded-full transition-[width] duration-700",
                    now > target ? "bg-win" : "bg-primary",
                  )}
                  style={{ width: `${fill}%` }}
                />
              </div>
            </div>
          );
        })}
    </section>
  );
}
