import { formatCents } from "@/lib/money";
import { ticketStatus } from "@/features/bets/ticket-model";

import { gameOf, gamePlayers } from "@/features/bets/card-game";
import { useCardGame } from "@/features/bets/use-card-game";
import type { StageProps } from "@/features/bets/components/mode-views";
import { CardRow } from "@/features/bets/components/widgets/playing-cards";
import { StageNote } from "@/features/bets/components/widgets/stage-note";
import { BetWindow } from "@/features/bets/components/bet-window";

/**
 * Hold'em in the middle of the table's felt: the board (five cards face down before the flop, then the flop, turn and
 * river turned over), inside the join window's draining border with "N in" while seats fill, then the pot (owner decision, 2026-12-09: no "your move"
 * pulse; the turn ring and the move buttons already say it). The seats' marks come from `useHoldemSeatMarks`.
 */
export function HoldemStage({ bet }: StageProps) {
  const status = ticketStatus(bet);
  const data = gameOf(useCardGame(bet, status === "active" || status === "pending").data, "holdem");
  const board = data?.phase === "play" ? (data.board ?? []) : (data?.history?.at(-1)?.board ?? []);
  const waiting = !data || data.phase === "waiting";
  return (
    <>
      {waiting ? (
        // The join window drains around the board it's about to deal.
        <BetWindow
          bet={bet}
          label="Time left to join"
          note={`${data ? gamePlayers(data).length : 1} in`}
          className="w-auto"
        >
          <CardRow cards={board} slots={5} size="fluid" />
        </BetWindow>
      ) : (
        <>
          <CardRow cards={board} slots={5} size="fluid" />
          {data.phase === "play" && <StageNote>Pot {formatCents(data.pot ?? 0)}</StageNote>}
        </>
      )}
    </>
  );
}
