import type { Bet } from "@/features/bets/api";
import type { User } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import { useJackblackGame } from "@/features/bets/jackblack-game";
import { cn } from "@/lib/utils";
import { MiniCards } from "./holdem-felt";
import { deciding, playersOf } from "@/features/bets/jackblack";
import { usePerson } from "@/features/people";
import { handLabel, jackblackTable, jackblackViewedId } from "@/features/bets/jackblack-game";

/**
 * Jackblack in the middle of the table's felt: one player's hands, and "N in" under it (`JackblackStatus`, pulsing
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

/**
 * One player's hands in the middle of the table's felt (owner decision, 2026-12-08: one player at a time, since
 * splits get tight): the seat tapped, else yours, else whoever's turn it is (`jackblackViewedId`), with whose they are
 * and each hand's value. The dealer's hand sits in front of the dealer's seat (`jackblackSeatMarks`). Before the deal,
 * two face-down cards.
 */
export function JackblackMiniHand({
  bet,
  user,
  expire,
  peopleKey,
  viewing,
  size,
}: {
  bet: Bet;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
  /** The seat tapped to show, if any. */
  viewing?: string | undefined;
  size?: "sm" | "lg";
}) {
  const status = ticketStatus(bet);
  const data = useJackblackGame(bet, user, status === "active" || status === "pending").data;
  const id = jackblackViewedId(data, user.id, viewing);
  const seat = jackblackTable(data)?.seats.find((s) => s.userId === id);
  const person = usePerson(id ?? bet.proposerId, user, expire, peopleKey);
  if (!seat) return <MiniCards cards={[]} slots={2} size={size} />;
  const split = seat.hands.length > 1;
  const whose = id === user.id ? "You" : (person?.name ?? "…");
  return (
    <div className="flex flex-col items-center gap-1">
      <div className={cn("flex items-end", split ? "gap-3" : "gap-0")}>
        {seat.hands.map((hand, i) => (
          <div
            key={i}
            className={cn(
              "flex flex-col items-center gap-0.5 rounded-md p-0.5",
              split && hand.current && "ring-2 ring-primary",
            )}
          >
            <MiniCards
              cards={hand.cards}
              slots={2}
              size={split || hand.cards.length > 3 ? "md" : size}
            />
            {split && (
              <span className="font-mono text-[10px] font-bold uppercase">
                {handLabel(hand, true)}
                {hand.doubled && " · 2×"}
              </span>
            )}
          </div>
        ))}
      </div>
      <p className="max-w-full truncate font-mono text-[10px] font-bold uppercase tracking-wider text-foreground/80 sm:text-xs">
        {whose}
        {!split && ` · ${handLabel(seat.hands[0]!, false)}`}
        {!split && seat.hands[0]!.doubled && " · 2×"}
      </p>
    </div>
  );
}
