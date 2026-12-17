/** A ticket's countdown to lock: the clock beside the mode name, and the perforation burning down as a fuse. */
import { useEffect } from "react";
import { AnimatePresence, motion, useAnimate, useReducedMotionConfig } from "motion/react";
import { cn } from "@/lib/utils";
import { URGENT_SECONDS, formatClock } from "@/features/bets/ticket-model";

/** The last seconds, each one landing with a small beat. */
const FINAL_SECONDS = 10;

/**
 * A scoreboard clock: only the digits that change roll, like a drum turning over, so a minute's tick moves one
 * digit, not the whole clock. Red for the last 15 seconds and a beat on each of the last 10. At zero it stays 0:00,
 * as every clock in the app does (no switch to a word), and breathes until the server locks the bet. The
 * reduced-motion setting keeps the colors and drops the movement.
 */
export function Countdown({
  seconds,
  label,
  className,
}: {
  seconds: number;
  /** What it counts down to, for screen readers ("Time left to change your pick"). */
  label: string;
  className?: string;
}) {
  const left = Math.max(0, seconds);
  const reduced = useReducedMotionConfig();
  const [scope, animate] = useAnimate<HTMLSpanElement>();
  useEffect(() => {
    if (reduced || !scope.current || left === 0 || left > FINAL_SECONDS) return;
    void animate(scope.current, { scale: [1.18, 1] }, { duration: 0.45, ease: [0.2, 0.9, 0.3, 1] });
  }, [left, reduced, animate, scope]);

  const clock = formatClock(left);
  return (
    <span
      ref={scope}
      role="timer"
      aria-label={label}
      className={cn(
        "scoreboard inline-flex origin-left leading-none transition-colors duration-500",
        left <= URGENT_SECONDS && "text-loss",
        left === 0 && !reduced && "animate-pulse",
        className,
      )}
    >
      <span className="sr-only">{clock}</span>
      <span aria-hidden className="inline-flex">
        {/* Keyed from the right, so "10:00" turning into "9:59" keeps each column in place. */}
        {[...clock].map((ch, i) => (
          <Digit key={clock.length - i} ch={ch} />
        ))}
      </span>
    </span>
  );
}

function Digit({ ch }: { ch: string }) {
  if (!/\d/.test(ch)) return <span>{ch}</span>;
  return (
    <span className="relative inline-block overflow-hidden">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.span
          key={ch}
          className="inline-block"
          initial={{ y: "-70%", opacity: 0 }}
          animate={{ y: 0, opacity: 1 }}
          exit={{ y: "70%", opacity: 0 }}
          transition={{ duration: 0.32, ease: [0.2, 0.8, 0.2, 1] }}
        >
          {ch}
        </motion.span>
      </AnimatePresence>
    </span>
  );
}

/**
 * The ticket's perforation. While picks are open it doubles as a fuse: the lit dashes are the pick window still to
 * run, with a spark at the burning end creeping toward the left notch, green until the last 15 seconds, then red.
 * Without `left` it's the plain tear line.
 */
export function PickFuse({ left, seconds }: { left?: number | null; seconds?: number }) {
  const lit = left ?? null;
  const urgent = seconds !== undefined && seconds <= URGENT_SECONDS;
  return (
    <div className="perforation relative mx-4">
      {lit !== null && lit > 0 && (
        <div
          aria-hidden
          className={cn(
            "fuse absolute inset-y-0 left-0 transition-[width,color] duration-1000 ease-linear",
            urgent ? "text-loss" : "text-status-active",
          )}
          style={{ width: `${lit * 100}%` }}
        >
          <span className="fuse-spark absolute right-0 top-1/2 size-1.5 rounded-full bg-current" />
        </div>
      )}
    </div>
  );
}
