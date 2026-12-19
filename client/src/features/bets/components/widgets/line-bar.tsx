import { cn } from "@/lib/utils";

/**
 * How many more it takes to pass a line (Over wins above it, so a whole line of 30 needs 31) or to reach a target (30
 * needs 30).
 */
export function toGo(current: number, line: number, kind: "line" | "target" = "line") {
  const mark = kind === "line" ? Math.floor(line) + 1 : Math.ceil(line);
  return Math.max(0, mark - current);
}

/**
 * A number climbing toward its line or target (the player progress bar): "label: number" centred over a bar with a
 * tick at the line, and in words how far it has to go, or that it's there. The bar runs a little past the line, so going
 * over shows.
 */
export function LineBar({
  label,
  current,
  line,
  lineLabel = "Line",
  kind = "line",
}: {
  label: string;
  current: number;
  line: number;
  lineLabel?: string;
  /** A line is passed (Over wins above it); a target is reached. */
  kind?: "line" | "target";
}) {
  const scale = Math.max(line * 1.15, current * 1.05, 1);
  const fill = Math.min(100, (current / scale) * 100);
  const at = (line / scale) * 100;
  const left = toGo(current, line, kind);
  return (
    <div className="space-y-1.5 compact:space-y-1">
      {/* One line centred over the bar, "Darius Kowalski points scored: 11" (owner decision, 2026-12-14). A long
          label gives way before the number does. */}
      <p className="flex min-w-0 items-baseline justify-center text-xs font-semibold compact:text-[11px]">
        <span className="min-w-0 truncate">{label}:</span>
        <span className="ml-1 shrink-0 tabular-nums">
          {current}
          {/* Compact drops the bottom line; the line or target rides after the number. */}
          <span className="hidden text-muted-foreground compact:inline"> / {line}</span>
        </span>
      </p>
      <div
        className="relative h-2 rounded-full bg-foreground/15 compact:h-1.5"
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
