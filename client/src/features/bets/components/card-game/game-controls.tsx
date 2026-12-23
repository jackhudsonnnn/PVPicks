import { useState, type ReactNode } from "react";
import type { Bet } from "@/features/bets/api";
import { type Table, type TableSummary } from "@/features/tables";
import { useUser } from "@/features/people";
import { useNow } from "@/lib/use-now";
import { secondsLeft, ticketStatus } from "@/features/bets/ticket-model";
import { gamePlayers, type CardGame } from "@/features/bets/card-game";
import { useCardGame } from "@/features/bets/use-card-game";
import type { GameAction } from "@/features/bets/card-moves";
import type { BetActions } from "@/features/bets/components/bet-controls";
import { JoinControls, RunItBack } from "@/features/bets/components/card-game/play-area";
import { GameMoves, RaisePanel } from "@/features/bets/components/card-game/game-moves";

/**
 * What a card game shows you in its buttons row right now: one decision for every card game, used by its ticket and
 * by the table's felt (owner decision, 2026-12-08: the felt and the ticket play the same game the same way). `node`
 * is the row; `raise` is a raise's amount, open after Raise…, taking over the space above it.
 */
export interface GameControls {
  node: ReactNode;
  raise?: ReactNode;
  /** The row is your in-game buttons with one you may tap now (the felt shows only these). */
  inGame: boolean;
}

const NONE: GameControls = { node: null, inGame: false };

const blockedBy = (actions: BetActions | undefined) =>
  !actions || actions.busy || !!actions.pending || !!actions.storageError;

/**
 * A card game's buttons: Run it back once it's over; join or leave while the window is open; then the moves the
 * server sent (`moves`: yours on your turn, the dealer's button, pre-moves while you wait). Raise… opens the amount,
 * which closes when the turn moves on.
 */
export function useGameControls({
  bet,
  table,
  game,
  actions,
  left,
}: {
  /** None while the felt has no bet in focus: no controls. */
  bet: Bet | undefined;
  table: Table | TableSummary;
  game: CardGame | undefined;
  /** None in a preview. */
  actions: BetActions | undefined;
  /** Seconds left in the join window. */
  left: number;
}): GameControls {
  const user = useUser();
  const [raising, setRaising] = useState(false);
  const raiseMove = game?.moves?.options.find((m) => m.action === "raise");
  // A raise panel left open closes when the turn moves on.
  if (raising && !raiseMove) setRaising(false);
  if (!bet || !game || !actions) return NONE;
  const status = ticketStatus(bet);
  const disabled = blockedBy(actions);
  const ids = { tableId: table.id, betId: bet.id };
  if (status === "resolved" || status === "washed")
    return {
      inGame: false,
      node: (
        <RunItBack
          rematch={bet.rematch}
          canRun={bet.viewerCanRematch}
          disabled={disabled}
          onRun={() => actions.start({ kind: "rematch", ...ids })}
        />
      ),
    };
  const joined = gamePlayers(game).includes(user.id);
  if (status === "active" && (joined || bet.viewerCanJoin) && left > 0) {
    return {
      inGame: false,
      node: (
        <JoinControls
          joined={joined}
          disabled={disabled}
          onJoin={() => actions.start({ kind: "seat", ...ids, join: true })}
          onLeave={() => actions.start({ kind: "seat", ...ids, join: false })}
        />
      ),
    };
  }
  if (!game.moves) return NONE;
  const play = (action: GameAction, amount?: number) =>
    actions.start({ kind: "play", ...ids, action, ...(amount === undefined ? {} : { amount }) });
  // Keyed by what you face, so a new bet to call resets the buttons and the amount.
  const facing = game.moves.options.map((m) => `${m.action}${m.amount ?? ""}${m.min ?? ""}`).join();
  const holdem = game.mode === "holdem" ? game : undefined;
  return {
    inGame: game.moves.options.some((m) => m.enabled),
    node: (
      <GameMoves
        key={facing}
        moves={game.moves.options}
        disabled={disabled}
        onMove={play}
        onRaise={() => setRaising(true)}
      />
    ),
    raise:
      raising && raiseMove ? (
        <RaisePanel
          key={facing}
          raise={raiseMove}
          toCall={game.moves.options.find((m) => m.action === "call")?.amount ?? 0}
          pot={holdem?.pot ?? 0}
          currentBet={holdem?.currentBet ?? 0}
          step={holdem?.smallBlindCents ?? 1}
          disabled={disabled}
          onMove={play}
          onClose={() => setRaising(false)}
        />
      ) : undefined,
  };
}

/**
 * The focused card game's in-game buttons for the table's felt, from the same game cache and the same decision as its
 * ticket, when one of them is yours to tap now (moves on your turn, the dealer's button, pre-moves while you wait);
 * or a finished game's Run it back; otherwise nothing, and the felt keeps Bet and Open ticket (Jackblack's greyed
 * moves stay on the ticket). Joining has its own place there. Nothing for a pick bet.
 */
export function useFeltGameControls(
  bet: Bet | undefined,
  table: Table,
  actions: BetActions,
): GameControls {
  const live = !!bet && (bet.status === "ACTIVE" || bet.status === "PENDING");
  const now = useNow(live);
  const game = useCardGame(bet, live).data;
  const controls = useGameControls({
    bet,
    table,
    game: bet ? game : undefined,
    actions,
    left: bet ? secondsLeft(bet, now) : 0,
  });
  // A finished game's Run it back (or the rematch you're in) takes the same strip, so the table can play it again
  // without opening the ticket; the server says when it's offered.
  const finished = !!bet && (bet.status === "SETTLED" || bet.status === "WASHED");
  const runItBack =
    finished && (bet.viewerCanRematch || (bet.rematch?.status === "ACTIVE" && bet.rematch.joined));
  return controls.inGame || runItBack ? controls : NONE;
}
