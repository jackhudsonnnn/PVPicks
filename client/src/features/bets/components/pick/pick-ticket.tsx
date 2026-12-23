import { useState } from "react";
import { Check, EyeOff, Lock, ShieldAlert, Trophy, Undo2 } from "lucide-react";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { useNow } from "@/lib/use-now";
import { canBetAt } from "@/features/tables";
import { usePerson, useUser } from "@/features/people";
import {
  activeHint,
  choiceTallies,
  exitSecondsLeft,
  myResultCents,
  secondsLeft,
  ticketStatus,
  withSentPick,
} from "@/features/bets/ticket-model";
import { useBetScoreLine } from "@/features/bets/live-stats";
import { TicketByline } from "@/features/bets/components/ticket-byline";
import { TicketFrame } from "@/features/bets/components/ticket-frame";
import type { TicketProps } from "@/features/bets/components/mode-views";
import { OutcomeMenu, SettlerLabel, SettlerWho } from "@/features/bets/components/outcome-menu";
import { SportsLive } from "@/features/bets/components/sports/sports-live";
import { ifWinText } from "@/features/bets/if-win";
import { PickConfirm } from "./pick-confirm";

/**
 * A pick bet as a ticket (U2Pick and the sports modes): tap a choice to pick (asks first), tap your pick again to
 * clear it, call the result from the locked ticket when your settler rule allows. A sports bet shows its game's score
 * under the mode and its live numbers under the question (`SportsLive`), open or locked.
 */
