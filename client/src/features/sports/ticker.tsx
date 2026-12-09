import { useMemo } from "react";
import { Link } from "@tanstack/react-router";
import { repeatForTicker } from "./ticker-strip";
import type { User } from "@/features/people";
import { tickerStatus, type TickerGame } from "./api";
import { useTicker } from "./use-ticker";
import { useExpireOnUnauthorized } from "@/lib/use-session-expiry";
import { LoadingChips } from "@/components/loading";

/**
 * Sports-only score strip. Refreshes when the realtime ticker feed says scores changed and once a minute as a
 * fallback. Slides on its own (pauses on hover/focus); with reduced motion it stays still and scrolls instead. Each
 * game proposes a bet on it: on a table's page at that table (`/tables/<id>?game=<id>`, the proposal sheet on that
 * game), elsewhere through the game page (`/games?game=<id>`), which asks which table.
 */
export function ScoreTicker({
  user,
  expire,
  tableId,
}: {
  user: User;
  expire: () => void;
  /** The table whose page this is, if it's one. */
  tableId?: string | undefined;
}) {
  const query = useTicker(user.id);
  useExpireOnUnauthorized([query.error], expire);
  const games = useMemo(() => repeatForTicker(query.data ?? []), [query.data]);
  const count = query.data?.length ?? 0;

  let notice: string | null = null;
  if (query.isPending) {
    return (
      <section aria-label="Live games" className="flex h-10 items-center border-b bg-sidebar">
        <LoadingChips label="Loading scores" />
      </section>
    );
  }
  if (query.isError || query.data === null) notice = "Live scores are unavailable right now.";
  else if (count === 0) notice = "No NBA or NFL games today.";

  return (
    <section aria-label="Live games" className="h-10 border-b bg-sidebar">
      {notice ? (
        <p className="flex h-full items-center px-4 font-mono text-xs text-muted-foreground">
          {notice}
        </p>
      ) : (
        <div className="ticker h-full" tabIndex={0}>
          <div
            className="ticker-track flex h-full w-max items-center"
            style={{ animationDuration: `${games.length * 11}s` }}
          >
            <TickerItems games={games} sourceCount={count} tableId={tableId} />
            <div aria-hidden className="ticker-dup flex h-full shrink-0 items-center">
              <TickerItems games={games} sourceCount={count} tableId={tableId} />
            </div>
          </div>
        </div>
      )}
    </section>
  );
}

function TickerItems({
  games,
  sourceCount,
  tableId,
}: {
  games: TickerGame[];
  sourceCount: number;
  tableId: string | undefined;
}) {
  return (
    <>
      {games.map((game, index) => {
        const started = game.status === "LIVE" || game.status === "FINAL";
        return (
          <Link
            key={`${game.id}:${index}`}
            {...(tableId
              ? { to: "/tables/$tableId", params: { tableId }, search: { game: game.id } }
              : { to: "/games", search: { game: game.id } })}
            data-ticker-repeat={index >= sourceCount ? "true" : undefined}
            aria-hidden={index >= sourceCount || undefined}
            // The repeats are copies for the loop; only the first of each game is reachable by keyboard.
            tabIndex={index >= sourceCount ? -1 : undefined}
            aria-label={`${game.away.abbreviation} at ${game.home.abbreviation}, ${tickerStatus(game)}: propose a bet`}
            className="flex h-full w-auto shrink-0 items-center gap-2.5 border-r px-4 font-mono text-xs transition-colors hover:bg-sidebar-accent/60 focus-visible:bg-sidebar-accent/60 focus-visible:outline-none md:w-[22rem]"
          >
            <span className="rounded bg-muted px-1.5 py-0.5 text-[10px] font-bold">
              {game.league}
              {game.dev && " · DEV"}
            </span>
            <span className="scoreboard text-base">
              {game.away.abbreviation} {started ? (game.away.score ?? "") : ""}
            </span>
            <span className="text-muted-foreground">@</span>
            <span className="scoreboard text-base">
              {game.home.abbreviation} {started ? (game.home.score ?? "") : ""}
            </span>
            <span className="ml-2 flex min-w-0 items-center gap-1.5 truncate text-muted-foreground md:ml-auto">
              {game.status === "LIVE" && (
                <span className="size-1.5 animate-pulse-dot rounded-full bg-loss" />
              )}
              {game.status === "SCHEDULED"
                ? `Upcoming · ${tickerStatus(game)}`
                : tickerStatus(game)}
            </span>
          </Link>
        );
      })}
    </>
  );
}
