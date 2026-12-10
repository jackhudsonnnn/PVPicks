import type { ReactNode } from "react";
import { URGENT_SECONDS } from "@/features/bets/ticket-model";
import { Countdown } from "@/features/bets/components/countdown";
import { DrainRing } from "./drain-ring";

/**
 * A window counting down as a ring that drains (red in its last seconds), with the clock inside and an optional short
 * `note` under the clock ("5 in"). The pick window of U2Pick and the sports modes, and a card game's join window.
 */
export function WindowRing({
  share,
  seconds,
  label,
  note,
}: {
  /** What's left of the window, from 1 to 0. */
  share: number;
  seconds: number;
  /** What it counts down to, for screen readers. */
  label: string;
  note?: ReactNode;
}) {
  return (
    <div className="relative size-20 sm:size-24">
      <DrainRing share={share} urgent={seconds <= URGENT_SECONDS} track className="size-full" />
      <span className="absolute inset-0 flex flex-col items-center justify-center">
        <Countdown seconds={seconds} label={label} className="text-lg sm:text-xl" />
        {note && (
          <span className="font-mono text-[9px] font-bold uppercase tracking-wider text-muted-foreground sm:text-[10px]">
            {note}
          </span>
        )}
      </span>
    </div>
  );
}