export function PickTicket({ bet: served, table, className, actions, suggest }: TicketProps) {
  // A pick or clear on its way shows at once; the server's answer (or refusal) replaces it.
  const bet = withSentPick(served, actions?.sending);
  const user = useUser();
  const preview = !actions;
  const status = ticketStatus(bet);
  const settledOrLocked = status === "pending" || status === "resolved" || status === "washed";
  const now = useNow(status === "active" && !preview);
  const left = secondsLeft(bet, now);
  const tallies = choiceTallies(bet);
  const ifWin = bet.myPick ? (bet.viewerIfWin ?? null) : null;
  const result = myResultCents(bet, user.id);
  const canBet = canBetAt(table);
  const blocked = !actions || actions.busy || !!actions.pending || !!actions.storageError;
  const canPick = status === "active" && canBet && left > 0 && !blocked;
  // Picks closed: for the exit window, your own pick still clears, which takes you out (the server enforces it).
  const closed = status === "active" && left === 0;
  const leaving = closed && exitSecondsLeft(bet, now) > 0;
  const canLeave = leaving && !!bet.myPick && !blocked;
  const proposer = usePerson(bet.proposerId);
  const score = useBetScoreLine(bet);
  // Every sports bet settles from the feed (U2Pick is called by its settlers).
  const sports = !!bet.gameId;
  // The server says who may override (hosts, sports bets, before points settle) or call a result.
  const canOverride = !!actions && bet.viewerCanOverride;
  const wager = formatCents(bet.wagerCents);
  const [confirming, setConfirming] = useState<string | null>(null);

  return (
    <TicketFrame
      bet={bet}
      table={table}
      preview={preview}
      now={now}
      clockLabel="Time left to change your pick"
      subtitle={
        sports ? (
          (score ?? "Game")
        ) : (
          <span className="inline-block first-letter:uppercase">
            <SettlerLabel bet={bet} proposer={proposer?.name} />
          </span>
        )
      }
      stats={[
        { label: "Wager", value: bet.forFun ? "4fun" : wager },
        // Locked and you're in: what comes back if your pick wins. Otherwise how many are in.
        ifWin === null
          ? { label: "Participants", value: bet.pickCount }
          : { label: "If you win", value: ifWinText(bet.wagerCents, ifWin) },
      ]}
      suggest={suggest}
      className={className}
    >
      {/* Who proposed it and Details right under the perforation, as on card-game tickets; then the question and
          what's under it, as one block. */}
      <TicketByline bet={bet} table={table} preview={preview} />
      <div className="flex flex-col gap-3">
        <h3 className="break-words font-display text-2xl font-bold leading-tight">
          {bet.question}
        </h3>
        {!preview && sports && <SportsLive bet={bet} />}
        {bet.forFun && (
          <div className="flex flex-wrap gap-1.5">
            <span className="rounded-full bg-ticket-foreground px-2 py-0.5 font-mono text-[10px] font-bold uppercase text-ticket">
              4fun
            </span>
          </div>
        )}
      </div>

      <ul className="space-y-2" aria-label="Choices">
        {bet.choices.map((choice) => {
          const tally = tallies?.find((t) => t.choice === choice);
          const selected = bet.myPick === choice;
          const winner = status === "resolved" && bet.winningChoice === choice;
          const enabled = canPick || (canLeave && selected);
          return (
            <li key={choice}>
              <button
                type="button"
                disabled={!enabled}
                aria-pressed={selected}
                onClick={() =>
                  selected
                    ? actions?.start({ kind: "clear", tableId: table.id, betId: bet.id })
                    : setConfirming(choice)
                }
                className={cn(
                  "relative flex w-full items-center gap-3 overflow-hidden rounded-lg border px-3 py-2.5 text-left text-sm font-semibold transition-all",
                  "border-ticket-foreground/15 disabled:cursor-default",
                  enabled && "hover:border-ticket-foreground/60 active:scale-[0.99]",
                  // Out of reach, and plainly so: a suggested bet isn't one yet, and once picks lock (pending,
                  // resolved, washed) the other choices fade; your pick and the winner keep their look.
                  (suggest || (settledOrLocked && !selected && !winner)) &&
                    "border-dashed text-ticket-muted opacity-60",
                  selected && "border-ticket-foreground bg-ticket-foreground text-ticket",
                  winner && "border-status-resolved bg-status-resolved text-primary-foreground",
                )}
              >
                {tally && !selected && !winner && (
                  <span
                    className="absolute inset-y-0 left-0 bg-ticket-foreground/8"
                    style={{ width: `${tally.pct}%` }}
                  />
                )}
                <span
                  className={cn(
                    "relative flex size-5 shrink-0 items-center justify-center rounded-full border",
                    selected || winner ? "border-current" : "border-ticket-foreground/30",
                  )}
                >
                  {winner ? (
                    <Trophy className="size-3" />
                  ) : (
                    selected && <Check className="size-3" />
                  )}
                </span>
                <span className="relative flex-1 break-words">{choice}</span>
                {tally && (
                  <span className="relative flex gap-3 font-mono text-[11px] opacity-80">
                    <span>{tally.count} in</span>
                    <span>{tally.pct}%</span>
                  </span>
                )}
              </button>
            </li>
          );
        })}
      </ul>

      {status === "active" && (
        // Override shares the hint's row while picks are open.
        <div className="flex items-center justify-between gap-3">
          <p className="flex min-w-0 items-center gap-2 text-xs text-ticket-muted">
            <EyeOff className="size-3.5 shrink-0" />
            {activeHint(bet, table.betting.pickReason, wager, closed ? { leaving } : null)}
          </p>
          {canOverride && (
            <OutcomeMenu
              bet={bet}
              tableId={table.id}
              actions={actions!}
              disabled={blocked}
              override
            />
          )}
        </div>
      )}
      {status === "pending" && (
        <div className="flex items-center justify-between gap-2 rounded-lg bg-status-pending/20 px-3 py-2 text-xs font-medium">
          <span className="flex items-center gap-2">
            <Lock className="size-3.5" /> Locked
          </span>
          {sports ? (
            canOverride ? (
              <OutcomeMenu
                bet={bet}
                tableId={table.id}
                actions={actions!}
                disabled={blocked}
                override
              />
            ) : (
              <span className="text-right text-ticket-muted">Settles from the feed</span>
            )
          ) : actions && bet.viewerCanCall ? (
            <OutcomeMenu bet={bet} tableId={table.id} actions={actions} disabled={blocked} />
          ) : (
            <span className="text-right text-ticket-muted">
              Waiting on <SettlerWho bet={bet} proposer={proposer?.name} />
            </span>
          )}
        </div>
      )}
      {status === "resolved" && result !== null && (
        <div
          className={cn(
            "flex items-center justify-between rounded-lg px-3 py-2",
            result > 0 ? "bg-win/20" : result < 0 ? "bg-loss/15" : "bg-ticket-foreground/8",
          )}
        >
          <span className="text-xs font-semibold uppercase tracking-wider">
            {result > 0 ? "You won" : result < 0 ? "You lost" : "Broke even"}
          </span>
          <span
            className={cn(
              "scoreboard text-2xl",
              result > 0 ? "text-win" : result < 0 ? "text-loss" : "text-ticket-foreground",
            )}
          >
            {formatCents(result, true)} pts
          </span>
        </div>
      )}
      {status === "washed" && (
        <div className="flex items-center gap-2 rounded-lg bg-status-washed/20 px-3 py-2 text-xs font-medium">
          <Undo2 className="size-3.5" /> {bet.washReason ?? "Washed"}, wagers returned
        </div>
      )}

      {bet.overriddenAt && (
        <p className="flex items-center gap-1.5 text-xs text-ticket-muted">
          <ShieldAlert className="size-3.5" /> Result set by a host
        </p>
      )}
      {canOverride && status !== "pending" && status !== "active" && (
        <div className="flex justify-end">
          <OutcomeMenu
            bet={bet}
            tableId={table.id}
            actions={actions!}
            disabled={blocked}
            override
          />
        </div>
      )}

      <PickConfirm
        bet={bet}
        tableId={table.id}
        choice={confirming}
        actions={actions}
        onClose={() => setConfirming(null)}
      />
    </TicketFrame>
  );
}
