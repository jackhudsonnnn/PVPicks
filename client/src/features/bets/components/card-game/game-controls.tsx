import { useState, type ReactNode } from "react";
import type { Bet } from "@/features/bets/api";
import { canBetAt, type Table, type TableSummary } from "@/features/tables";
import type { User } from "@/features/people";
import { useNow } from "@/lib/use-now";
import { secondsLeft, ticketStatus } from "@/features/bets/ticket-model";
import {
  deciding,
  mySeat,
  playersOf,
  rulesFromConfig,
  stillToPlay,
  type JackblackGame,
} from "@/features/bets/jackblack";
import {
  holdemPlayers,
  holdemRulesFromConfig,
  type HoldemGame,
  type HoldemMove,
} from "@/features/bets/holdem";
import { useJackblackGame } from "@/features/bets/jackblack-game";
import { useHoldemGame } from "@/features/bets/holdem-game";
import type { BetActions } from "@/features/bets/components/bet-controls";
import { JoinControls, RunItBack } from "@/features/bets/components/card-game/play-area";
import {
  DealerButton,
  PlayControls,
} from "@/features/bets/components/jackblack/jackblack-controls";
import { Moves, PreMoves, RaisePanel } from "@/features/bets/components/holdem/holdem-controls";

/**
 * Which buttons a card game shows you right now, and the buttons themselves: one decision per game, used by its
 * ticket and by the table's felt (owner decision, 2026-12-08: the felt and the ticket play the same game the same
 * way). The ticket shows every kind; the felt only the in-game ones (`IN_GAME`), since joining and running it back
 * have their own place there.
 */
export interface GameControls {
  /** rematch: Run it back · join: join or leave · play: your hand's moves · dealer: the dealer's button ·
   * pre: Hold'em pre-moves while you wait · moves: Hold'em moves on your turn. */
  kind: "rematch" | "join" | "play" | "dealer" | "pre" | "moves" | null;
  /** It's your move (your turn, or the dealer's button). */
  yourMove: boolean;
  node: ReactNode;
  /** Hold'em's raise amount, open after Raise…: it takes over the space above the buttons. */
  raise?: ReactNode;
}

const NONE: GameControls = { kind: null, yourMove: false, node: null };

interface ControlProps<G> {
  bet: Bet;
  table: Table | TableSummary;
  user: User;
  game: G | undefined;
  /** None in a preview. */
  actions: BetActions | undefined;
  /** Seconds left in the join window. */
  left: number;
}

const blockedBy = (actions: BetActions | undefined) =>
  !actions || actions.busy || !!actions.pending || !!actions.storageError;

/** Jackblack: Run it back once it's over, join or leave while the window is open, then your moves or the dealer's. */
export function useJackblackControls({
  bet,
  table,
  user,
  game,
  actions,
  left,
}: ControlProps<JackblackGame>): GameControls {
  if (!game || !actions) return NONE;
  const status = ticketStatus(bet);
  const disabled = blockedBy(actions);
  const canBet = canBetAt(table, user.id);
  const ids = { tableId: table.id, betId: bet.id };
  if (status === "resolved" || status === "washed")
    return {
      kind: "rematch",
      yourMove: false,
      node: (
        <RunItBack
          rematch={bet.rematch}
          canBet={canBet}
          disabled={disabled}
          onRun={() => actions.start({ kind: "rematch", ...ids })}
        />
      ),
    };
  if (status === "active" && canBet && left > 0) {
    const players = playersOf(game);
    return {
      kind: "join",
      yourMove: false,
      node: (
        <JoinControls
          joined={players.includes(user.id)}
          full={players.length >= rulesFromConfig(bet.config ?? {}).maxPlayers}
          disabled={disabled}
          onJoin={() => actions.start({ kind: "jackblack-join", ...ids })}
          onLeave={() => actions.start({ kind: "jackblack-leave", ...ids })}
        />
      ),
    };
  }
  const mine = mySeat(game, user.id);
  if (mine && game.phase === "play" && stillToPlay(mine)) {
    const myTurn = deciding(game, user.id);
    return {
      kind: "play",
      yourMove: myTurn,
      node: (
        <PlayControls
          seat={mine}
          myTurn={myTurn}
          disabled={disabled}
          onMove={(action) => actions.start({ kind: "jackblack-act", ...ids, action })}
        />
      ),
    };
  }
  if (game.dealerId === user.id && game.dealerMove)
    return {
      kind: "dealer",
      yourMove: true,
      node: (
        <DealerButton
          move={game.dealerMove}
          disabled={disabled}
          onTap={() => actions.start({ kind: "jackblack-act", ...ids, action: "deal" })}
        />
      ),
    };
  return NONE;
}

