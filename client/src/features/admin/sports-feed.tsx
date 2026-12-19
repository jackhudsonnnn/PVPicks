import { useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { LoadingList } from "@/components/loading";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { useClientPages } from "@/components/use-client-pages";
import { backendErrorMessage } from "@/lib/api-client";
import { userKey } from "@/lib/query-keys";
import { useUser } from "@/features/people";
import { cn } from "@/lib/utils";
import {
  listGameLines,
  listGamePlays,
  type GameLineChange,
  type GamePlay,
  type SportsGame,
} from "./dashboard-api";
import { LIVE_MS, periodName, stamp } from "./format";
import { Chip, SECTION_HEADING } from "./players";
import { Hint } from "./sports-parts";

/** The game inspector's play-by-play and line-history panels: the stored feed data, as fetched. */

const TABLE = "max-h-[50vh] overflow-auto rounded-lg border";
const HEAD =
  "sticky top-0 bg-surface text-left font-mono text-[10px] uppercase text-muted-foreground";

const time = (iso: string) =>
  new Date(iso).toLocaleTimeString(undefined, {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });

const signed = (line: number, market: string) =>
  market === "spread" && line > 0 ? `+${line}` : String(line);

export function PlaysPanel({ game, live }: { game: SportsGame; live: boolean }) {
  const user = useUser();
  const plays = useQuery({
    queryKey: userKey(user.id, "admin-sports", "plays", game.id),
    queryFn: ({ signal }) => listGamePlays(game.id, signal),
    refetchInterval: live ? LIVE_MS : false,
  });
  const [filter, setFilter] = useState<"all" | "scoring" | "revised">("all");
  // Newest first, so a live game's latest play is on top.
  const rows = useMemo(
    () =>
      [...(plays.data ?? [])]
        .reverse()
        .filter(
          (play) => filter === "all" || (filter === "scoring" ? play.scoring : play.revisions > 0),
        ),
    [plays.data, filter],
  );
  const pages = useClientPages(rows, 50);
  if (plays.isPending) return <LoadingList label="Loading plays" rows={4} rowClassName="h-8" />;
  if (plays.isError) return <p role="alert">{backendErrorMessage(plays.error)}</p>;
  if (plays.data.length === 0) return <Hint>No plays stored for this game.</Hint>;
  const revised = plays.data.filter((play) => play.revisions > 0).length;
  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <SegmentedTabs
          size="sm"
          ariaLabel="Plays"
          tabs={[
            { id: "all", label: `All ${plays.data.length}` },
            { id: "scoring", label: "Scoring" },
            { id: "revised", label: `Revised ${revised}` },
          ]}
          value={filter}
          onChange={setFilter}
        />
        <p className="font-mono text-xs text-muted-foreground">Newest first</p>
      </div>
      {rows.length === 0 ? (
        <Hint>No plays match.</Hint>
      ) : (
        <div className={TABLE}>
          <table className="w-full text-sm">
            <thead className={HEAD}>
              <tr>
                <th className="px-2 py-1.5 font-normal">#</th>
                <th className="px-2 py-1.5 font-normal">When</th>
                <th className="px-2 py-1.5 font-normal">Play</th>
                <th className="px-2 py-1.5 text-right font-normal">
                  {game.away.abbreviation}–{game.home.abbreviation}
                </th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {pages.shown.map((play) => (
                <PlayRow key={play.order} play={play} league={game.league} />
              ))}
            </tbody>
          </table>
          {pages.hasMore && (
            <div className="p-2 text-center">
              <Button size="sm" variant="outline" onClick={pages.more}>
                Show more
              </Button>
            </div>
          )}
        </div>
      )}
    </div>
  );
}

function PlayRow({ play, league }: { play: GamePlay; league: string }) {
  const people = play.participants.map((who) => who.name ?? who.id).join(", ");
  return (
    <tr className={cn(play.scoring && "bg-primary/5")}>
      <td className="px-2 py-1 align-top font-mono text-xs text-muted-foreground">{play.order}</td>
      <td className="whitespace-nowrap px-2 py-1 align-top font-mono text-xs">
        {periodName(league, play.period)} {play.clock}
      </td>
      <td className="px-2 py-1 align-top">
        <div className="flex flex-wrap items-center gap-1">
          {play.team && <Chip>{play.team}</Chip>}
          {play.scoring && <Chip tone="good">+{play.scoreValue ?? "?"}</Chip>}
          {play.revisions > 0 && <Chip tone="warn">revised {play.revisions}×</Chip>}
          <span>{play.text ?? play.type ?? "–"}</span>
        </div>
        <p
          className="text-xs text-muted-foreground"
          title={`First seen ${stamp(play.firstSeenAt)}, last seen ${stamp(play.lastSeenAt)}`}
        >
          {[play.type, people, `seen ${time(play.firstSeenAt)}`].filter(Boolean).join(" · ")}
        </p>
      </td>
      <td className="whitespace-nowrap px-2 py-1 text-right align-top font-mono">
        {play.awayScore ?? "–"}–{play.homeScore ?? "–"}
      </td>
    </tr>
  );
}

type PropHistory = {
  key: string;
  player: string;
  stat: string;
  changes: GameLineChange[];
};

