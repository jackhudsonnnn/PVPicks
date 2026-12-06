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
import { Section, ValueSlider } from "./form-parts";

/**
 * Setup for the player modes: the stat, one or two players from the game (with their current number), and the line
 * (Prop Hunt) or each player's target (King Of The Hill). Player 2's target follows player 1's until it's moved
 * (`secondFollows`). The server rechecks everything.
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
}) {
  // The lowest line or target that isn't already reached: just above the player's current number (each King Of The
  // Hill target above its own player's). It follows them as the game goes on (the roster refreshes), so a bet that
  // would wash at lock can't be proposed.
  const chosen = playerIds.flatMap((id) => roster?.players.find((p) => p.id === id) ?? []);
  const floorOf = (player: GamePlayer | undefined) =>
    mode === "either_or" || !stat || !player ? null : startingLine(mode, [player.stats[stat] ?? 0]);
  const floor = floorOf(chosen[0]);
  const secondFloor = mode === "king_of_the_hill" ? floorOf(chosen[1]) : null;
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
  const statLabel = roster.stats.find((s) => s.key === stat)?.label ?? "";
  const slots = Array.from({ length: playerCount(mode) }, (_, i) => i);
  const current = (player: GamePlayer) => (stat ? (player.stats[stat] ?? 0) : 0);
  // The stat's positions first, by value; everyone else under a divider (sports/roster-order).
  const ordered = forStat(roster.players, stat ?? "");
  // A player chosen in another slot isn't offered again.
  const free = (slot: number) => (p: GamePlayer) =>
    !playerIds.includes(p.id) || playerIds[slot] === p.id;
  const item = (p: GamePlayer) => (
    <SelectItem key={p.id} value={p.id}>
      {p.position ? `${p.position} · ` : ""}
      {p.name} · {p.team ?? "?"} · {current(p)} {statLabel.toLowerCase()}
      {stat && p.averages?.[stat] !== undefined ? ` · avg ${p.averages[stat]}` : ""}
    </SelectItem>
  );

  function choose(slot: number, id: string) {
    const next = [...playerIds];
    next[slot] = id;
    onPlayers(next.filter(Boolean));
  }

  /** King Of The Hill: a player's own target, right under them. */
  function kingTarget(slot: number) {
    const own = slot === 0 ? floor : secondFloor;
    return (
      <div className="mt-1.5 grid gap-1.5">
        {`${chosen[slot]?.name ?? `Player ${slot + 1}`} target (${statLabel.toLowerCase()})`}
        <ValueSlider
          value={slot === 0 ? line : second}
          // Whole numbers, so a target is never a push.
          step={1}
          min={own ?? 1}
          max={999}
          label={`Player ${slot + 1} target`}
          sliderMax={stat?.includes("yards") ? 600 : 100}
          onChange={(v) => (slot === 0 ? onLine : onSecond)?.(Math.max(own ?? 1, v))}
        />
        {slot === 1 && secondFollows && (
          <span className="font-normal">Matches player 1's target until you move it.</span>
        )}
      </div>
    );
  }

  return (
    <Section label="Setup">
      <div className="grid gap-1.5 text-xs font-medium text-muted-foreground">
        Stat
        <SegmentedTabs<string>
          size="sm"
          ariaLabel="Stat"
          tabs={roster.stats.map((s) => ({ id: s.key, label: s.label }))}
          value={stat ?? ""}
          onChange={onStat}
        />
      </div>
      {slots.map((slot) => (
        <div key={slot} className="mt-3 grid gap-1.5 text-xs font-medium text-muted-foreground">
          {slots.length === 1 ? "Player" : `Player ${slot + 1}`}
          <Select value={playerIds[slot] ?? ""} onValueChange={(id) => choose(slot, id)}>
            <SelectTrigger
              className="h-10 bg-surface"
              aria-label={slots.length === 1 ? "Player" : `Player ${slot + 1}`}
            >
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
          {mode === "king_of_the_hill" && kingTarget(slot)}
        </div>
      ))}
      {mode === "prop_hunt" && (
        <div className="mt-3 grid gap-1.5 text-xs font-medium text-muted-foreground">
          {statLabel} line
          <ValueSlider
            value={line}
            // A Prop Hunt line ends in .5 (never a push) and moves by 1.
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
      )}
    </Section>
  );
}
