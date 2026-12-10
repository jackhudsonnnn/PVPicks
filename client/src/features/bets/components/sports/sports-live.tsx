import type { ComponentType } from "react";
import type { Bet, BetLiveStats } from "@/features/bets/api";
import { useBetLiveStats } from "@/features/bets/live-stats";
import type { SportsMode } from "@/features/bets/sports-model";
import { LineBar } from "@/features/bets/components/widgets/line-bar";
import { SpreadBar } from "@/features/bets/components/widgets/spread-bar";

/**
 * A locked sports bet's sweat (owner ideas, 2026-11-24 and 2026-12-09): how the numbers it follows are doing right now,
 * on its ticket and in the middle of the felt alike. Each mode picks the widgets its numbers are drawn with
 * (`SPORTS_LIVE`); the numbers come from the server (`useBetLiveStats`).
 */

/** Draws a bet's live numbers. */
type LiveView = ComponentType<{ live: BetLiveStats }>;

/** Each number climbing toward its line. */
function LineBars({ live }: { live: BetLiveStats }) {
  return (
    <div className="space-y-3">
      {live.rows.flatMap((row) =>
        row.target === null
          ? []
          : [
              <LineBar
                key={row.label}
                label={row.label}
                current={row.current ?? 0}
                line={row.target}
                lineLabel={row.targetLabel ?? "Line"}
              />,
            ],
      )}
    </div>
  );
}

/** Two players racing to their own targets, the one closer to theirs marked. */
function Race({ live }: { live: BetLiveStats }) {
  const share = (row: BetLiveStats["rows"][number]) =>
    row.target ? (row.current ?? 0) / row.target : 0;
  const [a, b] = live.rows;
  const leader = a && b && share(a) !== share(b) ? (share(a) > share(b) ? a : b) : undefined;
  return (
    <div className="space-y-3">
      {live.rows.flatMap((row) =>
        row.target === null
          ? []
          : [
              <LineBar
                key={row.label}
                label={row.label}
                current={row.current ?? 0}
                line={row.target}
                lineLabel={row.targetLabel ?? "Target"}
                ahead={row === leader}
              />,
            ],
      )}
    </div>
  );
}

/** The home margin against the spread. */
function Spread({ live }: { live: BetLiveStats }) {
  const row = live.rows[0]!;
  return (
    <SpreadBar
      home={live.home.abbreviation}
      away={live.away.abbreviation}
      margin={row.current ?? 0}
      spread={row.target ?? 0}
    />
  );
}

/** Which widgets each sports mode's live numbers use; none: nothing to fill (Next Score). */
const SPORTS_LIVE: Record<SportsMode, LiveView | null> = {
  player_props: LineBars,
  king_of_the_hill: Race,
  totals: LineBars,
  spreads: Spread,
  next_score: null,
};

/** A locked sports bet's live numbers, drawn the way its mode says; nothing before lock, after the call or without numbers. */
export function SportsLive({ bet }: { bet: Bet }) {
  const View = SPORTS_LIVE[bet.modeId as SportsMode] ?? null;
  const pending = bet.status === "PENDING" && !!bet.gameId && !!View;
  const live = useBetLiveStats(bet.id, pending);
  if (!pending || !View || !live.data || live.data.rows.length === 0) return null;
  return (
    <section aria-label="Right now" className="w-full">
      <View live={live.data} />
    </section>
  );
}
