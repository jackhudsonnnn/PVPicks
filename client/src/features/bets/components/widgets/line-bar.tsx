import { cn } from "@/lib/utils";

/** How many more it takes to pass `line` (a .5 line) or reach it (a whole-number target). */
export function toGo(current: number, line: number) {
  const reach = Number.isInteger(line) ? line : Math.ceil(line);
  return Math.max(0, reach - current);
}

/**
 * A number climbing toward its line or target (the player progress bar): the label and the number, a bar with a tick
 * at the line, and in words how far it has to go, or that it's there. The bar runs a little past the line, so going
 * over shows. `ahead` marks the leader when two race (King Of The Hill).
 */
export function LineBar({
  label,
  current,
  line,
  lineLabel = "Line",
  ahead = false,
}: {
  label: string;
  current: number;
  line: number;
  lineLabel?: string;
  ahead?: boolean;
}) {
  const scale = Math.max(line * 1.15, current * 1.05, 1);
  const fill = Math.min(100, (current / scale) * 100);
  const at = (line / scale) * 100;
  const left = toGo(current, line);
  return (
    <div className="space-y-1.5">
      <p className="flex flex-wrap items-baseline justify-between gap-x-3 text-xs font-semibold">
        <span className="flex min-w-0 items-center gap-1.5">
          <span className="truncate">{label}</span>
          {ahead && (
            <span className="shrink-0 rounded-full bg-primary/15 px-1.5 font-mono text-[9px] font-bold uppercase text-primary">
              Ahead
            </span>
          )}
        </span>
        <span className="scoreboard text-base">{current}</span>
      </p>
      <div
        className="relative h-2 rounded-full bg-foreground/15"
        role="meter"
        aria-label={label}
        aria-valuemin={0}
        aria-valuemax={line}
        aria-valuenow={current}
      >
        <div
          className={cn(
            "h-full rounded-full transition-[width] duration-700",
            left === 0 ? "bg-win" : "bg-primary",
          )}
          style={{ width: `${fill}%` }}
        />
        {/* The line, standing a little above and below the bar. */}
        <span
          aria-hidden
          className="absolute -inset-y-1 w-0.5 -translate-x-1/2 rounded-full bg-foreground"
          style={{ left: `${at}%` }}
        />
      </div>
      <p className="flex justify-between gap-3 font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
        <span className={cn(left === 0 && "text-win")}>
          {left === 0 ? "There" : `${left} to go`}
        </span>
        <span>
          {lineLabel} {line}
        </span>
      </p>
    </div>
  );
}
