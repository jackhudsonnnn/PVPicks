import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { modeReason, type Table } from "@/features/tables";
import { MODES, type ModeDef } from "@/features/bets/modes";
import { LEAGUE_LABELS, LEAGUE_PILLS, type BetLeague } from "@/features/bets/leagues";
import { LevelPill, type ModeLevel } from "./level-pill";

/**
 * The proposal sheet's first step: every mode as a card (or only `modes`, e.g. the sports modes for a game). A mode is
 * pickable when the server says it can be proposed and the table's betting rules allow it (`modeReason`); otherwise
 * the card says the server's reason.
 */
export function ModeGrid({
  modes = MODES,
  table,
  availability,
  leagues,
  levels,
  onPick,
}: {
  modes?: ModeDef[];
  table: Table;
  /** From `useModeAvailability`, loaded with the sheet so it's ready when the grid opens. */
  availability: ReadonlyMap<string, boolean> | undefined;
  /** Each mode's leagues from `GET /modes`, by mode id: its pills. */
  leagues?: ReadonlyMap<string, readonly BetLeague[]>;
  /** Each mode's level from `GET /modes`, by mode id: its level pill. */
  levels?: ReadonlyMap<string, ModeLevel>;
  onPick: (mode: ModeDef) => void;
}) {
  return (
    <div className="grid grid-cols-1 gap-2.5">
      {modes.map((m) => {
        const Icon = m.icon;
        const available = availability?.get(m.id) ?? false;
        const modeBlock = modeReason(table, m.id);
        const off = !available || !!modeBlock;
        return (
          <Button
            variant="outline"
            key={m.id}
            disabled={off}
            onClick={() => onPick(m)}
            className="group flex h-auto flex-col items-stretch gap-2 whitespace-normal rounded-xl border bg-surface p-4 text-left transition-all enabled:hover:border-primary enabled:hover:bg-surface-raised disabled:cursor-not-allowed disabled:opacity-50"
          >
            {/* The icon and the name side by side at one height, the league pills at the end; the level pill and
                the tagline under them. */}
            <span className="flex w-full items-center gap-2.5">
              <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-primary/15 text-primary transition-colors group-hover:bg-primary group-hover:text-primary-foreground">
                <Icon className="size-5" />
              </span>
              <span className="min-w-0 flex-1 font-display text-2xl font-bold uppercase leading-8">
                {m.name}
              </span>
              <span className="flex shrink-0 flex-wrap justify-end gap-1">
                {(leagues?.get(m.id) ?? []).map((league) => (
                  <span
                    key={league}
                    className={cn(
                      "whitespace-nowrap rounded-full border px-2 py-0.5 font-mono text-[10px] font-bold",
                      LEAGUE_PILLS[league],
                    )}
                  >
                    {LEAGUE_LABELS[league]}
                  </span>
                ))}
              </span>
            </span>
            <span className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground">
              {levels?.get(m.id) && <LevelPill level={levels.get(m.id)!} />}
              <span>{!available ? "Coming soon" : (modeBlock ?? m.tagline)}</span>
            </span>
          </Button>
        );
      })}
    </div>
  );
}
