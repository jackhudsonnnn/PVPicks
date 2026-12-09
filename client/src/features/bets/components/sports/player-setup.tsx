import { useEffect } from "react";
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
import { LoadingList } from "@/components/loading";
import { forStat, type GamePlayer, type GamePlayers } from "@/features/sports";
import { halfLine, playerCount, startingLine, type PlayerMode } from "@/features/bets/sports-model";
import { Section, ValueSlider } from "@/features/bets/components/form-parts";

/**
 * Setup for the player modes: the stat, one or two players from the game (with their current number), and the line
 * (Player Props) or each player's target (King Of The Hill). King Of The Hill gives each player their own stat and
 * target; player 2's follow player 1's until they're changed (`secondStatFollows`, `secondFollows`). The server
 * rechecks everything.
 */
export function PlayerSetup({
  mode,
  roster,
  stat,
  onStat,
  playerIds,
  onPlayers,
  line,
  onLine,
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
  onLine: (line: number) => void;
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
  // The lowest line or target that isn't already reached: just above the player's current number in their stat. It
  // follows them as the game goes on (the roster refreshes), so a bet that would wash at lock can't be proposed.
  const chosen = playerIds.flatMap((id) => roster?.players.find((p) => p.id === id) ?? []);
  const floorOf = (player: GamePlayer | undefined, key: string | null) =>
    !key || !player ? null : startingLine(mode, [player.stats[key] ?? 0]);
  const floor = floorOf(chosen[0], stat);
  const secondFloor = king ? floorOf(chosen[1], secondStat) : null;
  useEffect(() => {
    if (floor !== null && line < floor) onLine(floor);
  }, [floor, line, onLine]);
  useEffect(() => {
    // A target of their own that the player has since passed moves up with them (a following one does already).
    if (!secondFollows && secondFloor !== null && second < secondFloor) onSecond?.(secondFloor);
  }, [secondFollows, secondFloor, second, onSecond]);
  if (!roster) return <LoadingList label="Loading players" rows={3} rowClassName="h-10" />;
  if (roster.players.length === 0)
    return (
      <p className="text-sm text-muted-foreground">
        No players for this game yet. Pick another game, or try again closer to the start.
      </p>
    );
  const labelOf = (key: string | null) => roster.stats.find((s) => s.key === key)?.label ?? "";
  const statLabel = labelOf(stat);
  const slots = Array.from({ length: playerCount(mode) }, (_, i) => i);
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
        {p.position ? `${p.position} · ` : ""}
        {p.name} · {p.team ?? "?"} · {key ? (p.stats[key] ?? 0) : 0} {label}
        {key && p.averages?.[key] !== undefined ? ` · avg ${p.averages[key]}` : ""}
      </SelectItem>
    );
    const name = slots.length === 1 ? "Player" : `Player ${slot + 1}`;
    return (
      <Select value={playerIds[slot] ?? ""} onValueChange={(id) => choose(slot, id)}>
        <SelectTrigger className="h-10 bg-surface" aria-label={name}>
          <SelectValue placeholder="Choose a player" />
        </SelectTrigger>
        <SelectContent>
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
    const own = slot === 0 ? floor : secondFloor;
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
          <ValueSlider
            value={slot === 0 ? line : second}
            // Whole numbers, so a target is never a push.
            step={1}
            min={own ?? 1}
            max={999}
            label={`Player ${slot + 1} target`}
            sliderMax={key?.includes("yards") ? 600 : 100}
            onChange={(v) => (slot === 0 ? onLine : onSecond)?.(Math.max(own ?? 1, v))}
          />
        </div>
        {follows.length > 0 && (
          <span className="font-normal">
            {`Matches player 1's ${follows.join(" and ")} until you change ${follows.length > 1 ? "them" : "it"}.`}
          </span>
        )}
      </div>
    );
  }

  if (king) return <Section label="Setup">{slots.map(kingSlot)}</Section>;

  return (
    <Section label="Setup">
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
        <ValueSlider
          value={line}
          // A Player Props line ends in .5 (never a push) and moves by 1.
          step={1}
          min={floor ?? 0.5}
          max={999.5}
          label="Stat line"
          // Room for any game: yards run into the hundreds (passing record 554); counting stats stay under 100.
          sliderMax={(stat?.includes("yards") ? 600 : 100) - 0.5}
          onChange={(v) => onLine(Math.max(floor ?? 0, halfLine(v, 0.5, 999.5)))}
        />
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
