/**
 * Points at a table (domain rules, "Starting points"): the host's Settle section (starting points, each player's
 * result with Top up, Settle table, the standings still to tick) and everyone's Points section in About.
 */
import { useState } from "react";
import { Check, CheckCheck } from "lucide-react";
import { useInfiniteQuery } from "@tanstack/react-query";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { SettingsSection } from "@/components/settings";
import { LoadingList } from "@/components/loading";
import { PageEdge } from "@/components/client-pages";
import { backendErrorMessage } from "@/lib/api-client";
import { formatCents } from "@/lib/money";
import { dateTimeLabel } from "@/lib/time";
import { cn } from "@/lib/utils";
import { listStandings, type Standing } from "@/features/tables/api";
import { STANDING_REASONS, standingsKey, useSettles } from "@/features/tables/standings";
import { withSentTicks } from "@/features/tables/sent-changes";
import { wholePointsCents } from "@/features/tables/rules";
import { PersonAvatar, usePerson, useUser } from "@/features/people";
import { PanelProps, busy } from "./host-shared";
import { PersonLabel } from "./host-panel";
import { PastSettles } from "./past-settles";

/** "up 4.37", "down 3.00" or "even": a result's exact amount. */
export function ResultAmount({ cents, className }: { cents: bigint; className?: string }) {
  return (
    <span
      className={cn(
        "scoreboard shrink-0 text-base",
        cents > 0n ? "text-win" : cents < 0n ? "text-loss" : "text-muted-foreground",
        className,
      )}
    >
      {cents === 0n
        ? "even"
        : `${cents > 0n ? "up" : "down"} ${formatCents(cents < 0n ? -cents : cents)}`}
    </span>
  );
}

