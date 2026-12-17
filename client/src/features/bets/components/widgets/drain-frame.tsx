import { type ReactNode, useLayoutEffect, useRef, useState } from "react";
import { cn } from "@/lib/utils";
import { URGENT_SECONDS } from "@/features/bets/ticket-model";
import { Countdown } from "@/features/bets/components/countdown";

/** Corner radius of the frame, in px. */
const RADIUS = 14;
/** Room either side of the clock where the line breaks, in px. */
const NOTCH_GAP = 6;
/** The least straight top edge either side of the gap, so the line always shows beside the clock, in px. */
const MIN_EDGE = 6;

/**
 * A window counting down as a border that drains around what it's about to close (owner decision, 2026-12-12): a
 * pick bet's sides, or what a card game will deal. The clock sits in a notch in the bottom edge, with an optional
 * short `note` beside it ("3 in"). The line starts at the clock's left and runs clockwise back to its right; as time
 * runs out it empties counter-clockwise back toward the clock, turning red in the last seconds (clock below: owner
 * decision, 2026-12-14). It costs
 * no height of its own, so unlike the ring it used to replace it never has to hide on a short felt. It's never wider
 * than its container (fluid cards inside give way) nor narrower than its clock needs, and centres what it holds.
 */
export function DrainFrame({
  share,
  seconds,
  label,
  note,
  children,
  className,
}: {
  /** What's left of the window, from 1 to 0. */
  share: number;
  seconds: number;
  /** What it counts down to, for screen readers. */
  label: string;
  note?: ReactNode;
  children: ReactNode;
  className?: string | undefined;
}) {
  const box = useRef<HTMLDivElement>(null);
  const notch = useRef<HTMLSpanElement>(null);
  const [size, setSize] = useState({ width: 0, height: 0, notch: 0 });
  useLayoutEffect(() => {
    const frame = box.current;
    const clock = notch.current;
    if (!frame || !clock) return;
    const measure = () =>
      setSize({ width: frame.offsetWidth, height: frame.offsetHeight, notch: clock.offsetWidth });
    measure();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(measure);
    observer.observe(frame);
    observer.observe(clock);
    return () => observer.disconnect();
  }, []);
  const left = Math.min(1, Math.max(0, share));
  const path = framePath(size.width, size.height, size.notch / 2 + NOTCH_GAP);
  const minWidth = size.notch ? size.notch + 2 * (NOTCH_GAP + RADIUS + MIN_EDGE) : undefined;
  return (
    <div
      ref={box}
      style={{ minWidth }}
      className={cn(
        "relative flex w-full min-w-0 max-w-full flex-col items-center px-2.5 pb-3.5 pt-2.5 compact:pb-3",
        className,
      )}
    >
      {path && (
        <svg
          className="pointer-events-none absolute inset-0 size-full overflow-visible"
          aria-hidden
        >
          <path
            d={path}
            pathLength={1}
            strokeWidth={2}
            className="fill-none stroke-foreground/15"
          />
          <path
            d={path}
            pathLength={1}
            strokeWidth={2.5}
            strokeLinecap="round"
            strokeDasharray="1 1"
            strokeDashoffset={1 - left}
            className={cn(
              "fill-none transition-[stroke-dashoffset,stroke] duration-1000 ease-linear",
              seconds <= URGENT_SECONDS ? "stroke-loss" : "stroke-status-active",
            )}
          />
        </svg>
      )}
      <span
        ref={notch}
        className="absolute bottom-0 left-1/2 flex -translate-x-1/2 translate-y-1/2 items-baseline gap-1.5 whitespace-nowrap px-0.5"
      >
        <Countdown seconds={seconds} label={label} className="text-sm leading-none" />
        {note && (
          <span className="font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
            {note}
          </span>
        )}
      </span>
      {children}
    </div>
  );
}

/**
 * A rounded rectangle the size of the frame (inset by half the stroke so it isn't clipped), starting at the left of
 * the bottom-centre gap and running clockwise round to its right. Empty until the frame has been measured.
 */
function framePath(width: number, height: number, halfGap: number) {
  const inset = 1.25;
  const x0 = inset;
  const y0 = inset;
  const x1 = width - inset;
  const y1 = height - inset;
  const r = Math.min(RADIUS, (x1 - x0) / 2, (y1 - y0) / 2);
  const mid = width / 2;
  if (width <= 0 || height <= 0 || mid - halfGap <= x0 + r) return null;
  return [
    `M ${mid - halfGap} ${y1}`,
    `H ${x0 + r}`,
    `A ${r} ${r} 0 0 1 ${x0} ${y1 - r}`,
    `V ${y0 + r}`,
    `A ${r} ${r} 0 0 1 ${x0 + r} ${y0}`,
    `H ${x1 - r}`,
    `A ${r} ${r} 0 0 1 ${x1} ${y0 + r}`,
    `V ${y1 - r}`,
    `A ${r} ${r} 0 0 1 ${x1 - r} ${y1}`,
    `H ${mid + halfGap}`,
  ].join(" ");
}
