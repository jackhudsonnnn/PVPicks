import { useInfiniteQuery } from "@tanstack/react-query";
import { PageEdge } from "@/components/client-pages";
import { LoadingList } from "@/components/loading";
import { EmptyState } from "@/components/empty-state";
import { backendErrorMessage } from "@/lib/api-client";
import { userKey } from "@/lib/query-keys";
import { useUser } from "@/features/people";
import { getSuggestionMetrics, type SuggestionTotals } from "./dashboard-api";
import { modeName } from "./format";
import { SECTION_HEADING } from "./players";

const percent = (value: number | null) => (value === null ? "–" : `${Math.round(value * 100)}%`);
const decimal = (value: number | null) => (value === null ? "–" : value.toFixed(1));
const upShare = (t: SuggestionTotals) =>
  t.thumbsUp + t.thumbsDown === 0 ? null : t.thumbsUp / (t.thumbsUp + t.thumbsDown);

/** The numbers each row shows, headline first: scrolls to send (lower is better). */
const COLUMNS: { label: string; title: string; value: (t: SuggestionTotals) => string }[] = [
  {
    label: "Scrolls to send",
    title: "Median position of each feed session's first send; lower is better",
    value: (t) => decimal(t.scrollsToSend),
  },
  { label: "Send rate", title: "Sends per ticket seen for 1 s", value: (t) => percent(t.sendRate) },
  {
    label: "Sessions with a send",
    title: "Share of feed openings with at least one send",
    value: (t) => percent(t.sessionsWithSend),
  },
  {
    label: "Thumbs up",
    title: "Up share of thumbs on sent bets",
    value: (t) => percent(upShare(t)),
  },
  {
    label: "Votes / send",
    title: "Thumbs per suggested bet sent",
    value: (t) => decimal(t.votesPerSend),
  },
  { label: "Sessions", title: "Feed openings", value: (t) => String(t.sessions) },
  { label: "Seen", title: "Tickets on screen for 1 s", value: (t) => String(t.seen) },
  { label: "Sends", title: "Suggested bets sent", value: (t) => String(t.sends) },
];

function Row({ name, totals, extra }: { name: string; totals: SuggestionTotals; extra?: string }) {
  return (
    <tr className="border-t border-border/60">
      <th scope="row" className="py-1.5 pr-3 text-left font-medium">
        {name}
        {extra && <span className="block text-xs font-normal text-muted-foreground">{extra}</span>}
      </th>
      {COLUMNS.map((column) => (
        <td key={column.label} className="px-2 py-1.5 text-right font-mono tabular-nums">
          {column.value(totals)}
        </td>
      ))}
    </tr>
  );
}

function Grid({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="overflow-x-auto rounded-lg border bg-surface">
      <table className="w-full min-w-[44rem] text-sm" aria-label={label}>
        <thead>
          <tr className="text-xs text-muted-foreground">
            <th className="py-1.5 pl-0 pr-3 text-left font-medium">{label}</th>
            {COLUMNS.map((column) => (
              <th
                key={column.label}
                title={column.title}
                className="px-2 py-1.5 text-right font-medium"
              >
                {column.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="[&_th]:pl-3 [&_td:last-child]:pr-3">{children}</tbody>
      </table>
    </div>
  );
}

/**
 * How For you is doing (the admin's judge of the feature): the last 14 days overall, by day with sends by mode, and
 * per table, busiest first, 50 tables a page. Scrolls to send is the headline: lower means people find a bet sooner.
 */
export function SuggestionMetricsSection() {
  const user = useUser();
  const metrics = useInfiniteQuery({
    queryKey: userKey(user.id, "admin-suggestion-metrics"),
    queryFn: ({ pageParam, signal }) => getSuggestionMetrics(pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
  const first = metrics.data?.pages[0];
  const tables = metrics.data?.pages.flatMap((page) => page.tables) ?? [];

  return (
    <section className="space-y-3" aria-labelledby="for-you-heading">
      <h2 id="for-you-heading" className={SECTION_HEADING}>
        For you
      </h2>
      <p className="text-sm text-muted-foreground">
        Suggested bets over the last {first?.days ?? 14} days. Scrolls to send is the headline:
        lower is better.
      </p>
      {metrics.isPending ? (
        <LoadingList label="Loading For you numbers" rows={2} rowClassName="h-16" />
      ) : metrics.isError ? (
        <p role="alert">{backendErrorMessage(metrics.error)}</p>
      ) : first === undefined || first.overall.sessions === 0 ? (
        <EmptyState boxed className="p-6">
          Nobody has opened For you in the last {first?.days ?? 14} days.
        </EmptyState>
      ) : (
        <>
          <Grid label="By day">
            <Row name="All days" totals={first.overall} />
            {first.byDay.map((day) => (
              <Row
                key={day.day}
                name={day.day}
                totals={day.totals}
                extra={Object.entries(day.sendsByMode)
                  .map(([mode, sends]) => `${modeName(mode)} ${sends}`)
                  .join(" · ")}
              />
            ))}
          </Grid>
          <Grid label="By table">
            {tables.map((table) => (
              <Row key={table.tableId} name={table.name} totals={table.totals} />
            ))}
          </Grid>
          {metrics.hasNextPage && !metrics.isFetchingNextPage && (
            <PageEdge onMore={() => void metrics.fetchNextPage()} label="More tables" />
          )}
        </>
      )}
    </section>
  );
}
