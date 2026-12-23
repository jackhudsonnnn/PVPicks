import { STATUSES } from "@/features/bets/statuses";
import { useState } from "react";
import { Link } from "@tanstack/react-router";
import { Flag, Info } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { ScrollContainer } from "@/components/scroll-container";
import { MODES, isCardGame } from "@/features/bets/modes";
import { StatusBadge } from "./status-badge";
import { FactRow, FactSection, PlayerAvatar } from "./details-parts";
import { formatCents } from "@/lib/money";
import { dateTimeLabel } from "@/lib/time";
import { cn } from "@/lib/utils";
import type { Bet, BetLiveStats } from "@/features/bets/api";
import { useBetLiveStats } from "@/features/bets/live-stats";
import type { TableRef } from "@/features/tables";
import { PersonName, useUser } from "@/features/people";
import { formatClock, ticketStatus } from "@/features/bets/ticket-model";
import {
  JackblackFacts,
  JackblackPlayers,
} from "@/features/bets/components/jackblack/jackblack-details";
import { HoldemFacts, HoldemPlayers } from "@/features/bets/components/holdem/holdem-details";
import { useReportBet } from "@/features/bets/report-bet";

const SETTLER = {
  anyone: "Anyone at the table",
  non_participants: "Members not in the bet",
  hosts: "The host",
  me: "The proposer",
} as const;

interface Props {
  bet: Bet;
  table: TableRef;
}

/** The "Bet" facts. */
/** `onNavigate` makes the table a link (closing the dialog first); the proposal preview leaves it plain. */
function BetFacts({ bet, table, onNavigate }: Props & { onNavigate?: (() => void) | undefined }) {
  if (bet.modeId === "holdem") {
    return <HoldemFacts bet={bet} table={table} onNavigate={onNavigate} />;
  }
  if (bet.modeId === "jackblack") {
    return <JackblackFacts bet={bet} table={table} onNavigate={onNavigate} />;
  }
  const pot = bet.potCents ?? null;
  const windowSec = Math.round((Date.parse(bet.locksAt) - Date.parse(bet.createdAt)) / 1000);
  return (
    <FactSection title="Bet">
      <FactRow label="Table">
        {onNavigate ? (
          <Link
            to="/tables/$tableId"
            params={{ tableId: table.id }}
            search={{ bet: bet.id }}
            onClick={onNavigate}
            className="text-primary underline underline-offset-2"
          >
            {table.emoji} {table.name}
          </Link>
        ) : (
          <>
            {table.emoji} {table.name}
          </>
        )}
      </FactRow>
      <FactRow label="Proposed by">
        <PersonName id={bet.proposerId} />
      </FactRow>
      <FactRow label="Wager">
        {bet.forFun ? "4fun, no points" : `${formatCents(bet.wagerCents)} pts`}
      </FactRow>
      <FactRow label="Pick window">{formatClock(Math.max(0, windowSec))}</FactRow>
      {pot !== null && !bet.forFun && <FactRow label="Pot">{formatCents(pot)} pts</FactRow>}
      <FactRow label="Called by">{SETTLER[bet.settledBy ?? "hosts"]}</FactRow>
      <FactRow label="Choices">{bet.choices.join(", ")}</FactRow>
      {bet.winningChoice && <FactRow label="Outcome">{bet.winningChoice}</FactRow>}
      {bet.calledBy && (
        <FactRow label="Called">
          <PersonName id={bet.calledBy} />
        </FactRow>
      )}
    </FactSection>
  );
}

/**
 * A ticket's Details. By default it brings its own "Details" button; pass `open` and `onOpenChange` to open it from
 * elsewhere instead (the felt's "+n" seat), with no button.
 */
export function BetDetailsDialog({
  disabled,
  open: controlledOpen,
  onOpenChange,
  ...props
}: Props & {
  disabled?: boolean;
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
}) {
  const [ownOpen, setOwnOpen] = useState(false);
  const controlled = controlledOpen !== undefined;
  const open = controlled ? controlledOpen : ownOpen;
  const setOpen = controlled ? (next: boolean) => onOpenChange?.(next) : setOwnOpen;
  const trigger = (
    <Button
      variant="ghost"
      size="sm"
      disabled={disabled}
      className="h-7 gap-1 px-2 text-xs text-ticket-muted hover:bg-ticket-foreground/10 hover:text-ticket-foreground"
    >
      <Info className="size-3.5" /> Details
    </Button>
  );
  if (disabled && !controlled) return trigger;

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      {!controlled && <DialogTrigger asChild>{trigger}</DialogTrigger>}
      <DialogContent className="flex max-h-[85dvh] max-w-md flex-col gap-4 p-0">
        <BetDetailsBody {...props} dialog onNavigate={() => setOpen(false)} />
      </DialogContent>
    </Dialog>
  );
}

