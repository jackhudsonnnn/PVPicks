import { Lock, Trophy, Undo2 } from "lucide-react";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import type { Bet } from "@/features/bets/api";
import { useNow } from "@/lib/use-now";
import { usePerson, useUser } from "@/features/people";
import {
  type ChoiceTally,
  choiceTallies,
  exitSecondsLeft,
  myResultCents,
  secondsLeft,
  ticketStatus,
} from "@/features/bets/ticket-model";
import type { StageProps } from "@/features/bets/components/mode-views";
import { SettlerWho } from "@/features/bets/components/outcome-menu";
import { BetWindow } from "@/features/bets/components/bet-window";
import { SportsLive } from "@/features/bets/components/sports/sports-live";
import { StakeLine } from "@/features/bets/components/widgets/stake-line";

/**
 * A pick bet live on the felt (U2Pick and the sports modes), under its hero. A sports bet's live numbers (`SportsLive`,
 * its mode's own widget: a player prop's player and bar, Spreads' arrows) show while it's open and once locked, as on
 * its ticket (owner decision, 2026-12-13), except at the felt's tight look while it's open, and whenever the felt's
 * middle overflows (owner decision, 2026-12-19): the sides need the room, and the ticket still tracks them. While it's open, its sides as thin buttons (read-only when you can't pick)
 * sit inside the pick window's draining border. Once locked the same row stays (owner decision, 2026-12-14), read-only,
 * with how many picked each side, yours outlined, and the winner lit once it's called: the split the seats can't show
 * when most of the table sits in "+N others". Around it: who calls a U2Pick and your stake (`StakeLine`) while it's
 * pending, your share once resolved, or why it washed.
 */
export function PickStage({ bet, onPick }: StageProps) {
  const user = useUser();
  const status = ticketStatus(bet);
  const proposer = usePerson(bet.proposerId);
  if (status === "active")
    return (
      <>
        {/* No room at the tight look beside the sides: the ticket still has them, and the felt once it locks. */}
        {bet.gameId && <Live bet={bet} className="tight:hidden" />}
        <OpenSides bet={bet} onPick={onPick} />
      </>
    );
  if (status === "pending")
    return (
      <>
        {bet.gameId ? (
          <Live bet={bet} />
        ) : (
          <p className="flex items-center gap-1.5 text-xs text-foreground/80">
            <Lock className="size-3.5" /> Waiting on{" "}
            <SettlerWho bet={bet} proposer={proposer?.name} />
          </p>
        )}
        <LockedSides bet={bet} />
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
        <LockedSides bet={bet} />
        <MyResult bet={bet} userId={user.id} />
      </>
    );
  return (
    <>
      {bet.picks && bet.picks.length > 0 && <LockedSides bet={bet} />}
      <p className="flex items-center gap-1.5 text-sm font-semibold text-foreground/80">
        <Undo2 className="size-4" /> {bet.washReason ?? "Washed"}
      </p>
    </>
  );
}

/**
 * An open bet's sides in its draining window. Once picks close, for the exit window only your own side stays a button:
 * tapping it takes you out, as it clears your pick while picks are open.
 */
function OpenSides({ bet, onPick }: Pick<StageProps, "bet" | "onPick">) {
  const now = useNow(true);
  const closed = secondsLeft(bet, now) === 0;
  const leaving = closed && !!bet.myPick && exitSecondsLeft(bet, now) > 0;
  return (
    <BetWindow
      bet={bet}
      label="Time left to pick"
      note={leaving && onPick ? "Tap your pick to leave" : undefined}
      className="max-w-sm"
    >
      <ChoiceRow
        choices={bet.choices}
        mine={bet.myPick}
        onPick={!closed || leaving ? onPick : undefined}
        onlyMine={closed}
      />
    </BetWindow>
  );
}