export function LinesPanel({ game, live }: { game: SportsGame; live: boolean }) {
  const user = useUser();
  const lines = useQuery({
    queryKey: userKey(user.id, "admin-sports", "lines", game.id),
    queryFn: ({ signal }) => listGameLines(game.id, signal),
    refetchInterval: live ? LIVE_MS : false,
  });
  const { gameLines, props } = useMemo(() => {
    const gameLines: GameLineChange[] = [];
    const byKey = new Map<string, PropHistory>();
    for (const change of lines.data ?? []) {
      if (change.playerId === null) {
        gameLines.push(change);
        continue;
      }
      const key = `${change.playerId}/${change.market}`;
      const entry = byKey.get(key) ?? {
        key,
        player: change.player ?? change.playerId,
        stat: change.market,
        changes: [],
      };
      entry.changes.push(change);
      byKey.set(key, entry);
    }
    const props = [...byKey.values()].sort(
      (a, b) => a.player.localeCompare(b.player) || a.stat.localeCompare(b.stat),
    );
    return { gameLines: gameLines.reverse(), props };
  }, [lines.data]);
  const [open, setOpen] = useState<string | null>(null);
  const pages = useClientPages(props, 50);
  if (lines.isPending) return <LoadingList label="Loading lines" rows={4} rowClassName="h-8" />;
  if (lines.isError) return <p role="alert">{backendErrorMessage(lines.error)}</p>;
  if (lines.data.length === 0) return <Hint>No lines stored for this game.</Hint>;
  return (
    <div className="space-y-4">
      <section className="space-y-2">
        <h3 className={SECTION_HEADING}>Spread ({game.home.abbreviation}) and total</h3>
        {gameLines.length === 0 ? (
          <Hint>No spread or total stored.</Hint>
        ) : (
          <div className={TABLE}>
            <table className="w-full text-sm">
              <thead className={HEAD}>
                <tr>
                  <th className="px-2 py-1.5 font-normal">Changed</th>
                  <th className="px-2 py-1.5 font-normal">Market</th>
                  <th className="px-2 py-1.5 text-right font-normal">Line</th>
                  <th className="px-2 py-1.5 text-right font-normal">Sources</th>
                </tr>
              </thead>
              <tbody className="divide-y">
                {gameLines.map((change, index) => (
                  <tr key={`${change.observedAt}-${change.market}-${index}`}>
                    <td
                      className="whitespace-nowrap px-2 py-1 font-mono text-xs"
                      title={stamp(change.observedAt)}
                    >
                      {time(change.observedAt)}
                    </td>
                    <td className="px-2 py-1">{change.market}</td>
                    <td className="px-2 py-1 text-right font-mono">
                      {signed(change.line, change.market)}
                    </td>
                    <td className="px-2 py-1 text-right font-mono">{change.sources}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
      <section className="space-y-2">
        <h3 className={SECTION_HEADING}>Player props</h3>
        {props.length === 0 ? (
          <Hint>No prop lines stored.</Hint>
        ) : (
          <div className={TABLE}>
            <table className="w-full text-sm">
              <thead className={HEAD}>
                <tr>
                  <th className="px-2 py-1.5 font-normal">Player</th>
                  <th className="px-2 py-1.5 text-right font-normal">First</th>
                  <th className="px-2 py-1.5 text-right font-normal">Now</th>
                  <th className="px-2 py-1.5 text-right font-normal">Changes</th>
                </tr>
              </thead>
              <tbody className="divide-y">
                {pages.shown.map((prop) => (
                  <PropRow
                    key={prop.key}
                    prop={prop}
                    open={open === prop.key}
                    onToggle={() => setOpen(open === prop.key ? null : prop.key)}
                  />
                ))}
              </tbody>
            </table>
            {pages.hasMore && (
              <div className="p-2 text-center">
                <Button size="sm" variant="outline" onClick={pages.more}>
                  Show more
                </Button>
              </div>
            )}
          </div>
        )}
      </section>
    </div>
  );
}

function PropRow({
  prop,
  open,
  onToggle,
}: {
  prop: PropHistory;
  open: boolean;
  onToggle: () => void;
}) {
  const first = prop.changes[0];
  const last = prop.changes[prop.changes.length - 1];
  if (!first || !last) return null;
  return (
    <>
      <tr
        className={cn("cursor-pointer hover:bg-muted/50", open && "bg-primary/10")}
        onClick={onToggle}
      >
        <td className="px-2 py-1">
          <button
            type="button"
            className="text-left font-semibold"
            aria-expanded={open}
            onClick={(event) => {
              event.stopPropagation();
              onToggle();
            }}
          >
            {prop.player}
          </button>
          <p className="text-xs text-muted-foreground">{prop.stat}</p>
        </td>
        <td className="px-2 py-1 text-right font-mono">{first.line}</td>
        <td className="px-2 py-1 text-right font-mono">{last.line}</td>
        <td className="px-2 py-1 text-right font-mono">{prop.changes.length - 1}</td>
      </tr>
      {open && (
        <tr>
          <td colSpan={4} className="bg-muted/30 px-2 py-1.5">
            <ul className="space-y-0.5 font-mono text-xs">
              {prop.changes.map((change, index) => (
                <li key={`${change.observedAt}-${index}`} title={stamp(change.observedAt)}>
                  {time(change.observedAt)}: {change.line} from {change.sources}{" "}
                  {change.sources === 1 ? "source" : "sources"}
                </li>
              ))}
            </ul>
          </td>
        </tr>
      )}
    </>
  );
}