/**
 * What Details shows: the bet's intro (status, mode, question and what the mode is), its timeline, its facts, a sports
 * bet's live stats and who's joined. The proposal sheet's preview shows the same (owner decision, 2026-12-09), with
 * `preview`: the live stats it's given (the draft's, since there's no bet yet) and no one joined.
 */
export function BetDetailsBody({
  dialog = false,
  preview,
  onNavigate,
  ...props
}: Props & {
  /** Inside the Details dialog: its title and description name the dialog. */
  dialog?: boolean;
  /** The proposal sheet's preview: the draft's live stats (null: none to show). */
  preview?: { live: BetLiveStats | null };
  onNavigate?: (() => void) | undefined;
}) {
  const user = useUser();
  const reportBet = useReportBet();
  const { bet } = props;
  const status = ticketStatus(bet);
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  const done = status === "resolved" || status === "washed";
  const steps: { label: string; at?: string | undefined; reached: boolean }[] = [
    { label: "Proposed", at: dateTimeLabel(bet.createdAt), reached: true },
    {
      label: isCardGame(bet.modeId) ? "Cards dealt" : "Picks locked",
      at: dateTimeLabel(bet.lockedAt ?? bet.locksAt),
      reached: status !== "active",
    },
    {
      label: STATUSES[bet.status].label,
      at: bet.closedAt ? dateTimeLabel(bet.closedAt) : undefined,
      reached: done,
    },
  ];

  const Title = dialog ? DialogTitle : "h3";
  const Description = dialog ? DialogDescription : "p";

  // Who's in, from the start; their sides only after lock (yours always).
  const rows = bet.picks
    ? bet.picks.map((p) => ({ id: p.userId, pick: p.choice }))
    : bet.participantIds.map((id) => ({
        id,
        pick: id === user.id ? (bet.myPick ?? "No guess") : "In",
      }));

  return (
    <>
      <div className={cn("flex flex-col space-y-1.5 text-left", dialog && "px-5 pt-5")}>
        <div className="flex items-center gap-2">
          <StatusBadge status={status} />
          <span className="font-mono text-[10px] uppercase tracking-widest text-muted-foreground">
            {mode.name}
          </span>
        </div>
        <Title className="break-words text-2xl font-semibold leading-tight tracking-tight">
          {bet.question}
        </Title>
        <Description className="text-sm text-muted-foreground">{mode.description}</Description>
      </div>

      <ScrollContainer
        isVisible={false}
        className={cn("space-y-4", dialog && "min-h-0 flex-1 px-5 pb-5")}
      >
        <FactSection title="Timeline">
          <ol className="py-2">
            {steps.map((s, i) => (
              <li key={s.label} className="relative flex gap-3 pb-3 last:pb-0">
                {i < steps.length - 1 && (
                  <span className="absolute left-[5px] top-3 h-full w-px bg-border" />
                )}
                <span
                  className={cn(
                    "relative mt-1 size-[11px] shrink-0 rounded-full border-2",
                    s.reached ? "border-primary bg-primary" : "border-muted-foreground",
                  )}
                />
                <div className="flex flex-1 justify-between gap-3 text-sm">
                  <span className={s.reached ? "font-semibold" : "text-muted-foreground"}>
                    {s.label}
                  </span>
                  <span className="font-mono text-xs text-muted-foreground">
                    {s.at ?? (s.reached ? "Earlier" : "Not yet")}
                  </span>
                </div>
              </li>
            ))}
          </ol>
        </FactSection>

        <BetFacts {...props} onNavigate={onNavigate} />

        {preview
          ? preview.live && <LiveStatsView live={preview.live} />
          : bet.gameId && <LiveStats betId={bet.id} />}

        {preview ? null : bet.modeId === "jackblack" ? (
          <JackblackPlayers {...props} />
        ) : bet.modeId === "holdem" ? (
          <HoldemPlayers {...props} />
        ) : (
          <FactSection title={`${rows.length} Joined`}>
            {rows.length > 0 || bet.picks ? (
              rows.length === 0 ? (
                <p className="py-1.5 text-sm text-muted-foreground">Nobody joined.</p>
              ) : (
                rows.map(({ id, pick }) => {
                  const d = bet.deltasCents?.[id];
                  return (
                    <div key={id} className="flex items-center gap-2 py-1.5 text-sm">
                      <PlayerAvatar id={id} table={props.table} />
                      <span className="min-w-0 flex-1 break-words">
                        <PersonName id={id} />
                      </span>
                      <span className="break-words text-muted-foreground">{pick}</span>
                      {d !== undefined && (
                        <span
                          className={cn(
                            "w-16 text-right font-mono text-xs font-bold",
                            d > 0 ? "text-win" : "text-loss",
                          )}
                        >
                          {formatCents(d, true)}
                        </span>
                      )}
                    </div>
                  );
                })
              )
            ) : (
              <p className="py-1.5 text-sm text-muted-foreground">Nobody's in yet.</p>
            )}
          </FactSection>
        )}

        {/* Someone else's bet, where the page can take a report: a custom question is free text. */}
        {!preview && reportBet && bet.proposerId !== user.id && (
          <Button
            variant="ghost"
            size="sm"
            className="h-8 gap-1.5 px-2 text-xs text-muted-foreground"
            onClick={() => {
              onNavigate?.();
              reportBet(bet);
            }}
          >
            <Flag className="size-3.5" /> Report this bet
          </Button>
        )}
      </ScrollContainer>
    </>
  );
}

