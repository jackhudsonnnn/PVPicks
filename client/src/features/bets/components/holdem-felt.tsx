import type { Bet } from "@/features/bets/api";
import type { User } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import { cn } from "@/lib/utils";
import { holdemPlayers } from "@/features/bets/holdem";
import { useHoldemGame } from "@/features/bets/holdem-game";
import { cardFace } from "@/features/bets/cards";

/**
 * Hold'em on the table's felt, until it's played there: the board in the middle, "N in" under it (pulsing on your
 * turn; Open game in the dock plays it), and each player's chip from `useHoldemSeatChips`.
 */
export function HoldemStatus({ bet, user }: { bet: Bet; user: User }) {
  const status = ticketStatus(bet);
  const data = useHoldemGame(bet, user, status === "active" || status === "pending").data;
  const n = data ? holdemPlayers(data).length : 1;
  const yourMove = data?.phase === "play" && data.toActId === user.id;
  return <span className={cn(yourMove && "animate-pulse text-primary")}>{n} in</span>;
}

/**
 * The board in the middle of the table's felt: five cards face down before the flop, then the flop,
 * turn and river turned over.
 */
export function HoldemMiniBoard({ bet, user, size }: { bet: Bet; user: User; size?: "sm" | "lg" }) {
  const status = ticketStatus(bet);
  const data = useHoldemGame(bet, user, status === "active" || status === "pending").data;
  const board = data?.phase === "play" ? (data.board ?? []) : (data?.history?.at(-1)?.board ?? []);
  return <MiniCards cards={board} slots={5} size={size} />;
}

/**
 * Cards for the table's felt ("lg" in the middle): `cards` face up ("??" face down), the rest of `slots` face down too (cards
 * still to come), so a game that hasn't dealt yet shows the felt with nothing flipped.
 */
export function MiniCards({
  cards,
  slots,
  size = "sm",
}: {
  cards: string[];
  slots: number;
  /** "lg" in the middle of the table's felt. */
  size?: "sm" | "lg" | undefined;
}) {
  const board = cards;
  const lg = size === "lg";
  return (
    <span
      className={cn("flex", lg ? "gap-1.5" : "gap-0.5")}
      aria-label={`Cards: ${board.join(" ") || "none yet"}`}
    >
      {Array.from({ length: Math.max(slots, board.length) }, (_, i) => {
        const face = board[i] && board[i] !== "??" ? cardFace(board[i]) : null;
        return !face ? (
          <span
            key={i}
            className={cn(
              "rounded-sm border border-white/40 bg-[repeating-linear-gradient(45deg,#b91c1c_0_2px,#7f1d1d_2px_4px)]",
              lg ? "h-12 w-8 rounded-md sm:h-20 sm:w-14" : "h-6 w-4 sm:h-7 sm:w-5",
            )}
          />
        ) : (
          <span
            key={i}
            className={cn(
              "flex flex-col items-center justify-center bg-white font-bold leading-none",
              lg
                ? "h-12 w-8 rounded-md text-sm shadow-md sm:h-20 sm:w-14 sm:text-lg"
                : "h-6 w-4 rounded-sm text-[8px] sm:h-7 sm:w-5 sm:text-[9px]",
              face.red ? "text-red-600" : "text-zinc-900",
            )}
          >
            <span>{face.rank}</span>
            <span>{face.suit}</span>
          </span>
        );
      })}
    </span>
  );
}
