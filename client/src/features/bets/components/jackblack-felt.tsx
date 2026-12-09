import type { Bet } from "@/features/bets/api";
import type { User } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import { useJackblackGame } from "@/features/bets/jackblack-game";
import { cn } from "@/lib/utils";
import { deciding, playersOf } from "@/features/bets/jackblack";

/**
 * Jackblack in the middle of the table's felt: "N in" (`JackblackStatus`, pulsing
 * when you have a choice or the dealer's button). The seats' marks come from `useJackblackSeatMarks`; it's played on
 * its ticket.
 */

/**
 * The felt pill's count for a Jackblack game: how many are in, like every mode's pill, in the brand color and pulsing
 * when you have a choice to make or the dealer's button.
 */
export function JackblackStatus({ bet, user }: { bet: Bet; user: User }) {
  const status = ticketStatus(bet);
  const live = status === "active" || status === "pending";
  const data = useJackblackGame(bet, user, live).data;
  const n = data ? playersOf(data).length : 1;
  const yourMove =
    !!data && (deciding(data, user.id) || (data.phase === "dealer" && data.dealerId === user.id));
  return <span className={cn(yourMove && "animate-pulse text-primary")}>{n} in</span>;
}
