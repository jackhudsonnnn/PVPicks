import { Lock, Trophy, Undo2 } from "lucide-react";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { useNow } from "@/lib/use-now";
import type { Bet } from "@/features/bets/api";
import { usePerson } from "@/features/people";
import {
  URGENT_SECONDS,
  myResultCents,
  secondsLeft,
  ticketStatus,
  windowLeft,
} from "@/features/bets/ticket-model";
import type { StageProps } from "@/features/bets/components/mode-views";
import { Countdown } from "@/features/bets/components/countdown";
import { SettlerWho } from "@/features/bets/components/outcome-menu";
import { DrainRing } from "@/features/bets/components/widgets/drain-ring";
import { SportsLive } from "@/features/bets/components/sports/sports-live";
import { StakeLine } from "@/features/bets/components/widgets/stake-line";

/**
 * A pick bet live on the felt (U2Pick and the sports modes), under its hero: the pick window draining while it's open;
 * once locked, a sports bet's live numbers (`SportsLive`) or who calls a U2Pick, and your stake (`StakeLine`); then the winning choice and your
 * share, or why it washed.
 */
export function PickStage({ bet, user, expire, peopleKey }: StageProps) {
  const status = ticketStatus(bet);
  const proposer = usePerson(bet.proposerId, user, expire, peopleKey);
  if (status === "active") return <PickWindow bet={bet} />;
  if (status === "pending")
    return (
      <>
        {bet.gameId ? (
          <div className="w-full max-w-xs text-left">
            <SportsLive bet={bet} />
          </div>
        ) : (
          <p className="flex items-center gap-1.5 text-xs text-foreground/80">
            <Lock className="size-3.5" /> Waiting on{" "}
            <SettlerWho bet={bet} proposer={proposer?.name} />
          </p>
        )}
        {bet.viewerIfWin && bet.myPick && (
          <div className="w-full max-w-xs">
            <StakeLine side={bet.myPick} inCents={bet.wagerCents} ifWin={bet.viewerIfWin} />
          </div>
        )}
      </>
    );
  if (status === "resolved")
    return (
      <>
        <p className="flex items-center gap-2 font-display text-xl font-black uppercase text-status-resolved sm:text-2xl">
          <Trophy className="size-5" /> {bet.winningChoice}
        </p>
        <MyResult bet={bet} userId={user.id} />
      </>
    );
  return (
    <p className="flex items-center gap-1.5 text-sm font-semibold text-foreground/80">
      <Undo2 className="size-4" /> {bet.washReason ?? "Washed"}
    </p>
  );
}

/** The pick window as a ring that drains toward lock, with the clock inside. */
function PickWindow({ bet }: { bet: Bet }) {
  const now = useNow(true);
  const left = secondsLeft(bet, now);
  return (
    <div className="relative size-20 sm:size-24">
      <DrainRing
        share={windowLeft(bet, now)}
        urgent={left <= URGENT_SECONDS}
        track
        className="size-full"
      />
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
