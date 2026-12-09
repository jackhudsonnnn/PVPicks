import { useState } from "react";
import { AnimatePresence, motion, useReducedMotionConfig } from "motion/react";
import type { Bet } from "@/features/bets/api";
import type { User } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import { cn } from "@/lib/utils";
import { holdemPlayers } from "@/features/bets/holdem";
import { useHoldemGame } from "@/features/bets/holdem-game";
import { cardFace } from "@/features/bets/cards";
import { formatCents } from "@/lib/money";

/**
 * Hold'em in the middle of the table's felt: the board, and under it "N in" while seats fill, then the pot. The seats' marks
 * come from `useHoldemSeatMarks`; it's played on its ticket.
 */
export function HoldemStatus({ bet, user }: { bet: Bet; user: User }) {
  const status = ticketStatus(bet);
  const data = useHoldemGame(bet, user, status === "active" || status === "pending").data;
  const n = data ? holdemPlayers(data).length : 1;
  // No "your move" pulse: the turn ring and the move buttons already say it (owner decision, 2026-12-09).
  // "N in" only while seats are filling; once the game starts the seats say it, and the pot is what's left to read
  // (owner decision, 2026-12-09).
  if (data?.phase === "play") return <span>Pot {formatCents(data.pot ?? 0)}</span>;
  if (data && data.phase !== "waiting") return null;
  return <span>{n} in</span>;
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
/** Card sizes on the felt, big enough to read at a glance (owner decision, 2026-12-09). */
const CARD_SIZE = {
  sm: "h-7 w-5 rounded-sm sm:h-8 sm:w-6",
  md: "h-9 w-6 rounded-sm shadow sm:h-11 sm:w-8",
  // The middle's board: a width to aim for that gives way (keeping the card's shape) when the felt's middle is
  // narrower than five of them, since the felt's size doesn't follow the screen's breakpoints.
  lg: "aspect-[5/7] w-10 min-w-0 shrink rounded-md shadow-md sm:w-14",
} as const;
const CARD_TEXT = {
  sm: "text-[10px] sm:text-[11px]",
  md: "text-xs sm:text-sm",
  lg: "text-base sm:text-lg",
} as const;

export function MiniCards({
  cards,
  slots,
  size = "sm",
  fan = false,
}: {
  cards: string[];
  slots: number;
  /** Overlap the cards, as held in a hand (your own cards at your seat); "tight" for a lot of them. */
  fan?: boolean | "tight";
  /** "lg" in the middle of the table's felt, "md" in front of a seat or for split hands. */
  size?: "sm" | "md" | "lg" | undefined;
}) {
  const board = cards;
  const lg = size === "lg";
  const md = size === "md";
  const reduced = !!useReducedMotionConfig();
  // The cards before the latest change (null until one), so only cards that arrive later are dealt or turned over:
  // a felt that opens mid-hand just shows its cards.
  const [seen, setSeen] = useState<{ key: string; before: string[] | null }>({
    key: board.join(),
    before: null,
  });
  if (seen.key !== board.join())
    setSeen({ key: board.join(), before: seen.key ? seen.key.split(",") : [] });
  const before = reduced ? null : seen.before;
  const shownBefore = before ? Math.max(slots, before.length) : 0;
  /** A card that's new since the last change slides in (one after another); one that was face down turns over. */
  const deal = (i: number, faceUp: boolean) => {
    if (!before) return false;
    if (i >= shownBefore)
      return { initial: { opacity: 0, y: -14, scale: 0.8 }, delay: (i - shownBefore) * 0.09 };
    const was = before[i];
    if (faceUp && (was === undefined || was === "??"))
      return { initial: { rotateY: 90 }, delay: 0 };
    return false;
  };
  const motionOf = (i: number, faceUp: boolean) => {
    const how = deal(i, faceUp);
    return {
      initial: how ? how.initial : (false as const),
      animate: { opacity: 1, y: 0, scale: 1, rotateY: 0 },
      transition: { duration: 0.24, ease: [0.2, 0.8, 0.2, 1] as const, delay: how ? how.delay : 0 },
    };
  };
  return (
    <span
      className={cn(
        "flex",
        fan
          ? cn(
              fan === "tight" ? "[&>*+*]:-ml-3" : "[&>*+*]:-ml-2.5",
              "[&>*]:shadow-[-1px_0_2px_rgb(0_0_0/0.35)]",
            )
          : lg
            ? "max-w-full gap-1.5 px-px"
            : md
              ? "gap-1"
              : "gap-0.5",
      )}
      aria-label={`Cards: ${board.join(" ") || "none yet"}`}
    >
      {/* Its own presence: an `AnimatePresence initial={false}` around the felt's middle would otherwise block every
          card's entrance, not only on the first render. */}
      <AnimatePresence>
        {Array.from({ length: Math.max(slots, board.length) }, (_, i) => {
          const face = board[i] && board[i] !== "??" ? cardFace(board[i]) : null;
          return !face ? (
            <motion.span
              key={`${i}b`}
              {...motionOf(i, false)}
              className={cn(
                "rounded-sm border border-white/40 bg-[repeating-linear-gradient(45deg,#b91c1c_0_2px,#7f1d1d_2px_4px)]",
                CARD_SIZE[size],
              )}
            />
          ) : (
            <motion.span
              key={`${i}f`}
              {...motionOf(i, true)}
              className={cn(
                // Black faces with white clubs and spades, like the tickets' (owner decision, 2026-12-09).
                "flex flex-col bg-zinc-900 font-bold leading-none ring-1 ring-white/25",
                // Fanned, the corner is all that shows of the cards underneath.
                fan
                  ? "items-start justify-start gap-0.5 px-[3px] pt-[3px]"
                  : "items-center justify-center",
                CARD_SIZE[size],
                CARD_TEXT[size],
                // A lighter red than the tickets' paper needs, to stand out on the black face.
                face.red ? "text-red-400" : "text-white",
              )}
            >
              <span>{face.rank}</span>
              <span>{face.suit}</span>
            </motion.span>
          );
        })}
      </AnimatePresence>
    </span>
  );
}
