import type { ComponentType } from "react";
import type { Bet, BetLiveStats } from "@/features/bets/api";
import { useBetLiveStats } from "@/features/bets/live-stats";
import type { SportsMode } from "@/features/bets/sports-model";
import { LineBar } from "@/features/bets/components/widgets/line-bar";
import { CoverArrows } from "@/features/bets/components/widgets/cover-arrows";

/**
 * A sports bet's sweat (owner ideas, 2026-11-24 and 2026-12-09): how the numbers it follows are doing right now,
 * on its ticket and in the middle of the felt alike. Each mode picks the widgets its numbers are drawn with
 * (`SPORTS_LIVE`); the numbers come from the server (`useBetLiveStats`).
 */

/** Draws a bet's live numbers. */
type LiveView = ComponentType<{ live: BetLiveStats }>;

/** Each number climbing toward its line or target. */
function LineBars({ live }: { live: BetLiveStats }) {
  return (
    <div className="space-y-3 compact:space-y-1.5 tight:space-y-1">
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
                kind={row.targetLabel === "Target" ? "target" : "line"}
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
    <CoverArrows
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
  king_of_the_hill: LineBars,
  totals: LineBars,
  spreads: Spread,
  next_score: null,
  predict_drive: null,
};

/**
 * How a bet's live numbers are drawn, while picks are open and once locked (owner decision, 2026-12-09: an open
 * ticket shows them too, so you pick knowing where things stand); null after the call, without a game, or for a mode
 * with nothing to fill.
 */
function liveViewOf(bet: Bet): LiveView | null {
  const View = SPORTS_LIVE[bet.modeId as SportsMode] ?? null;
  const open = bet.status === "ACTIVE" || bet.status === "PENDING";
  return open && bet.gameId ? View : null;
}

/** Whether a bet's live numbers are still on their first load (the felt holds its middle until they're in). */
export function useSportsLiveLoading(bet: Bet) {
  return useBetLiveStats(bet.id, !!liveViewOf(bet)).isLoading;
}

/** A sports bet's live numbers, drawn the way its mode says (`liveViewOf`); nothing without numbers. */
export function SportsLive({ bet }: { bet: Bet }) {
  const View = liveViewOf(bet);
  const stats = useBetLiveStats(bet.id, !!View);
  if (!View || !stats.data || stats.data.rows.length === 0) return null;
  return (
    <section aria-label="Right now" className="w-full">
      <View live={stats.data} />
    </section>
  );
}
