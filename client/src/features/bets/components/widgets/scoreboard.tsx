import { cn } from "@/lib/utils";

/**
 * A game's score on one line (owner decisions, 2026-12-09 and 2026-12-10): "108 DAL  6:24  BOS 109", the away team on
 * the left and the home team on the right, mirrored so the names sit by the clock and the scores outside, the clock between them (red while it's live, like the score strip). At the
 * full and compact looks it's a thin dark panel as wide as the stage's other widgets, its scores in scoreboard digits
 * that scale with the felt middle's height (`cqh`, against the felt.tsx middle) so a shorter phone's board gives its
 * room to the question. At the tight look (an SE-class phone) it's only a line of text.
 */
export function Scoreboard({
  away,
  home,
  status,
  live,
}: {
  away: { abbreviation: string; score: number | null };
  home: { abbreviation: string; score: number | null };
  /** "Q3 5:17", "Final", "7:30 PM". */
  status: string;
  live: boolean;
}) {
  return (
    <div
      role="group"
      aria-label={`${away.abbreviation} ${away.score ?? 0} at ${home.abbreviation} ${home.score ?? 0}, ${status}`}
      className="grid w-full max-w-xs grid-cols-[1fr_auto_1fr] items-center gap-2 rounded-lg border border-foreground/15 bg-background/70 px-3 py-1.5 shadow-inner tight:w-auto tight:gap-2 tight:border-0 tight:bg-transparent tight:p-0 tight:shadow-none"
    >
      <Side team={away} away />
      <p
        className={cn(
          "rounded border border-foreground/10 bg-foreground/5 px-1.5 py-0.5 font-mono text-[10px] font-bold uppercase tracking-wider tabular-nums sm:text-xs tight:border-0 tight:bg-transparent tight:p-0 tight:text-xs",
          live ? "text-loss" : "text-muted-foreground",
        )}
      >
        {status}
      </p>
      <Side team={home} />
    </div>
  );
}

/** One team, packed against the clock: its name nearest it, its score outside (the away side reversed). */
function Side({
  team,
  away = false,
}: {
  team: { abbreviation: string; score: number | null };
  away?: boolean;
}) {
  return (
    <div
      aria-hidden
      className={cn(
        "flex items-baseline justify-start gap-1.5 leading-none",
        away && "flex-row-reverse",
      )}
    >
      <span className="font-mono text-[10px] font-bold uppercase tracking-[0.2em] text-muted-foreground tight:text-xs tight:tracking-wider">
        {team.abbreviation}
      </span>
      <span className="scoreboard text-[clamp(1.125rem,6cqh,1.875rem)] tabular-nums text-foreground tight:font-mono tight:text-xs tight:font-bold tight:tracking-normal">
        {team.score ?? 0}
      </span>
    </div>
  );
}
