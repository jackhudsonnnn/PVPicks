/**
 * The focused bet on the table's felt, played in place rather than on a ticket (owner decision, 2026-12-06): the
 * centerpiece in the middle of the felt (`FeltCenter`) and the dock under it (`FeltDock`) where you pick, call or
 * open the game. The server's projection decides everything shown; nothing here re-derives a rule.
 */
import { useState } from "react";
import { Check, Info, Lock, Play, Trophy, Undo2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { useNow } from "@/lib/use-now";
import type { Bet } from "@/features/bets/api";
import { MODES } from "@/features/bets/modes";
import {
  URGENT_SECONDS,
  activeHint,
  choiceTallies,
  myResultCents,
  secondsLeft,
  ticketStatus,
  windowLeft,
} from "@/features/bets/ticket-model";
import { scoreLine } from "@/features/bets/sports-model";
import { canBetAt, type Table } from "@/features/tables";
import { type User, usePerson } from "@/features/people";
import { useTicker, tickerStatus } from "@/features/sports";
import { Countdown } from "./countdown";
import { TicketProgress } from "./ticket-progress";
import { OutcomeMenu, SettlerWho } from "./outcome-menu";
import { PickConfirm } from "./pick-confirm";
import { HoldemMiniBoard, HoldemStatus } from "./holdem-felt";
import { JackblackMiniHand, JackblackStatus } from "./jackblack-felt";
import type { BetActions } from "./bet-controls";

const isCardGame = (bet: Bet) => bet.modeId === "jackblack" || bet.modeId === "holdem";

interface FeltBetProps {
  bet: Bet;
  table: Table;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
}

/** The middle of the felt: what the bet is, and the one live thing about it right now. */
export function FeltCenter({ bet, user, expire, peopleKey }: FeltBetProps) {
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  const Icon = mode.icon;
  const status = ticketStatus(bet);
  const card = isCardGame(bet);
  const proposer = usePerson(bet.proposerId, user, expire, peopleKey);
  const ticker = useTicker(user.id);
  const game = bet.gameId ? ticker.data?.find((g) => g.id === bet.gameId) : undefined;

  return (
    <div className="flex w-full flex-col items-center gap-2 text-center sm:gap-3">
      <p className="flex items-center gap-1.5 font-mono text-[10px] font-bold uppercase tracking-[0.2em] text-foreground/70 sm:text-xs">
        <Icon className="size-3.5" /> {mode.name}
        {bet.forFun ? " · 4fun" : ` · ${formatCents(bet.wagerCents)} pts`}
      </p>
      {!card && (
        <h2 className="line-clamp-4 break-words font-display text-lg font-bold leading-tight sm:text-2xl">
          {bet.question}
        </h2>
      )}
      {game && (
        <p className="font-mono text-[10px] text-muted-foreground sm:text-xs">
          {scoreLine(game, tickerStatus(game))}
        </p>
      )}
      {card ? (
        <>
          {bet.modeId === "holdem" ? (
            <HoldemMiniBoard bet={bet} user={user} size="lg" />
          ) : (
            <JackblackMiniHand bet={bet} user={user} size="lg" />
          )}
          <p className="font-mono text-[10px] font-bold uppercase tracking-wider sm:text-xs">
            {bet.modeId === "holdem" ? (
              <HoldemStatus bet={bet} user={user} />
            ) : (
              <JackblackStatus bet={bet} user={user} />
            )}
          </p>
        </>
      ) : status === "active" ? (
        <CountdownRing bet={bet} />
      ) : status === "pending" ? (
        bet.gameId ? (
          <div className="w-full max-w-xs text-left">
            <TicketProgress bet={bet} onFelt />
          </div>
        ) : (
          <p className="flex items-center gap-1.5 text-xs text-foreground/80">
            <Lock className="size-3.5" /> Waiting on{" "}
            <SettlerWho bet={bet} proposer={proposer?.name} />
          </p>
        )
      ) : status === "resolved" ? (
        <p className="flex items-center gap-2 font-display text-xl font-black uppercase text-status-resolved sm:text-2xl">
          <Trophy className="size-5" /> {bet.winningChoice}
        </p>
      ) : (
        <p className="flex items-center gap-1.5 text-sm font-semibold text-foreground/80">
          <Undo2 className="size-4" /> {bet.washReason ?? "Washed"}
        </p>
      )}
    </div>
  );
}

/** The pick window as a ring that drains toward lock, with the clock inside. */
function CountdownRing({ bet }: { bet: Bet }) {
  const now = useNow(true);
  const left = secondsLeft(bet, now);
  const share = windowLeft(bet, now);
  const radius = 44;
  const around = 2 * Math.PI * radius;
  return (
    <div className="relative size-20 sm:size-24">
      <svg viewBox="0 0 100 100" className="size-full -rotate-90" aria-hidden>
        <circle
          cx="50"
          cy="50"
          r={radius}
          className="fill-none stroke-foreground/15"
          strokeWidth="6"
        />
        <circle
          cx="50"
          cy="50"
          r={radius}
          className={cn(
            "fill-none transition-[stroke-dashoffset,stroke] duration-1000 ease-linear",
            left <= URGENT_SECONDS ? "stroke-loss" : "stroke-status-active",
          )}
          strokeWidth="6"
          strokeLinecap="round"
          strokeDasharray={around}
          strokeDashoffset={around * (1 - share)}
        />
      </svg>
      <span className="absolute inset-0 flex items-center justify-center">
        <Countdown seconds={left} label="Time left to pick" className="text-lg sm:text-xl" />
      </span>
    </div>
  );
}

/**
 * Under the felt: the bet's choices (tap to pick, tap your pick to clear it; tallies once picks lock), the one-line
 * state, calling or overriding the result when the server allows, and Details. Card games open their game here until
 * they're played on the felt itself.
 */
export function FeltDock({
  bet,
  table,
  user,
  expire,
  peopleKey,
  actions,
  onDetails,
  onPlay,
}: FeltBetProps & {
  actions: BetActions;
  onDetails: () => void;
  onPlay: () => void;
}) {
  const status = ticketStatus(bet);
  const now = useNow(status === "active");
  const left = secondsLeft(bet, now);
  const canBet = canBetAt(table, user.id);
  const blocked = actions.busy || !!actions.pending || !!actions.storageError;
  const canPick = status === "active" && canBet && left > 0 && !blocked;
  const tallies = choiceTallies(bet);
  const result = myResultCents(bet, user.id);
  const proposer = usePerson(bet.proposerId, user, expire, peopleKey);
  const [confirming, setConfirming] = useState<string | null>(null);
  const canOverride = bet.viewerCanOverride;
  const details = (
    <Button
      size="sm"
      variant="ghost"
      className="h-7 shrink-0 gap-1.5 px-2"
      onClick={onDetails}
      aria-label="Details"
    >
      <Info className="size-3.5" />
      <span className="hidden sm:inline">Details</span>
    </Button>
  );

  if (isCardGame(bet)) {
    return (
      <Dock>
        <div className="flex items-center gap-2">
          <Button variant="hero" className="h-10 flex-1" onClick={onPlay}>
            <Play /> {status === "active" ? "Open game" : "Play"}
          </Button>
          {details}
        </div>
      </Dock>
    );
  }

  return (
    <Dock>
      <ul
        className={cn("grid gap-1.5", bet.choices.length > 1 && "grid-cols-2")}
        aria-label="Choices"
      >
        {bet.choices.map((choice) => {
          const tally = tallies?.find((t) => t.choice === choice);
          const selected = bet.myPick === choice;
          const winner = status === "resolved" && bet.winningChoice === choice;
          return (
            <li key={choice} className="min-w-0">
              <button
                type="button"
                disabled={!canPick}
                aria-pressed={selected}
                onClick={() =>
                  selected
                    ? actions.start({ kind: "clear", tableId: table.id, betId: bet.id })
                    : setConfirming(choice)
                }
                className={cn(
                  "relative flex min-h-10 w-full items-center gap-2 overflow-hidden rounded-lg border border-foreground/20 px-2.5 py-1.5 text-left text-sm font-semibold transition-all disabled:cursor-default",
                  canPick && "hover:border-foreground/60 active:scale-[0.98]",
                  selected && "border-foreground bg-foreground text-background",
                  winner && "border-status-resolved bg-status-resolved text-primary-foreground",
                )}
              >
                {tally && !selected && !winner && (
                  <span
                    className="absolute inset-y-0 left-0 bg-foreground/10 transition-[width] duration-700"
                    style={{ width: `${tally.pct}%` }}
                  />
                )}
                {(selected || winner) &&
                  (winner ? (
                    <Trophy className="relative size-3.5 shrink-0" />
                  ) : (
                    <Check className="relative size-3.5 shrink-0" />
                  ))}
                <span className="relative line-clamp-2 flex-1 break-words leading-tight">
                  {choice}
                </span>
                {tally && (
                  <span className="relative font-mono text-[11px] opacity-80">{tally.count}</span>
                )}
              </button>
            </li>
          );
        })}
      </ul>
      <div className="mt-1.5 flex min-h-7 items-center justify-between gap-2 text-xs">
        <p className="min-w-0 truncate text-muted-foreground">
          {status === "active" ? (
            activeHint(bet, canBet, formatCents(bet.wagerCents))
          ) : status === "pending" ? (
            <span className="flex items-center gap-1.5">
              <Lock className="size-3.5 shrink-0" />
              {bet.gameId ? (
                "Locked · settles from the feed"
              ) : bet.viewerCanCall ? (
                "Locked · you can call it"
              ) : (
                <>
                  Locked · waiting on <SettlerWho bet={bet} proposer={proposer?.name} />
                </>
              )}
            </span>
          ) : status === "washed" ? (
            "Washed, wagers returned"
          ) : result !== null ? (
            <span
              className={cn(
                "font-semibold",
                result > 0 ? "text-win" : result < 0 ? "text-loss" : "text-foreground",
              )}
            >
              {result > 0 ? "You're up" : result < 0 ? "You're down" : "You broke even"}{" "}
              {formatCents(result, true)} pts
            </span>
          ) : (
            "Settled"
          )}
        </p>
        <div className="flex shrink-0 items-center">
          {status === "pending" && !bet.gameId && bet.viewerCanCall ? (
            <OutcomeMenu
              bet={bet}
              tableId={table.id}
              actions={actions}
              disabled={blocked}
              variant="ghost"
            />
          ) : (
            canOverride && (
              <OutcomeMenu
                bet={bet}
                tableId={table.id}
                actions={actions}
                disabled={blocked}
                override
                variant="ghost"
              />
            )
          )}
          {details}
        </div>
      </div>
      <PickConfirm
        bet={bet}
        tableId={table.id}
        choice={confirming}
        actions={actions}
        onClose={() => setConfirming(null)}
      />
    </Dock>
  );
}

function Dock({ children }: { children: React.ReactNode }) {
  return (
    <div className="on-felt mx-auto w-full max-w-xl rounded-2xl border bg-felt-rim p-2 text-foreground shadow-lg">
      {children}
    </div>
  );
}