/**
 * Hold'em: Run it back once it's over, join or leave while the window is open, then pre-moves while you wait and your
 * moves on your turn. Raise… opens the amount (`raise`), which closes when the turn moves on.
 */
export function useHoldemControls({
  bet,
  table,
  user,
  game,
  actions,
  left,
}: ControlProps<HoldemGame>): GameControls {
  const [raising, setRaising] = useState(false);
  const myTurn = game?.phase === "play" && game.toActId === user.id && !!game.me;
  // A raise panel left open closes when the turn moves on.
  if (raising && !myTurn) setRaising(false);
  if (!game || !actions) return NONE;
  const status = ticketStatus(bet);
  const disabled = blockedBy(actions);
  const canBet = canBetAt(table, user.id);
  const ids = { tableId: table.id, betId: bet.id };
  const move = (action: HoldemMove, amount?: number) =>
    actions.start({
      kind: "holdem-act",
      ...ids,
      action,
      ...(amount === undefined ? {} : { amount }),
    });
  if (status === "resolved" || status === "washed")
    return {
      kind: "rematch",
      yourMove: false,
      node: (
        <RunItBack
          rematch={bet.rematch}
          canBet={canBet}
          disabled={disabled}
          onRun={() => actions.start({ kind: "rematch", ...ids })}
        />
      ),
    };
  if (status === "active" && canBet && left > 0) {
    const players = holdemPlayers(game);
    return {
      kind: "join",
      yourMove: false,
      node: (
        <JoinControls
          joined={players.includes(user.id)}
          full={players.length >= holdemRulesFromConfig(bet.config ?? {}).maxPlayers}
          disabled={disabled}
          onJoin={() => actions.start({ kind: "holdem-join", ...ids })}
          onLeave={() => actions.start({ kind: "holdem-leave", ...ids })}
        />
      ),
    };
  }
  const seat = game.seats?.find((s) => s.userId === user.id);
  const stillIn = game.phase === "play" && !!seat && !seat.folded && !seat.allIn;
  // Keyed by the betting round, so a new bet to face resets the buttons and the amount.
  const round = `${game.hand}-${game.street}-${game.currentBet}`;
  if (myTurn)
    return {
      kind: "moves",
      yourMove: true,
      node: (
        <Moves
          key={round}
          game={game}
          disabled={disabled}
          onMove={move}
          onRaise={() => setRaising(true)}
        />
      ),
      raise: raising ? (
        <RaisePanel
          key={round}
          game={game}
          disabled={disabled}
          onMove={move}
          onClose={() => setRaising(false)}
        />
      ) : undefined,
    };
  if (stillIn)
    return {
      kind: "pre",
      yourMove: false,
      node: (
        <PreMoves
          armed={game.me?.preMove ?? null}
          disabled={disabled}
          onArm={(next) => move(next ?? "no_pre_move")}
        />
      ),
    };
  return NONE;
}

/** The kinds the felt puts in its bottom row in place of Bet and Open ticket. */
const IN_GAME = new Set<GameControls["kind"]>(["play", "dealer", "pre", "moves"]);

/**
 * The focused card game's in-game buttons for the table's felt, from the same game cache and the same decision as its
 * ticket: Jackblack's moves on your turn and the dealer's button; Hold'em's moves on your turn and pre-moves while you
 * wait. Nothing for a pick bet, or when you've nothing to do in the game. Both games' hooks run on every render
 * (hooks can't be picked by mode), each idle unless the bet is its game.
 */
export function useFeltGameControls(
  bet: Bet | undefined,
  table: Table,
  user: User,
  actions: BetActions,
): GameControls {
  const live = !!bet && (bet.status === "ACTIVE" || bet.status === "PENDING");
  const now = useNow(live);
  const stub = bet ?? ({ id: "", tableId: "" } as Bet);
  const isJackblack = bet?.modeId === "jackblack";
  const isHoldem = bet?.modeId === "holdem";
  const left = bet ? secondsLeft(bet, now) : 0;
  const jackblackGame = useJackblackGame(stub, user, live && isJackblack, isJackblack).data;
  const holdemGame = useHoldemGame(stub, user, live && isHoldem, isHoldem).data;
  const jackblack = useJackblackControls({
    bet: stub,
    table,
    user,
    game: isJackblack ? jackblackGame : undefined,
    actions,
    left,
  });
  const holdem = useHoldemControls({
    bet: stub,
    table,
    user,
    game: isHoldem ? holdemGame : undefined,
    actions,
    left,
  });
  const controls = isJackblack ? jackblack : isHoldem ? holdem : NONE;
  // Jackblack's moves stay greyed on the ticket while you wait; the felt keeps Bet and Open ticket until it's your turn.
  if (!IN_GAME.has(controls.kind) || (controls.kind === "play" && !controls.yourMove)) return NONE;
  return controls;
}
