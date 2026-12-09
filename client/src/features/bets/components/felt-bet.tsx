/**
 * The focused bet in the middle of the table's felt: what it is and the one live thing about it right now. Picking and
 * calling happen on its ticket, opened from under the felt; a card game is also played from the felt's bottom row
 * (`useFeltGameControls`). The server's projection decides everything
 * shown; nothing here re-derives a rule.
 */
import { Lock, Trophy, Undo2 } from "lucide-react";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { useNow } from "@/lib/use-now";
import type { Bet } from "@/features/bets/api";
import { MODES, isCardGame } from "@/features/bets/modes";
import {
  URGENT_SECONDS,
  myResultCents,
  secondsLeft,
  ticketStatus,
  windowLeft,
} from "@/features/bets/ticket-model";
import { scoreLine } from "@/features/bets/sports-model";
import type { Table } from "@/features/tables";
import { type User, usePerson } from "@/features/people";
import { useTicker, tickerStatus } from "@/features/sports";
import { Countdown } from "./countdown";
import { TicketProgress } from "./ticket-progress";
import { SettlerWho } from "./outcome-menu";
import { HoldemMiniBoard, HoldemStatus } from "./holdem-felt";
import { JackblackStage, JackblackStatus } from "./jackblack-felt";

interface FeltBetProps {
  bet: Bet;
  table: Table;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
  /** A big phone's felt: the header and Jackblack's hands a size up (`sm` already is). */
  roomy?: boolean;
}

/** The middle of the felt: what the bet is, and the one live thing about it right now. */
export function FeltCenter({ bet, user, expire, peopleKey, roomy = false }: FeltBetProps) {
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  const Icon = mode.icon;
  const status = ticketStatus(bet);
  const card = isCardGame(bet.modeId);
  const proposer = usePerson(bet.proposerId, user, expire, peopleKey);
  const ticker = useTicker(user.id);
  const game = bet.gameId ? ticker.data?.find((g) => g.id === bet.gameId) : undefined;

  return (
    <div className="flex w-full flex-col items-center gap-2 text-center sm:gap-3">
      {/* The mode and the wager on their own lines (white, then green), the icon as tall as both. */}
      <div
        className={cn(
          "flex items-center gap-2 font-mono font-bold uppercase leading-tight tracking-[0.2em]",
          roomy ? "text-xs" : "text-[10px] sm:text-xs",
        )}
      >
        <Icon
          className={cn("shrink-0 text-foreground", roomy ? "size-8" : "size-6 sm:size-8")}
          aria-hidden
        />
        <div className="text-left">
          <p className="text-foreground">{mode.name}</p>
          <p className="text-primary">
            {bet.forFun ? "4fun" : `${formatCents(bet.wagerCents)} pts`}
          </p>
        </div>
      </div>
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
          {/* Hold'em's board; Jackblack's dealer hand and the hand being played. */}
          {bet.modeId === "holdem" ? (
            <HoldemMiniBoard bet={bet} user={user} size="lg" />
          ) : (
            <JackblackStage
              bet={bet}
              user={user}
              expire={expire}
              peopleKey={peopleKey}
              roomy={roomy}
            />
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
        <>
          <p className="flex items-center gap-2 font-display text-xl font-black uppercase text-status-resolved sm:text-2xl">
            <Trophy className="size-5" /> {bet.winningChoice}
          </p>
          <MyResult bet={bet} userId={user.id} />
        </>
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

/** Your share of a resolved bet, when you were in it. */
function MyResult({ bet, userId }: { bet: Bet; userId: string }) {
  const result = myResultCents(bet, userId);
  if (result === null) return null;
  return (
    <p
      className={cn(
        "text-sm font-semibold",
        result > 0 ? "text-win" : result < 0 ? "text-loss" : "text-foreground",
      )}
    >
      {result > 0 ? "You're up" : result < 0 ? "You're down" : "You broke even"}{" "}
      {formatCents(result, true)} pts
    </p>
  );
}