/**
 * "Live stats", or "Result" once the ticket is resolved or washed (the server freezes the numbers then, and this
 * stops refreshing): what the bet's mode follows (the combined score, the home margin, each player's stat, each team's
 * touchdowns and field goals) when it was proposed, when picks locked, and now, against its line or target; last,
 * the Suggested line at the same points (Spreads, Totals, Player Props). Mounted only while Details is open, so it
 * fetches on demand.
 */
function LiveStats({ betId }: { betId: string }) {
  const live = useBetLiveStats(betId);
  if (live.isPending || live.isError) return null;
  return <LiveStatsView live={live.data} />;
}

function LiveStatsView({ live }: { live: BetLiveStats }) {
  if (live.rows.length === 0 && !live.state) return null;
  const { away, home, status, clock, closed, suggestedLine: line, state } = live;
  const when =
    closed && status === "LIVE"
      ? `called ${clock ? `at ${clock}` : "live"}`
      : status === "LIVE"
        ? (clock ?? "Live")
        : status === "FINAL"
          ? "Final"
          : status === "SCHEDULED"
            ? "Not started"
            : status.toLowerCase();
  return (
    <section className="space-y-1">
      <h4 className="flex items-center justify-between font-mono text-[10px] font-bold uppercase tracking-widest text-primary">
        {closed ? "Result" : "Live stats"}
        <span className="font-normal text-muted-foreground">
          {away.abbreviation} {away.score ?? 0} at {home.abbreviation} {home.score ?? 0}, {when}
        </span>
      </h4>
      <div className="divide-y rounded-lg border bg-surface px-3">
        {state && (
          <div className="py-2 text-sm">
            <span className="block font-semibold">{state.label}</span>
            <span className="mt-0.5 block text-primary">{state.text}</span>
          </div>
        )}
        {live.rows.map((row) => (
          <div key={row.label} className="py-2 text-sm">
            <div className="flex items-baseline justify-between gap-3">
              <span className="min-w-0">
                <span className="block font-semibold">{row.label}</span>
                {row.detail && (
                  <span className="block text-xs text-muted-foreground">{row.detail}</span>
                )}
              </span>
              {row.target !== null && (
                <span className="shrink-0 font-mono text-xs text-muted-foreground">
                  {row.targetLabel ?? "Target"} {row.target}
                </span>
              )}
            </div>
            <Moments
              closed={closed}
              values={[row.proposed, row.locked, row.current].map((v) =>
                v === null ? null : String(v),
              )}
            />
          </div>
        ))}
        {line && (
          <div className="py-2 text-sm">
            <span className="block font-semibold">{line.label}</span>
            {line.detail && (
              <span className="block text-xs text-muted-foreground">{line.detail}</span>
            )}
            <Moments
              closed={closed}
              values={[line.proposed, line.locked, line.current].map((v) =>
                v === null ? null : line.signed && v > 0 ? `+${v}` : String(v),
              )}
            />
          </div>
        )}
      </div>
    </section>
  );
}

/** A tracked number when proposed, at lock and now (or at the result), with "–" for none recorded. */
function Moments({ closed, values }: { closed: boolean; values: (string | null)[] }) {
  const labels = ["Proposed", "At lock", closed ? "Result" : "Now"];
  return (
    <dl className="mt-1.5 grid grid-cols-3 gap-2 text-center">
      {labels.map((label, i) => (
        <div key={label} className="rounded-md bg-muted/50 py-1">
          <dt className="font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
            {label}
          </dt>
          <dd
            className={cn("scoreboard text-lg", i === 2 && "text-primary")}
            aria-label={`${label}: ${values[i] ?? "not recorded"}`}
          >
            {values[i] ?? "–"}
          </dd>
        </div>
      ))}
    </dl>
  );
}
