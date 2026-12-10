import { Lock, Trophy, Undo2 } from "lucide-react";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import type { Bet } from "@/features/bets/api";
import { usePerson } from "@/features/people";
import { myResultCents, ticketStatus } from "@/features/bets/ticket-model";
import type { StageProps } from "@/features/bets/components/mode-views";
import { SettlerWho } from "@/features/bets/components/outcome-menu";
import { BetWindow } from "@/features/bets/components/bet-window";
import { SportsLive } from "@/features/bets/components/sports/sports-live";
import { StakeLine } from "@/features/bets/components/widgets/stake-line";

/**
 * A pick bet live on the felt (U2Pick and the sports modes), under its hero: while it's open, its sides as thin buttons
 * (when you can pick) over the pick window draining; once locked, a sports bet's live numbers (`SportsLive`) or who
 * calls a U2Pick, and your stake (`StakeLine`); then the winning choice and your share, or why it washed.
 */
export function PickStage({ bet, user, expire, peopleKey, onPick }: StageProps) {
  const status = ticketStatus(bet);
  const proposer = usePerson(bet.proposerId, user, expire, peopleKey);
  if (status === "active")
    return (
      <>
        {onPick && <ChoiceRow choices={bet.choices} mine={bet.myPick} onPick={onPick} />}
        <BetWindow bet={bet} label="Time left to pick" />
      </>
    );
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

/**
 * The bet's sides as a thin row of buttons while you can pick (owner decisions, 2026-12-09). A tap asks to confirm
 * that side right over the felt, the same confirmation as the ticket's, without opening the ticket. Your side, once
 * you're on one, is filled and does nothing; another side asks to switch.
 */
/** Short enough to share a row three across on a phone's felt. */
const SHORT_CHOICE = 8;

/**
 * Columns for the felt's choices, so they never take more than three lines (a bet has 2 to 6): 4 or more go two across;
 * 2 or 3 share one row when they're short, else one per line. Anything still too long is cut short (the confirm shows it
 * whole).
 */
export function choiceColumns(choices: string[]): 1 | 2 | 3 {
  if (choices.length >= 4) return 2;
  if (choices.length === 2 || choices.every((c) => c.length <= SHORT_CHOICE)) {
    return choices.length as 2 | 3;
  }
  return 1;
}

const CHOICE_GRID = { 1: "grid-cols-1", 2: "grid-cols-2", 3: "grid-cols-3" } as const;

function ChoiceRow({
  choices,
  mine,
  onPick,
}: {
  choices: string[];
  mine: string | null | undefined;
  onPick: (choice: string) => void;
}) {
  const columns = choiceColumns(choices);
  return (
    <div
      role="group"
      aria-label="Pick a side"
      className={cn("grid w-full max-w-sm gap-1.5", CHOICE_GRID[columns])}
    >
      {choices.map((choice, i) => {
        const selected = choice === mine;
        // An odd one out on the last line of two columns spans both.
        const spans = columns === 2 && i === choices.length - 1 && choices.length % 2 === 1;
        return (
          <button
            key={choice}
            type="button"
            aria-pressed={selected}
            disabled={selected}
            title={choice}
            onClick={() => onPick(choice)}
            className={cn(
              "h-8 min-w-0 truncate compact:h-6 rounded-full disabled:cursor-default border px-2 text-xs font-semibold transition-colors sm:h-9 sm:text-sm",
              columns > 1 && "px-1.5 text-[11px] tracking-tight sm:text-sm",
              spans && "col-span-2",
              selected
                ? "border-primary bg-primary text-primary-foreground"
                : "border-foreground/25 bg-background/40 text-foreground hover:border-foreground/60",
            )}
          >
            {choice}
          </button>
        );
      })}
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
