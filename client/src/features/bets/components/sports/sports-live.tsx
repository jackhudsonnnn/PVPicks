import type { ComponentType } from "react";
import type { Bet, LiveRow } from "@/features/bets/api";
import { useBetLiveStats } from "@/features/bets/live-stats";
import type { SportsMode } from "@/features/bets/sports-model";
import { MarginLine } from "@/features/bets/components/widgets/margin-line";
import { StatBar } from "@/features/bets/components/widgets/stat-bar";

/**
 * A locked sports bet's sweat (owner idea, 2026-11-24): how the numbers it follows are doing right now, on its ticket
 * and in the middle of the felt alike. Each mode picks the widgets its numbers are drawn with (`SPORTS_LIVE`);
 * the numbers come from the server (`useBetLiveStats`).
 */

/** Draws a bet's live numbers. */
type LiveView = ComponentType<{ rows: LiveRow[] }>;

/** Every number that has a line or target, filling toward it. */
function StatBars({ rows }: { rows: LiveRow[] }) {
  return (
    <div className="space-y-2">
      {rows.flatMap((row) =>
        row.target === null
          ? []
          : [
              <StatBar
                key={row.label}
                label={row.label}
                current={row.current ?? 0}
                target={row.target}
              />,
            ],
      )}
    </div>
  );
}

/** The home margin against the spread. */
function SpreadMargin({ rows }: { rows: LiveRow[] }) {
  const row = rows[0]!;
  return (
    <MarginLine
      team={row.label.replace(/ margin$/, "")}
      margin={row.current ?? 0}
      spread={row.target ?? 0}
    />
  );
}

/** Which widgets each sports mode's live numbers use; none: nothing to fill (Next Score). */
const SPORTS_LIVE: Record<SportsMode, LiveView | null> = {
  player_props: StatBars,
  king_of_the_hill: StatBars,
  totals: StatBars,
  spreads: SpreadMargin,
  next_score: null,
};

/** A locked sports bet's live numbers, drawn the way its mode says; nothing before lock, after the call or without numbers. */
export function SportsLive({ bet }: { bet: Bet }) {
  const View = SPORTS_LIVE[bet.modeId as SportsMode] ?? null;
  const pending = bet.status === "PENDING" && !!bet.gameId && !!View;
  const live = useBetLiveStats(bet.id, pending);
  if (!pending || !View || !live.data || live.data.rows.length === 0) return null;
  return (
    <section aria-label="Right now">
      <View rows={live.data.rows} />
    </section>
  );
}
