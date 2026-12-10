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
    // A slot that gives way when the felt's middle runs out of room (it shrinks before anything else does, down to
    // 3rem); the ring fills its height and the clock scales with it.
    <div className="flex min-h-12 shrink basis-20 justify-center sm:basis-24">
      <div className="relative aspect-square h-full [container-type:size]">
        <DrainRing share={share} urgent={seconds <= URGENT_SECONDS} track className="size-full" />
        <span className="absolute inset-0 flex flex-col items-center justify-center">
          <Countdown seconds={seconds} label={label} className="text-[min(1.25rem,26cqh)]" />
          {note && (
            <span className="font-mono text-[min(10px,13cqh)] font-bold uppercase tracking-wider text-muted-foreground">
              {note}
            </span>
          )}
        </span>
      </div>
    </div>
  );
}