/** Standings from the server, 20 a page, newest first. */
function useStandings(tableId: string, filter: "open" | "mine") {
  const user = useUser();
  return useInfiniteQuery({
    queryKey: standingsKey(user.id, tableId, filter),
    queryFn: ({ pageParam, signal }) =>
      listStandings(tableId, { [filter]: true, cursor: pageParam }, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}

/** The host changes what everyone starts with; the server refuses a start below what anyone has riding. */
function StartingPointsForm({ table, tableActions }: PanelProps) {
  const [text, setText] = useState("");
  const [problem, setProblem] = useState<string | null>(null);
  const disabled = busy(tableActions);
  return (
    <form
      className="space-y-2 px-4 py-3.5 sm:px-5"
      onSubmit={(event) => {
        event.preventDefault();
        const cents = wholePointsCents(text);
        setProblem(cents === null ? "Enter the starting points as a whole number." : null);
        if (cents === null) return;
        setText("");
        tableActions.start({
          kind: "starting-points",
          tableId: table.id,
          startingPointsCents: cents,
        });
      }}
    >
      <p className="text-sm">
        <span className="font-semibold">{formatCents(table.startingPointsCents)}</span>{" "}
        <span className="text-muted-foreground">starting points</span>
      </p>
      <div className="flex flex-wrap items-center gap-2">
        <Input
          aria-label="New starting points"
          inputMode="numeric"
          placeholder="Points"
          value={text}
          disabled={disabled}
          onChange={(event) => setText(event.target.value)}
          className="max-w-32"
        />
        <Button type="submit" size="sm" variant="outline" disabled={disabled || !text.trim()}>
          Change
        </Button>
      </div>
      {problem && (
        <p role="alert" className="text-xs text-loss">
          {problem}
        </p>
      )}
    </form>
  );
}

/** Each member's result since the last standing, with Top up for players the server says are down. */
function PlayerResults({ table, balances, tableActions }: PanelProps) {
  if (!balances) return <LoadingList label="Loading points" rows={3} rowClassName="h-8" />;
  const disabled = busy(tableActions);
  return (
    <ul className="divide-y">
      {balances.map((row) => (
        <li key={row.userId} className="flex items-center gap-2.5 py-2 text-sm">
          <PersonAvatar id={row.userId} size="xs" />
          <span className="min-w-0 flex-1 break-words">
            <PersonLabel id={row.userId} />
            <span className="block text-xs text-muted-foreground">
              {formatCents(row.pointsCents)} points
              {row.topUpsCents > 0n && ` · topped up ${formatCents(row.topUpsCents)}`}
            </span>
          </span>
          <ResultAmount cents={row.resultsCents} />
          {row.topUpAvailableCents > 0n && (
            <TopUpButton
              userId={row.userId}
              disabled={disabled}
              onTopUp={() =>
                tableActions.start({ kind: "top-up", tableId: table.id, userId: row.userId })
              }
            />
          )}
        </li>
      ))}
    </ul>
  );
}

function TopUpButton({
  userId,
  disabled,
  onTopUp,
}: {
  userId: string;
  disabled: boolean;
  onTopUp: () => void;
}) {
  const name = usePerson(userId)?.name ?? "this player";
  return (
    <Button
      size="sm"
      variant="outline"
      disabled={disabled}
      aria-label={`Top up ${name}`}
      onClick={onTopUp}
    >
      Top up
    </Button>
  );
}

/** One standing in a list: who, when and why, the result, and the Settled box or state. */
function StandingRow({
  standing,
  showName,
  onTick,
  disabled,
}: {
  standing: Standing;
  showName: boolean;
  onTick?: ((settled: boolean) => void) | undefined;
  disabled?: boolean;
}) {
  const againstHost = standing.userId !== standing.hostId;
  return (
    <li className="flex items-center gap-2.5 py-2 text-sm">
      {showName && <PersonAvatar id={standing.userId} size="xs" />}
      <span className="min-w-0 flex-1 break-words">
        {showName ? <PersonLabel id={standing.userId} /> : STANDING_REASONS[standing.reason]}
        <span className="block text-xs text-muted-foreground">
          {showName ? `${STANDING_REASONS[standing.reason]}, ` : ""}
          {dateTimeLabel(standing.createdAt)}
          {standing.topUpsCents > 0n && ` · topped up ${formatCents(standing.topUpsCents)}`}
        </span>
      </span>
      <ResultAmount cents={standing.netCents} />
      {onTick ? (
        <label className="flex shrink-0 items-center gap-1.5 text-xs font-semibold">
          <input
            type="checkbox"
            className="size-4 accent-primary"
            checked={standing.settled}
            disabled={disabled}
            onChange={(event) => onTick(event.target.checked)}
          />
          Settled
        </label>
      ) : againstHost && standing.netCents !== 0n ? (
        <span
          className={cn(
            "flex w-20 shrink-0 items-center justify-end gap-1 text-xs",
            standing.settled ? "font-semibold text-primary" : "text-muted-foreground",
          )}
        >
          {standing.settled && <Check className="size-3.5" />}
          {standing.settled ? "Settled" : "Not settled"}
        </span>
      ) : null}
    </li>
  );
}

/** The host's standings still to tick: newest first, each with its Settled box. */
function NotSettledYet({ table, tableActions }: PanelProps) {
  const query = useStandings(table.id, "open");
  // A tick shows at once; the row leaves the list with the server's answer.
  const items = withSentTicks(
    query.data?.pages.flatMap((page) => page.items) ?? [],
    tableActions.sending,
  );
  if (query.isPending) return <LoadingList label="Loading standings" rows={2} rowClassName="h-8" />;
  if (query.isError) return <p role="alert">{backendErrorMessage(query.error)}</p>;
  if (items.length === 0)
    return <p className="text-sm text-muted-foreground">Everyone's ticked Settled.</p>;
  return (
    <>
      <ul className="divide-y">
        {items.map((standing) => (
          <StandingRow
            key={standing.id}
            standing={standing}
            showName
            disabled={tableActions.blocked}
            onTick={(settled) =>
              tableActions.start({ kind: "settled", standingId: standing.id, settled })
            }
          />
        ))}
      </ul>
      {query.hasNextPage && !query.isFetchingNextPage && (
        <PageEdge onMore={() => void query.fetchNextPage()} label="More standings" />
      )}
    </>
  );
}

/** The host's Settle section: starting points, each player's result and Top up, Settle table, and Settled ticks. */
export function SettleSection(props: PanelProps) {
  const { table, tableActions } = props;
  // The server says whether there's anything to settle (points moved, or someone left, since the last one).
  const settles = useSettles(table.id);
  const first = settles.data?.pages[0];
  const canSettle = first?.viewerCanSettle ?? false;
  return (
    <SettingsSection
      title="Settle"
      info={
        <>
          <p>
            Everyone starts with the starting points. Top up gives a player back what they're down,
            and it's posted in chat.
          </p>
          <p>
            Settle table records how far each player ended up or down since the last time, posts it
            in chat and puts everyone back at the starting points. Bets still running count toward
            the next one. Tick Settled once you've gone over a player's result with them.
          </p>
        </>
      }
    >
      <StartingPointsForm {...props} />
      <div className="space-y-3 border-t px-4 py-3.5 sm:px-5">
        <PlayerResults {...props} />
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button
              size="sm"
              disabled={busy(tableActions) || !canSettle}
              aria-describedby={first?.settleNote ? "settle-note" : undefined}
            >
              <CheckCheck /> Settle table
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>Settle {table.name}?</AlertDialogTitle>
              <AlertDialogDescription>
                Everyone's result since the last time is recorded and posted in chat, and everyone
                goes back to the starting points. Bets still running count toward the next one. This
                can't be undone.
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>Cancel</AlertDialogCancel>
              <AlertDialogAction
                onClick={() => tableActions.start({ kind: "settle", tableId: table.id })}
              >
                Settle table
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
        {first?.settleNote && (
          <p id="settle-note" className="text-xs text-muted-foreground">
            {first.settleNote}
          </p>
        )}
      </div>
      <div className="space-y-2 border-t px-4 py-3.5 sm:px-5">
        <h3 className="font-mono text-[10px] font-bold uppercase tracking-widest text-muted-foreground">
          Not settled yet
        </h3>
        <NotSettledYet {...props} />
      </div>
      <div className="space-y-2 border-t px-4 py-3.5 sm:px-5">
        <h3 className="font-mono text-[10px] font-bold uppercase tracking-widest text-muted-foreground">
          Past settles
        </h3>
        <PastSettles tableId={table.id} />
      </div>
    </SettingsSection>
  );
}

/** Everyone's Points section in About: the starting points, your points, and your results here. */
export function PointsSection({ table, balances }: PanelProps) {
  const user = useUser();
  const mine = balances?.find((row) => row.userId === user.id);
  const query = useStandings(table.id, "mine");
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <SettingsSection
      title="Points"
      info={
        <p>
          Everyone here started with the starting points. Your points assume every pending ticket
          loses. When the host settles the table, your result is recorded below and you go back to
          the starting points.
        </p>
      }
    >
      <dl className="grid grid-cols-2 gap-2 px-4 py-3.5 sm:px-5">
        <div className="rounded-lg border bg-sidebar px-3 py-2">
          <dt className="font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
            Starting points
          </dt>
          <dd className="scoreboard text-2xl">{formatCents(table.startingPointsCents)}</dd>
        </div>
        <div className="rounded-lg border bg-sidebar px-3 py-2">
          <dt className="font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
            Your points
          </dt>
          <dd className={cn("scoreboard text-2xl", mine && mine.pointsCents < 0n && "text-loss")}>
            {mine ? formatCents(mine.pointsCents) : "-"}
          </dd>
        </div>
      </dl>
      <div className="space-y-2 border-t px-4 py-3.5 sm:px-5">
        <h3 className="font-mono text-[10px] font-bold uppercase tracking-widest text-muted-foreground">
          Your results here
        </h3>
        {query.isPending ? (
          <LoadingList label="Loading your results" rows={2} rowClassName="h-8" />
        ) : query.isError ? (
          <p role="alert">{backendErrorMessage(query.error)}</p>
        ) : items.length === 0 ? (
          <p className="text-sm text-muted-foreground">
            Nothing recorded yet. Your result is recorded when the host settles the table.
          </p>
        ) : (
          <>
            <ul className="divide-y">
              {items.map((standing) => (
                <StandingRow key={standing.id} standing={standing} showName={false} />
              ))}
            </ul>
            {query.hasNextPage && !query.isFetchingNextPage && (
              <PageEdge onMore={() => void query.fetchNextPage()} label="More results" />
            )}
          </>
        )}
      </div>
      <div className="space-y-2 border-t px-4 py-3.5 sm:px-5">
        <h3 className="font-mono text-[10px] font-bold uppercase tracking-widest text-muted-foreground">
          Past settles
        </h3>
        <PastSettles tableId={table.id} />
      </div>
    </SettingsSection>
  );
}
