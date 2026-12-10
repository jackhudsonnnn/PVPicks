import { cn } from "@/lib/utils";

const signed = (n: number) => (n > 0 ? `+${n}` : `${n}`);

/**
 * The home margin against the spread: a bar centered on the cover point, filling toward the side that's covering, and
 * in words where the game stands and how far it is from flipping.
 */
export function SpreadBar({
  home,
  away,
  margin,
  spread,
}: {
  home: string;
  away: string;
  /** Home score minus away score. */
  margin: number;
  /** The home team's spread. */
  spread: number;
}) {
  const edge = margin + spread;
  const covering = edge > 0;
  const range = Math.max(10, Math.abs(edge) + 2);
  const width = (Math.min(Math.abs(edge), range) / range) * 50;
  // The margin it takes for the other side to cover.
  // Lines end in .5, so the home side covers from floor(-spread) + 1 and stops at ceil(-spread) - 1.
  const flip = covering ? margin - (Math.ceil(-spread) - 1) : Math.floor(-spread) + 1 - margin;
  const game =
    margin === 0 ? "Tied" : margin > 0 ? `${home} up ${margin}` : `${away} up ${-margin}`;
  return (
    <div className="space-y-1.5">
      <p className="flex flex-wrap items-baseline justify-between gap-x-3 text-xs font-semibold">
        <span>{game}</span>
        <span className={cn("text-xs font-bold", covering ? "text-primary" : "text-foreground")}>
          {covering ? `${home} ${signed(spread)} covering` : `${away} ${signed(-spread)} covering`}
        </span>
      </p>
      <div
        className="relative h-2 rounded-full bg-foreground/15"
        role="meter"
        aria-label={`${home} margin against the spread`}
        aria-valuemin={-range}
        aria-valuemax={range}
        aria-valuenow={edge}
      >
        <div
          className={cn(
            "absolute inset-y-0 rounded-full transition-[width,left] duration-700",
            covering ? "bg-primary" : "bg-foreground/60",
          )}
          style={
            covering
              ? { left: "50%", width: `${width}%` }
              : { left: `${50 - width}%`, width: `${width}%` }
          }
        />
        <span
          aria-hidden
          className="absolute -inset-y-1 left-1/2 w-0.5 -translate-x-1/2 rounded-full bg-foreground"
        />
      </div>
      <p className="flex justify-between gap-3 font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
        <span>{away}</span>
        <span>{flip} to flip</span>
        <span>{home}</span>
      </p>
    </div>
  );
}
