import { useState } from "react";
import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { ChevronDown, Download, ThumbsDown, ThumbsUp } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { PageEdge } from "@/components/client-pages";
import { LoadingList } from "@/components/loading";
import { EmptyState } from "@/components/empty-state";
import { backendErrorMessage } from "@/lib/api-client";
import { userKey } from "@/lib/query-keys";
import { cn } from "@/lib/utils";
import { useUser } from "@/features/people";
import {
  exportBetLog,
  listBetLog,
  markBetLogEntry,
  type BetBoxEntry,
  type BetBoxVerdict,
  type BetLogFilter,
} from "./dashboard-api";
import { ago, modeName, stamp } from "./format";
import { JsonTree } from "./json-tree";
import { Chip, SECTION_HEADING } from "./players";
import { SuggestionMetricsSection } from "./suggestion-metrics";

const LANDINGS: Record<BetBoxEntry["landing"], string> = {
  preview: "Preview",
  setup: "Setup",
  custom: "Custom question",
  refused: "Refused",
};
const NEXT_STEPS: Record<NonNullable<BetBoxEntry["nextStep"]>, string> = {
  sent: "Sent as is",
  edited: "Edited, then sent",
  backed_out: "Backed out",
};

/**
 * The bet entry log: every typed bet (with emails removed and no names), its reading and what the player did next,
 * newest first, 50 at a time. Admins mark readings good or wrong and export the marked ones as eval cases. The server
 * records every read and export in the admin audit log, and keeps rows 90 days.
 */
export function BetLogTab() {
  const user = useUser();
  const queryClient = useQueryClient();
  const [filter, setFilter] = useState<BetLogFilter>("unmarked");
  const key = userKey(user.id, "admin-bet-log");
  const log = useInfiniteQuery({
    queryKey: [...key, filter],
    queryFn: ({ pageParam, signal }) => listBetLog(filter, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
  const items = log.data?.pages.flatMap((page) => page.items) ?? [];
  const exporting = useMutation({
    mutationFn: exportBetLog,
    onSuccess: (cases) => {
      if (cases.length === 0) {
        toast("No marked rows to export yet.");
        return;
      }
      download(cases);
      toast.success(`Exported ${cases.length} eval ${cases.length === 1 ? "case" : "cases"}.`);
    },
    onError: (error) => toast.error(backendErrorMessage(error)),
  });

  return (
    <div className="mx-auto max-w-4xl space-y-8">
      <SuggestionMetricsSection />
      <section className="space-y-4" aria-labelledby="bet-log-heading">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 id="bet-log-heading" className={SECTION_HEADING}>
            Bet entry log
          </h2>
          <div className="flex items-center gap-2">
            <Select value={filter} onValueChange={(value) => setFilter(value as BetLogFilter)}>
              <SelectTrigger aria-label="Marked" className="h-9 w-36 bg-surface">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="unmarked">Unmarked</SelectItem>
                <SelectItem value="good">Good</SelectItem>
                <SelectItem value="wrong">Wrong</SelectItem>
                <SelectItem value="all">All</SelectItem>
              </SelectContent>
            </Select>
            <Button
              variant="outline"
              size="sm"
              className="h-9"
              disabled={exporting.isPending}
              onClick={() => exporting.mutate()}
              title="The marked rows as eval cases (JSON)"
            >
              <Download /> Export
            </Button>
          </div>
        </div>
        <p className="text-sm text-muted-foreground">
          Typed bets from the Propose sheet, kept 90 days, with no names. Every page you open here
          is recorded in the admin log.
        </p>
        {log.isPending ? (
          <LoadingList label="Loading the bet entry log" rows={4} rowClassName="h-24" />
        ) : log.isError ? (
          <p role="alert">{backendErrorMessage(log.error)}</p>
        ) : items.length === 0 ? (
          <EmptyState boxed className="p-6">
            {filter === "unmarked" ? "Every typed bet is marked." : "Nothing here."}
          </EmptyState>
        ) : (
          <ul className="space-y-2.5" aria-label="Typed bets">
            {items.map((entry) => (
              <BetLogRow
                key={entry.id}
                entry={entry}
                onMarked={() => queryClient.invalidateQueries({ queryKey: key })}
              />
            ))}
            {log.hasNextPage && !log.isFetchingNextPage && (
              <li>
                <PageEdge onMore={() => void log.fetchNextPage()} label="Load more" />
              </li>
            )}
          </ul>
        )}
      </section>
    </div>
  );
}

function BetLogRow({ entry, onMarked }: { entry: BetBoxEntry; onMarked: () => Promise<void> }) {
  const [open, setOpen] = useState(false);
  const mark = useMutation({
    mutationFn: (verdict: BetBoxVerdict | null) => markBetLogEntry(entry.id, verdict),
    // Waits for the reloaded list, so the mark below doesn't flick back in between.
    onSuccess: onMarked,
    onError: (error) => toast.error(backendErrorMessage(error)),
  });
  // The mark on its way shows at once.
  const marked = mark.isPending ? mark.variables : entry.verdict;
  const hints = Object.entries(entry.hints);
  const verdictButton = (verdict: BetBoxVerdict) => {
    const on = marked === verdict;
    const Icon = verdict === "good" ? ThumbsUp : ThumbsDown;
    return (
      <Button
        variant="outline"
        size="sm"
        aria-pressed={on}
        disabled={mark.isPending}
        onClick={() => mark.mutate(on ? null : verdict)}
        className={cn(
          on && verdict === "good" && "border-win/70 bg-win/15 text-win",
          on && verdict === "wrong" && "border-loss/70 bg-loss/15 text-loss",
        )}
      >
        <Icon /> {verdict === "good" ? "Good" : "Wrong"}
      </Button>
    );
  };
  return (
    <li className="space-y-3 rounded-xl border bg-surface p-4">
      <div className="flex items-start justify-between gap-3">
        <p className="min-w-0 whitespace-pre-wrap break-words font-semibold">{entry.message}</p>
        <span className="shrink-0 text-xs text-muted-foreground" title={stamp(entry.at)}>
          {ago(entry.at)}
        </span>
      </div>
      <div className="flex flex-wrap gap-1.5">
        <Chip tone={entry.landing === "refused" ? "bad" : "muted"}>{LANDINGS[entry.landing]}</Chip>
        {entry.mode && <Chip>{modeName(entry.mode)}</Chip>}
        {entry.nextStep && (
          <Chip tone={entry.nextStep === "backed_out" ? "warn" : "good"}>
            {NEXT_STEPS[entry.nextStep]}
          </Chip>
        )}
        {hints.map(([name, value]) => (
          <Chip key={name}>
            {name}: {String(value)}
          </Chip>
        ))}
      </div>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Button
          variant="ghost"
          size="sm"
          className="-ml-2 text-muted-foreground"
          aria-expanded={open}
          onClick={() => setOpen((was) => !was)}
        >
          <ChevronDown className={cn("transition-transform", open && "rotate-180")} />
          Reading
        </Button>
        <div className="flex gap-2">
          {verdictButton("good")}
          {verdictButton("wrong")}
        </div>
      </div>
      {open && (
        <div className="overflow-x-auto rounded-lg border bg-background p-3 text-xs">
          <JsonTree value={entry.result} label="reading" />
        </div>
      )}
    </li>
  );
}

/** Saves the eval cases as a JSON file named for today. */
function download(cases: unknown[]) {
  const blob = new Blob([JSON.stringify(cases, null, 2) + "\n"], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = `bet-entry-log-${new Date().toISOString().slice(0, 10)}.json`;
  link.click();
  URL.revokeObjectURL(url);
}
