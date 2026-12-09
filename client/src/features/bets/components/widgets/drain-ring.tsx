import { cn } from "@/lib/utils";

/**
 * A ring that drains as time runs out, turning red once `urgent`: the pick window on the felt, whose move it is at a
 * seat or a ticket's tile. It fills its box (the caller sizes and places it); `track` draws the empty part faintly,
 * `pulse` breathes while there's no clock to drain.
 */
export function DrainRing({
  share,
  urgent,
  thickness = 6,
  track = false,
  pulse = false,
  className,
}: {
  /** How much is left, 0 to 1. */
  share: number;
  urgent: boolean;
  /** Stroke width, out of the ring's 100-unit box. */
  thickness?: number;
  track?: boolean;
  pulse?: boolean;
  className?: string;
}) {
  const radius = 50 - thickness / 2 - 1;
  const around = 2 * Math.PI * radius;
  const left = Math.min(1, Math.max(0, share));
  return (
    <svg
      viewBox="0 0 100 100"
      className={cn("pointer-events-none -rotate-90", pulse && "animate-pulse", className)}
      aria-hidden
    >
      {track && (
        <circle
          cx="50"
          cy="50"
          r={radius}
          strokeWidth={thickness}
          className="fill-none stroke-foreground/15"
        />
      )}
      <circle
        cx="50"
        cy="50"
        r={radius}
        strokeWidth={thickness}
        strokeLinecap="round"
        strokeDasharray={around}
        strokeDashoffset={around * (1 - left)}
        className={cn(
          "fill-none transition-[stroke-dashoffset,stroke] duration-1000 ease-linear",
          urgent ? "stroke-loss" : "stroke-status-active",
        )}
      />
    </svg>
  );
}
