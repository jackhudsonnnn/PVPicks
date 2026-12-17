import type { ReactNode } from "react";
import { useNow } from "@/lib/use-now";
import type { Bet } from "@/features/bets/api";
import { secondsLeft, windowLeft } from "@/features/bets/ticket-model";
import { DrainFrame } from "./widgets/drain-frame";

/**
 * A bet's window (picks for a pick bet, joining for a card game) as a border draining around what it's about to close,
 * on the felt under its hero, ticking every second: the same frame for every mode (owner decisions, 2026-12-09 and
 * 2026-12-12).
 */
export function BetWindow({
  bet,
  label,
  note,
  children,
  className,
}: {
  bet: Bet;
  label: string;
  note?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  const now = useNow(true);
  return (
    <DrainFrame
      share={windowLeft(bet, now)}
      seconds={secondsLeft(bet, now)}
      label={label}
      note={note}
      className={className}
    >
      {children}
    </DrainFrame>
  );
}
