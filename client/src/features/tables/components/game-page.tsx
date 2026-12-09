import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate, useRouterState } from "@tanstack/react-router";
import { ChevronRight } from "lucide-react";
import { EmptyState } from "@/components/empty-state";
import { LoadingList } from "@/components/loading";
import { PageEdge } from "@/components/client-pages";
import { ScrollContainer } from "@/components/scroll-container";
import { useClientPages } from "@/components/use-client-pages";
import { userKey } from "@/lib/query-keys";
import { useExpireOnUnauthorized } from "@/lib/use-session-expiry";
import { cn } from "@/lib/utils";
import type { User } from "@/features/people";
import { gameBlock, gamesForPicking, proposeBlock } from "@/features/bets";
import { canTakeBets, GameChoices, useTicker } from "@/features/sports";
import { listTables } from "@/features/tables/api";
import { byRecentBet } from "@/features/tables/table-order";

/**
 * The game page (`/games?game=<id>`), reached from the score strip: today's games with the one you tapped chosen,
 * and your tables. Choosing a table opens it with the proposal sheet showing only the sports modes, each starting on
 * this game (`/tables/<id>?game=<id>`). Games that can't take bets any more are listed greyed; tables where you
 * can't start a bet are greyed with the reason. On desktop the two lists sit side by side.
 */
export function GamePage({ user, expire }: { user: User; expire: () => void }) {
  const navigate = useNavigate();
  const requested = useRouterState({
    select: (state) => (state.location.search as { game?: string } | undefined)?.game,
  });
  const ticker = useTicker(user.id);
  const tables = useQuery({
    queryKey: userKey(user.id, "list"),
    queryFn: ({ signal }) => listTables(signal),
    retry: false,
  });
  useExpireOnUnauthorized([ticker.error, tables.error], expire);
  const games = gamesForPicking(ticker.data);
  // The tapped game, or else the first that can take bets (a stale link, or the page opened on its own).
  const game = games.find((g) => g.id === requested) ?? games.find(canTakeBets) ?? null;
  const mine = byRecentBet(tables.data ?? []);
  const pages = useClientPages(mine);

  const heading = "font-mono text-[11px] font-bold uppercase tracking-widest text-muted-foreground";
  // On desktop each list scrolls inside its column, below the page header and padding (no score strip here).
  const column = "lg:max-h-[calc(100dvh-12.5rem)]";

  return (
    <div className="space-y-6">
      <h1 className="font-sans text-sm font-semibold normal-case tracking-normal text-muted-foreground">
        Pick a game and a table to propose a bet.
      </h1>
      <div className="grid gap-6 lg:grid-cols-[minmax(0,22rem)_minmax(0,1fr)]">
        <section className="min-w-0 space-y-2.5">
          <h2 className={heading}>Game</h2>
          {ticker.isPending ? (
            <LoadingList label="Loading games" rows={4} rowClassName="h-12" />
          ) : ticker.data === null || ticker.isError ? (
            <EmptyState boxed>
              Live scores are unavailable, so games can't be picked right now.
            </EmptyState>
          ) : games.length === 0 ? (
            <EmptyState boxed>No NBA or NFL games today.</EmptyState>
          ) : (
            <GameChoices
              games={games}
              value={game?.id ?? null}
              onPick={(g) => void navigate({ to: "/games", search: { game: g.id }, replace: true })}
              layout="page"
              className={column}
            />
          )}
        </section>

        <section className="min-w-0 space-y-2.5">
          <h2 className={heading}>Table</h2>
          {!game ? null : !canTakeBets(game) ? (
            <EmptyState boxed>
              This game can't take new bets any more. Pick an upcoming or live game.
            </EmptyState>
          ) : tables.isPending ? (
            <LoadingList label="Loading your tables" rows={4} rowClassName="h-12" />
          ) : tables.isError ? (
            <EmptyState boxed>Your tables didn't load. Try again in a moment.</EmptyState>
          ) : mine.length === 0 ? (
            <EmptyState
              boxed
              action={
                <Link to="/" className="text-primary underline">
                  Your tables
                </Link>
              }
            >
              Join or create a table to propose a bet.
            </EmptyState>
          ) : (
            <ScrollContainer isVisible={false} className={cn("grid gap-2", column)}>
              {pages.shown.map((table) => {
                const block = proposeBlock(table, user.id) ?? gameBlock(table, game.league);
                const inner = (
                  <>
                    <span className="text-xl">{table.emoji}</span>
                    <span className="min-w-0 flex-1">
                      <span className="block truncate font-semibold">{table.name}</span>
                      {block && (
                        <span className="block truncate text-xs text-muted-foreground">
                          {block}
                        </span>
                      )}
                    </span>
                    {!block && <ChevronRight className="size-4 text-muted-foreground" />}
                  </>
                );
                const row = "flex min-h-14 items-center gap-3 rounded-lg border px-3 py-2 text-sm";
                return block ? (
                  <div
                    key={table.id}
                    aria-disabled="true"
                    className={cn(row, "cursor-not-allowed bg-surface opacity-50")}
                  >
                    {inner}
                  </div>
                ) : (
                  <Link
                    key={table.id}
                    to="/tables/$tableId"
                    params={{ tableId: table.id }}
                    search={{ game: game.id }}
                    className={cn(
                      row,
                      "bg-surface transition-colors hover:border-primary hover:bg-surface-raised",
                    )}
                  >
                    {inner}
                  </Link>
                );
              })}
              {pages.hasMore && <PageEdge onMore={pages.more} label="More tables" margin="200px" />}
            </ScrollContainer>
          )}
        </section>
      </div>
    </div>
  );
}
