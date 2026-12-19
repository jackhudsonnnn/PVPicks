import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectLabel,
  SelectSeparator,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { cn } from "@/lib/utils";
import { LoadingList } from "@/components/loading";
import { forStat, type GamePlayer, type GamePlayers } from "@/features/sports";
import type { DraftNumber } from "@/features/bets/api";
import { snapTo, suggestionNote, type PlayerMode } from "@/features/bets/sports-model";
import { Section, ValueSlider } from "@/features/bets/components/form-parts";

/**
 * Setup for the player modes: the stat, one or two players from the game (with their current number), and the line
 * (Player Props) or each player's target (King Of The Hill). King Of The Hill gives each player their own stat and
 * target; player 2's follow player 1's until they're changed (`secondStatFollows`, `secondFollows`). The ranges and
 * how many players to pick come from the server's draft (`lineRule`, `targetRules`, `playerCount`).
 */
export function PlayerSetup({
  mode,
  roster,
  stat,
  onStat,
  playerIds,
  onPlayers,
  line,
  lineUnset = false,
  lineSource = null,
  onLine,
  lineRule,
  targetRules = [],
  playerCount,
  second = line,
  onSecond,
  secondFollows = true,
  secondStat = stat,
  onSecondStat,
  secondStatFollows = true,
}: {
  mode: PlayerMode;
  roster: GamePlayers | undefined;
  stat: string | null;
  onStat: (stat: string) => void;
  playerIds: string[];
  onPlayers: (ids: string[]) => void;
  line: number;
  /** Player Props: no line yet (no suggestion, and the proposer hasn't set one). */
  lineUnset?: boolean;
  /** Where the line the form starts with came from (sportsbook lines or the season average); null once set. */
  lineSource?: "lines" | "average" | null;
  onLine: (line: number) => void;
  /** Player Props' line: its range and step (null until a player is picked). */
  lineRule: DraftNumber | null;
  /** King Of The Hill's targets, one per picked player. */
  targetRules?: DraftNumber[];
  /** How many players the mode takes (null while the server's draft loads). */
  playerCount: number | null;
  second?: number;
  onSecond?: (target: number) => void;
  secondFollows?: boolean;
  secondStat?: string | null;
  onSecondStat?: (stat: string) => void;
  secondStatFollows?: boolean;
}) {
  const king = mode === "king_of_the_hill";
  // Each slot's stat: King Of The Hill's second player has their own.
  const statOf = (slot: number) => (king && slot === 1 ? secondStat : stat);
  const chosen = playerIds.flatMap((id) => roster?.players.find((p) => p.id === id) ?? []);
  if (!roster || playerCount === null)
    return <LoadingList label="Loading players" rows={3} rowClassName="h-10" />;
  if (roster.players.length === 0)
    return (
      <p className="text-sm text-muted-foreground">
        No players for this game yet. Pick another game, or try again closer to the start.
      </p>
    );
  const labelOf = (key: string | null) => roster.stats.find((s) => s.key === key)?.label ?? "";
  const statLabel = labelOf(stat);
  const slots = Array.from({ length: playerCount }, (_, i) => i);
  // A player chosen in another slot isn't offered again.
  const free = (slot: number) => (p: GamePlayer) =>
    !playerIds.includes(p.id) || playerIds[slot] === p.id;

  function choose(slot: number, id: string) {
    const next = [...playerIds];
    next[slot] = id;
    onPlayers(next.filter(Boolean));
  }

  function statTabs(value: string | null, onChange: (stat: string) => void, ariaLabel: string) {
    return (
      <SegmentedTabs<string>
        size="sm"
        ariaLabel={ariaLabel}
        tabs={roster!.stats.map((s) => ({ id: s.key, label: s.label }))}
        value={value ?? ""}
        onChange={onChange}
      />
    );
  }

  function playerSelect(slot: number) {
    const key = statOf(slot);
    const label = labelOf(key).toLowerCase();
    // The slot's stat's positions first, by value; everyone else under a divider (sports/roster-order).
    const ordered = forStat(roster!.players, key ?? "");
    const item = (p: GamePlayer) => (
      <SelectItem key={p.id} value={p.id}>
        {/* A long line gives way before the injury tag does. */}
        <span className="flex min-w-0 items-center">
          <span className="min-w-0 truncate">
            {p.name}, {[p.team ?? "?", p.position].filter(Boolean).join(" ")} (
            {key ? (p.stats[key] ?? 0) : 0} {label}
            {key && p.averages?.[key] !== undefined ? `, avg ${p.averages[key]}` : ""})
          </span>
          {p.injury && <InjuryTag status={p.injury} />}
        </span>
      </SelectItem>
    );
    const name = slots.length === 1 ? "Player" : `Player ${slot + 1}`;
    return (
      <Select value={playerIds[slot] ?? ""} onValueChange={(id) => choose(slot, id)}>
        <SelectTrigger className="h-10 min-w-0 bg-surface" aria-label={name}>
          <SelectValue placeholder="Choose a player" />
        </SelectTrigger>
        <SelectContent className="max-w-(--radix-select-content-available-width)">
          {ordered.main.filter(free(slot)).map(item)}
          {ordered.others.some(free(slot)) && (
            <>
              <SelectSeparator />
              <SelectGroup>
                <SelectLabel>Other players</SelectLabel>
                {ordered.others.filter(free(slot)).map(item)}
              </SelectGroup>
            </>
          )}
        </SelectContent>
      </Select>
    );
  }

  /** King Of The Hill: a player's own stat, the player, and their target, together. */
  function kingSlot(slot: number) {
    const rule = targetRules[slot];
    const key = statOf(slot);
    const follows = [
      slot === 1 && secondStatFollows && "stat",
      slot === 1 && secondFollows && "target",
    ].filter(Boolean);
    return (
      <div key={slot} className="mt-3 grid gap-1.5 text-xs font-medium text-muted-foreground">
        {`Player ${slot + 1}`}
        {statTabs(
          key,
          slot === 0 ? onStat : (onSecondStat ?? (() => {})),
          `Player ${slot + 1} stat`,
        )}
        {playerSelect(slot)}
        <div className="mt-1.5 grid gap-1.5">
          {`${chosen[slot]?.name ?? `Player ${slot + 1}`} target (${labelOf(key).toLowerCase()})`}
          {rule ? (
            <ValueSlider
              value={slot === 0 ? line : second}
              step={rule.step}
              min={rule.min}
              max={rule.max}
              label={`Player ${slot + 1} target`}
              sliderMax={Math.max(rule.min, key?.includes("yards") ? 600 : 100)}
              onChange={(v) => (slot === 0 ? onLine : onSecond)?.(snapTo(rule, v))}
            />
          ) : (
            <span className="font-normal">Pick the player to set their target.</span>
          )}
        </div>
        {follows.length > 0 && (
          <span className="font-normal">
            {`Matches player 1's ${follows.join(" and ")} until you change ${follows.length > 1 ? "them" : "it"}.`}
          </span>
        )}
      </div>
    );
  }

  if (king)
    return (
      <Section label="Setup" need={["line", "stat", "players", "targets"]}>
        {slots.map(kingSlot)}
      </Section>
    );

  return (
    <Section label="Setup" need={["line", "stat", "players", "targets"]}>
      <div className="grid gap-1.5 text-xs font-medium text-muted-foreground">
        Stat
        {statTabs(stat, onStat, "Stat")}
      </div>
      <div className="mt-3 grid gap-1.5 text-xs font-medium text-muted-foreground">
        Player
        {playerSelect(0)}
      </div>
      <div className="mt-3 grid gap-1.5 text-xs font-medium text-muted-foreground">
        {statLabel} line
        {lineRule ? (
          <ValueSlider
            value={line}
            step={lineRule.step}
            min={lineRule.min}
            max={lineRule.max}
            label="Stat line"
            placeholder={lineUnset ? "Set a line" : undefined}
            note={suggestionNote(lineSource)}
            // Room for any game: yards run into the hundreds (passing record 554); counting stats stay under 100.
            sliderMax={Math.max(lineRule.min, (stat?.includes("yards") ? 600 : 100) - 0.5)}
            onChange={(v) => onLine(snapTo(lineRule, v))}
          />
        ) : (
          <span className="font-normal">Pick a player to set the line.</span>
        )}
        {chosen[0] && stat && (
          <span className="font-normal">
            Now: {chosen[0].name} {chosen[0].stats[stat] ?? 0} {statLabel.toLowerCase()}. The line
            starts above that.
          </span>
        )}
      </div>
    </Section>
  );
}

const INJURY: Record<NonNullable<GamePlayer["injury"]>, string> = {
  out: "Out",
  doubtful: "Doubtful",
  questionable: "Questionable",
  probable: "Probable",
};

/** A player's injury report beside their name in the picker (they stay pickable). */
function InjuryTag({ status }: { status: NonNullable<GamePlayer["injury"]> }) {
  return (
    <span
      className={cn(
        "ml-1.5 shrink-0 rounded px-1 py-px font-mono text-[10px] font-bold uppercase tracking-wider",
        status === "out" || status === "doubtful"
          ? "bg-loss/15 text-loss"
          : "bg-foreground/10 text-muted-foreground",
      )}
    >
      {INJURY[status]}
    </span>
  );
}
