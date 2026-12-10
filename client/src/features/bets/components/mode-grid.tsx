import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import type { Table } from "@/features/tables";
import { MODES, type ModeDef } from "@/features/bets/modes";
import {
  holdemBlock,
  sportsModeBlock,
  jackblackBlock,
  u2pickBlock,
} from "@/features/bets/ticket-model";

/** Pill colors by kind (owner decision, 2026-12-09): sports orange, custom blue, card games red. */
const SPORTS = "border-status-pending/30 bg-status-pending/10 text-status-pending";
const NFL = { label: "NFL", className: SPORTS };
const NBA = { label: "NBA", className: SPORTS };
const CUSTOM = { label: "Custom", className: "border-sky-500/30 bg-sky-500/10 text-sky-500" };
const CARD_GAMES = { label: "Card games", className: "border-loss/30 bg-loss/10 text-loss" };

/** A mode's pills: the leagues a sports mode plays on, else what kind of bet it is (owner decision, 2026-12-09). */
function pillsOf(mode: ModeDef) {
  if (mode.custom) return [CUSTOM];
  if (mode.cardGame) return [CARD_GAMES];
  return [NFL, NBA];
}

/**
 * The proposal sheet's first step: every mode as a card (or only `modes`, e.g. the sports modes for a game). A mode is
 * pickable when the server says it can be proposed and this table allows it (`block`, or U2Pick turned off); otherwise
 * the card says why.
 */
export function ModeGrid({
  modes = MODES,
  table,
  userId,
  availability,
  block,
  onPick,
}: {
  modes?: ModeDef[];
  table: Table;
  userId: string;
  /** From `useModeAvailability`, loaded with the sheet so it's ready when the grid opens. */
  availability: ReadonlyMap<string, boolean> | undefined;
  /** Why the viewer can't propose anything here, or null. */
  block: string | null;
  onPick: (mode: ModeDef) => void;
}) {
  return (
    <div className="grid grid-cols-1 gap-2.5">
      {modes.map((m) => {
        const Icon = m.icon;
        const available = availability?.get(m.id) ?? false;
        const modeBlock =
          block ??
          (m.custom
            ? u2pickBlock(table)
            : m.cardGame === "jackblack"
              ? jackblackBlock(table, userId)
              : m.cardGame === "holdem"
                ? holdemBlock(table, userId)
                : sportsModeBlock(table, m.id, m.name));
        const off = !available || !!modeBlock;
        return (
          <Button
            variant="outline"
            key={m.id}
            disabled={off}
            onClick={() => onPick(m)}
            className="group flex h-auto flex-col items-stretch gap-2 whitespace-normal rounded-xl border bg-surface p-4 text-left transition-all enabled:hover:border-primary enabled:hover:bg-surface-raised disabled:cursor-not-allowed disabled:opacity-50"
          >
            {/* The icon and the name side by side at one height, the pills at the end; the tagline under them. */}
            <span className="flex w-full items-center gap-2.5">
              <span className="flex size-8 shrink-0 items-center justify-center rounded-lg bg-primary/15 text-primary transition-colors group-hover:bg-primary group-hover:text-primary-foreground">
                <Icon className="size-5" />
              </span>
              <span className="min-w-0 flex-1 font-display text-2xl font-bold uppercase leading-8">
                {m.name}
              </span>
              <span className="flex shrink-0 flex-wrap justify-end gap-1">
                {pillsOf(m).map((pill) => (
                  <span
                    key={pill.label}
                    className={cn(
                      "whitespace-nowrap rounded-full border px-2 py-0.5 font-mono text-[10px] font-bold",
                      pill.className,
                    )}
                  >
                    {pill.label}
                  </span>
                ))}
              </span>
            </span>
            <span className="block text-sm text-muted-foreground">
              {!available ? "Coming soon" : (modeBlock ?? m.tagline)}
            </span>
          </Button>
        );
      })}
    </div>
  );
}
