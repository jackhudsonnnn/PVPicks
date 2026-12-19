import { plural } from "@/lib/plural";
import { ChevronLeft, ChevronRight } from "lucide-react";
import { cn } from "@/lib/utils";

const signed = (n: number) => (n > 0 ? `+${n}` : `${n}`);

/** How many of the three arrows light up for a cushion of `flip` points: the safer the cover, the more arrows. */
export function arrowsLit(flip: number) {
  return flip <= 3 ? 1 : flip <= 7 ? 2 : 3;
}

/**
 * Spreads' sweat at a glance: the two sides (away left, home right, as on the scoreboard), the covering side filled in,
 * arrows pointing at it (more of them lit the safer the cover, marching while it holds), and in words how many points
 * the other side needs to cover.
 */
export function CoverArrows({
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
  const homeCovers = margin + spread > 0;
  // A whole-number spread can sit exactly on the margin: a push for now, and one point either way covers.
  const push = margin + spread === 0;
  // The margin it takes for the other side to cover. The home side covers from floor(-spread) + 1 and the away side
  // up to ceil(-spread) - 1 (the same number for a .5 spread; a whole one pushes between them).
  const flip = push
    ? 1
    : homeCovers
      ? margin - (Math.ceil(-spread) - 1)
      : Math.floor(-spread) + 1 - margin;
  const trailing = homeCovers ? away : home;
  const lit = push ? 0 : arrowsLit(flip);
  const Arrow = homeCovers ? ChevronRight : ChevronLeft;
  // Lit arrows sit nearest the covering side.
  const arrows = [0, 1, 2].map((i) => (homeCovers ? i >= 3 - lit : i < lit));
  return (
    <div
      className="space-y-1.5 compact:space-y-0.5"
      role="meter"
      aria-label={
        push
          ? "Even on the spread, 1 point either way covers"
          : `${homeCovers ? home : away} covering, ${trailing} needs ${plural(flip, "point")} to cover`
      }
      aria-valuemin={0}
      aria-valuenow={flip}
    >
      <div className="flex items-center justify-between gap-1">
        <Side team={away} spread={-spread} covering={!homeCovers && !push} />
        <div aria-hidden className="flex shrink-0 items-center justify-center -space-x-2 px-1">
          {arrows.map((on, i) => (
            <Arrow
              key={i}
              strokeWidth={3}
              className={cn(
                "size-6 compact:size-4",
                on ? "text-primary motion-safe:animate-nudge" : "text-foreground/15",
              )}
              // March toward the covering side.
              style={on ? { animationDelay: `${(homeCovers ? i : 2 - i) * 160}ms` } : undefined}
            />
          ))}
        </div>
        <Side team={home} spread={spread} covering={homeCovers} />
      </div>
      {push ? (
        <p className="text-center text-xs font-semibold text-muted-foreground">
          <span className="font-bold text-foreground">Even</span> on the spread:{" "}
          <span className="scoreboard text-sm text-foreground">1</span> point either way covers
        </p>
      ) : (
        <p className="text-center text-xs font-semibold text-muted-foreground">
          <span className="font-bold text-foreground">{trailing}</span> needs{" "}
          <span className="scoreboard text-sm text-foreground">{flip}</span> point
          {flip === 1 ? "" : "s"} to cover
        </p>
      )}
    </div>
  );
}

/** One side's chip: its team and spread, filled in while it covers. */
function Side({ team, spread, covering }: { team: string; spread: number; covering: boolean }) {
  return (
    <div
      className={cn(
        "flex min-w-0 max-w-28 flex-1 basis-0 flex-col items-center whitespace-nowrap rounded-md border px-1.5 py-1 leading-tight compact:py-0.5 transition-colors duration-500",
        covering
          ? "border-primary bg-primary text-primary-foreground"
          : "border-foreground/20 text-muted-foreground",
      )}
    >
      <span className="scoreboard max-w-full truncate text-base">
        {team} {signed(spread)}
      </span>
      {/* Only the covering side says so; the other keeps the space so both chips stay one size. */}
      <span
        aria-hidden={!covering}
        className={cn(
          "font-mono text-[10px] font-bold uppercase tracking-wider compact:hidden",
          !covering && "invisible",
        )}
      >
        Covering
      </span>
    </div>
  );
}
