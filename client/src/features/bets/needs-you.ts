import type { Bet } from "./api";
import { ticketStatus } from "./ticket-model";
import { useJackblackGame } from "./jackblack-game";
import { deciding } from "./jackblack";
import { useHoldemGame } from "./holdem-game";
import { canBetAt, type Table } from "@/features/tables";
import type { User } from "@/features/people";

/**
 * Whether the bet is waiting on you: a pick you haven't made while picks are open, a U2Pick result you can call, or
 * your move in a card game you're playing. Card games are only read for games you're in.
 */
export function useNeedsYou(bet: Bet, user: User, table: Table) {
  const status = ticketStatus(bet);
  const live = status === "active" || status === "pending";
  const playing = live && bet.participantIds.includes(user.id);
  const jackblack = useJackblackGame(bet, user, live, playing && bet.modeId === "jackblack").data;
  const holdem = useHoldemGame(bet, user, live, playing && bet.modeId === "holdem").data;
  if (bet.modeId === "jackblack")
    return (
      !!jackblack &&
      (deciding(jackblack, user.id) ||
        (jackblack.phase === "dealer" && jackblack.dealerId === user.id))
    );
  if (bet.modeId === "holdem") return holdem?.phase === "play" && holdem.toActId === user.id;
  if (status === "active") return bet.myParticipation === "not_joined" && canBetAt(table, user.id);
  return status === "pending" && bet.viewerCanCall;
}
