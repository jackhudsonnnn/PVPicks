import type { Bet } from "./api";
import { ticketStatus } from "./ticket-model";
import { isCardMode } from "./card-game";
import { useCardGame } from "./use-card-game";
import { useUser } from "@/features/people";

/**
 * Whether the bet is waiting on you: a pick you haven't made while picks are open, a U2Pick result you can call, or
 * your move in a card game you're playing (the server's `moves.yourMove`). Card games are only read for games you're
 * in.
 */
export function useNeedsYou(bet: Bet) {
  const user = useUser();
  const status = ticketStatus(bet);
  const live = status === "active" || status === "pending";
  const playing = live && bet.participantIds.includes(user.id);
  const game = useCardGame(bet, live, playing).data;
  if (isCardMode(bet.modeId)) return !!game?.moves?.yourMove;
  if (status === "active") return bet.viewerCanJoin;
  return status === "pending" && bet.viewerCanCall;
}
