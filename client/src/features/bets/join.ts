import type { Bet } from "./api";
import type { BetActions } from "./components/bet-controls";
import { secondsLeft } from "./ticket-model";
import { useNow } from "@/lib/use-now";
import { useJackblackGame } from "./jackblack-game";
import { playersOf, rulesFromConfig } from "./jackblack";
import { useHoldemGame } from "./holdem-game";
import { holdemPlayers, holdemRulesFromConfig } from "./holdem";
import { canBetAt, type Table } from "@/features/tables";
import type { User } from "@/features/people";

type BetIntent = Parameters<BetActions["start"]>[0];

/**
 * Whether a card game's join window is open to you: the bet is open, betting isn't off for you here, the window
 * hasn't closed and the game isn't full. The server rechecks.
 */
function cardJoinOpen({
  bet,
  canBet,
  left,
  players,
  maxPlayers,
}: {
  bet: Bet;
  canBet: boolean;
  left: number;
  players: string[];
  maxPlayers: number;
}) {
  return bet.status === "ACTIVE" && canBet && left > 0 && players.length < maxPlayers;
}

/**
 * Whether you can still join the focused bet from the felt: an open card game you're not in (`cardJoinOpen`), or a
 * pick bet you haven't picked on while picks are open and betting isn't off for you. Its game is only read for a card
 * game, from the same cache as the ticket and the seats.
 */
export function useCanJoin(bet: Bet | undefined, user: User, table: Table) {
  const open = bet?.status === "ACTIVE";
  const now = useNow(open);
  const stub = bet ?? ({ id: "", tableId: "" } as Bet);
  const jackblack = useJackblackGame(stub, user, open, open && bet?.modeId === "jackblack").data;
  const holdem = useHoldemGame(stub, user, open, open && bet?.modeId === "holdem").data;
  if (!bet || !open) return false;
  const canBet = canBetAt(table, user.id);
  const left = secondsLeft(bet, now);
  const card = (players: string[] | undefined, maxPlayers: number) =>
    !!players &&
    !players.includes(user.id) &&
    cardJoinOpen({ bet, canBet, left, players, maxPlayers });
  if (bet.modeId === "jackblack")
    return card(jackblack && playersOf(jackblack), rulesFromConfig(bet.config ?? {}).maxPlayers);
  if (bet.modeId === "holdem")
    return card(
      holdem && holdemPlayers(holdem),
      holdemRulesFromConfig(bet.config ?? {}).maxPlayers,
    );
  return bet.myParticipation === "not_joined" && canBet && left > 0;
}

/**
 * How Join joins a bet: a card game takes a seat directly; a pick bet has no join of its own (you're in once you pick
 * a side), so null: its ticket opens to pick.
 */
export function joinIntent(bet: Bet): BetIntent | null {
  if (bet.modeId === "jackblack")
    return { kind: "jackblack-join", tableId: bet.tableId, betId: bet.id };
  if (bet.modeId === "holdem") return { kind: "holdem-join", tableId: bet.tableId, betId: bet.id };
  return null;
}
