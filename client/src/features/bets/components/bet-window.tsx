import type { ReactNode } from "react";
import { useNow } from "@/lib/use-now";
import type { Bet } from "@/features/bets/api";
import { secondsLeft, windowLeft } from "@/features/bets/ticket-model";
import { WindowRing } from "./widgets/window-ring";

/**
 * A bet's window (picks for a pick bet, joining for a card game) as a draining ring under its hero on the felt,
 * ticking every second (owner decision, 2026-12-09: the same ring for every mode).
 */
export function BetWindow({ bet, label, note }: { bet: Bet; label: string; note?: ReactNode }) {
  const now = useNow(true);
  return (
    <WindowRing
      share={windowLeft(bet, now)}
      seconds={secondsLeft(bet, now)}
      label={label}
      note={note}
    />
  );
}
