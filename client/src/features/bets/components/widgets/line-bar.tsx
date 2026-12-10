import { cn } from "@/lib/utils";

/** How many more it takes to pass `line` (a .5 line) or reach it (a whole-number target). */
export function toGo(current: number, line: number) {
  const reach = Number.isInteger(line) ? line : Math.ceil(line);
  return Math.max(0, reach - current);
}

/**
 * A number climbing toward its line or target (the player progress bar): the label and the number, a bar with a tick
 * at the line, and in words how far it has to go, or that it's there. The bar runs a little past the line, so going
 * over shows.
 */
export function LineBar({
  label,
  current,
  line,
  lineLabel = "Line",
}: {
  label: string;
  current: number;
  line: number;
  lineLabel?: string;
}) {
  const scale = Math.max(line * 1.15, current * 1.05, 1);
  const fill = Math.min(100, (current / scale) * 100);
  const at = (line / scale) * 100;
  const left = toGo(current, line);
  return (
    // Compact (a short felt) puts it on one row: the label, the bar, then the number over its line.
    <div className="space-y-1.5 compact:flex compact:items-center compact:gap-2 compact:space-y-0">
      <p className="flex flex-wrap items-baseline justify-between gap-x-3 text-xs font-semibold compact:contents">
        <span className="min-w-0 truncate compact:order-1 compact:w-2/5 compact:shrink-0 compact:text-[11px]">
          {label}
        </span>
        <span className="scoreboard shrink-0 text-base compact:order-3 compact:text-sm">
          {current}
          {/* Compact drops the bottom line; the line or target rides after the number. */}
          <span className="hidden text-muted-foreground compact:inline"> / {line}</span>
        </span>
      </p>
      <div
        className="relative h-2 rounded-full bg-foreground/15 compact:order-2 compact:h-1.5 compact:flex-1"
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
      <p className="flex justify-between gap-3 font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground compact:hidden">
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
