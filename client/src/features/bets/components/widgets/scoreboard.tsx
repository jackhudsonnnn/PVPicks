import { cn } from "@/lib/utils";

/**
 * A game's score as a small scoreboard (owner decision, 2026-12-09): a dark panel, the away team on the left and the
 * home team on the right, each abbreviation over its score in scoreboard digits, and the clock between them (red
 * while it's live, like the score strip). As wide as the stage's other widgets. On a short felt (`compact:`) it's one
 * line: "DET 0  5:24  DAL 0", and smaller still at the tight look.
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
      className="grid w-full max-w-xs grid-cols-[1fr_auto_1fr] items-center gap-2 rounded-lg border border-foreground/15 bg-background/70 px-3 py-2 shadow-inner compact:py-1 tight:gap-1 tight:px-2 tight:py-0.5"
    >
      <Side team={away} />
      <p
        className={cn(
          "rounded border border-foreground/10 bg-foreground/5 px-1.5 py-0.5 font-mono text-[10px] font-bold uppercase tracking-wider tabular-nums sm:text-xs",
          live ? "text-loss" : "text-muted-foreground",
        )}
      >
        {status}
      </p>
      <Side team={home} />
    </div>
  );
}

function Side({ team }: { team: { abbreviation: string; score: number | null } }) {
  return (
    <div
      aria-hidden
      className="flex flex-col items-center leading-none compact:flex-row compact:items-baseline compact:justify-center compact:gap-1.5"
    >
      <span className="font-mono text-[10px] font-bold uppercase tracking-[0.2em] text-muted-foreground">
        {team.abbreviation}
      </span>
      <span className="scoreboard mt-1 text-3xl tabular-nums text-foreground compact:mt-0 compact:text-xl tight:text-lg sm:text-4xl">
        {team.score ?? 0}
      </span>
    </div>
  );
}
