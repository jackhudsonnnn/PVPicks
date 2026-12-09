import { cn } from "@/lib/utils";

/**
 * A number filling toward its line or target (owner idea, 2026-11-24): a player's stat, a combined score. The label
 * and "now / target" over a bar that turns the win color once it's past the target. Text wraps when it's long.
 */
export function StatBar({
  label,
  current,
  target,
}: {
  label: string;
  current: number;
  target: number;
}) {
  const fill = target > 0 ? Math.min(100, Math.max(0, (current / target) * 100)) : 100;
  return (
    <div className="space-y-1">
      <p className="flex flex-wrap items-baseline justify-between gap-x-3 text-xs font-semibold">
        <span>{label}</span>
        <span>
          <span className="scoreboard text-sm">{current}</span>
          <span className="text-muted-foreground"> / {target}</span>
        </span>
      </p>
      <div
        className="h-1.5 overflow-hidden rounded-full bg-foreground/15"
        role="meter"
        aria-label={label}
        aria-valuemin={0}
        aria-valuemax={target}
        aria-valuenow={current}
      >
        <div
          className={cn(
            "h-full rounded-full transition-[width] duration-700",
            current > target ? "bg-win" : "bg-primary",
          )}
          style={{ width: `${fill}%` }}
        />
      </div>
    </div>
  );
}