/** A locked bet's sides where the pick window held them, with the split, your side and the winner. */
function LockedSides({ bet }: { bet: Bet }) {
  return (
    // The pick window's own inset, so the row doesn't shift when its border goes.
    <div className="w-full max-w-sm px-2.5">
      <ChoiceRow
        choices={bet.choices}
        mine={bet.myPick}
        tallies={choiceTallies(bet)}
        winner={ticketStatus(bet) === "resolved" ? bet.winningChoice : null}
      />
    </div>
  );
}

/** A sports bet's live numbers, at the width the felt's middle gives them. */
function Live({ bet, className }: { bet: Bet; className?: string }) {
  return (
    // `felt-stats`: the first thing the felt's middle drops when it overflows (FeltCenter).
    <div className={cn("felt-stats w-full max-w-xs text-left", className)}>
      <SportsLive bet={bet} />
    </div>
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
  onlyMine = false,
  tallies,
  winner,
}: {
  choices: string[];
  mine: string | null | undefined;
  /** Absent when you can't pick (watching, or a host turned betting off for you): the sides show read-only. */
  onPick?: ((choice: string) => void) | undefined;
  /** Picks have closed: only your side can still be tapped (to leave). */
  onlyMine?: boolean;
  /** Once locked: how many picked each side. */
  tallies?: ChoiceTally[] | null;
  /** Once called: the side that won; the others dim. */
  winner?: string | null | undefined;
}) {
  const columns = choiceColumns(choices);
  const locked = tallies !== undefined;
  return (
    <div
      role={onPick ? "group" : "list"}
      aria-label={onPick ? "Pick a side" : "Sides"}
      className={cn("grid w-full gap-1.5", CHOICE_GRID[columns])}
    >
      {choices.map((choice, i) => {
        const selected = choice === mine;
        // An odd one out on the last line of two columns spans both.
        const spans = columns === 2 && i === choices.length - 1 && choices.length % 2 === 1;
        const won = !!winner && choice === winner;
        const count = tallies?.find((tally) => tally.choice === choice)?.count;
        const look = cn(
          "flex h-8 min-w-0 items-center justify-center gap-1 compact:h-6 rounded-full border px-2 text-xs font-semibold transition-colors sm:h-9 sm:text-sm",
          columns > 1 && "px-1.5 text-[11px] tracking-tight sm:text-sm",
          spans && "col-span-2",
          won
            ? "border-status-resolved bg-status-resolved text-primary-foreground"
            : selected && !locked
              ? "border-primary bg-primary text-primary-foreground"
              : "border-foreground/25 bg-background/40 text-foreground",
          // Locked, your side is outlined rather than filled, so the winner's fill stands apart from it.
          locked && selected && !won && "border-2 border-primary",
          locked && selected && won && "ring-2 ring-primary ring-offset-1 ring-offset-background",
          winner && !won && "opacity-60",
        );
        return onPick ? (
          <button
            key={choice}
            type="button"
            aria-pressed={selected}
            disabled={onlyMine && !selected}
            title={selected ? `${choice} (tap again to ${onlyMine ? "leave" : "clear"})` : choice}
            onClick={() => onPick(choice)}
            className={cn(
              look,
              !selected && !onlyMine && "hover:border-foreground/60",
              onlyMine && !selected && "opacity-60",
            )}
          >
            <span className="truncate">{choice}</span>
          </button>
        ) : (
          <span
            key={choice}
            role="listitem"
            title={choice}
            aria-label={[
              choice,
              count !== undefined && `${count} ${count === 1 ? "pick" : "picks"}`,
              selected && "your side",
              won && "won",
            ]
              .filter(Boolean)
              .join(", ")}
            className={cn(look, "relative", !locked && "opacity-80")}
          >
            {won && <Trophy className="size-3 shrink-0" aria-hidden />}
            <span className="truncate">{choice}</span>
            {/* A badge on the corner, so the side keeps its whole width; none at the felt's tight look (the
                ticket has it). */}
            {count !== undefined && (
              <span
                aria-hidden
                className="absolute -right-1 -top-1.5 min-w-4 rounded-full bg-foreground px-1 text-center font-mono text-[9px] font-bold leading-4 text-background tight:hidden"
              >
                {count}
              </span>
            )}
          </span>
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
