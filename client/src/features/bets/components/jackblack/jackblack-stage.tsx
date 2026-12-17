import { AnimatePresence, motion, useReducedMotionConfig } from "motion/react";
import { usePerson, useUser } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import {
  handLabel,
  jackblackTable,
  playingHand,
  splitHandLook,
} from "@/features/bets/jackblack-game";
import { gameOf, gamePlayers } from "@/features/bets/card-game";
import { useCardGame } from "@/features/bets/use-card-game";
import { cn } from "@/lib/utils";
import { type JackblackSeat } from "@/features/bets/jackblack";
import type { StageProps } from "@/features/bets/components/mode-views";
import { CardRow } from "@/features/bets/components/widgets/playing-cards";
import { BetWindow } from "@/features/bets/components/bet-window";

/**
 * Jackblack in the middle of the table's felt (owner decision, 2026-12-09): the dealer's hand, always (its hole card
 * face down until the flip), and under it the hand being played, with whose it is (its room kept when it's yours or
 * nobody's, so the dealer's hand stays put); then, while seats fill, the join window's draining border with "N in" around the dealer's two cards to come. The seats show only totals, and your own cards under your
 * name, so on your turn your hand is at your seat, over your buttons. The seats'
 * marks come from `useJackblackSeatMarks`.
 */
export function JackblackStage({ bet, roomy }: StageProps) {
  const user = useUser();
  // A big phone: the hands a size up.
  const size = roomy ? "fluid" : "md";
  const reduced = !!useReducedMotionConfig();
  const status = ticketStatus(bet);
  const data = gameOf(
    useCardGame(bet, status === "active" || status === "pending").data,
    "jackblack",
  );
  const table = jackblackTable(data);
  // Who's in matters only while seats are filling; once the game starts the seats say it (owner decision, 2026-12-09).
  if (!data || data.phase === "waiting")
    return (
      // The join window drains around the dealer's hand it's about to deal.
      <BetWindow
        bet={bet}
        label="Time left to join"
        note={`${data ? gamePlayers(data).length : 1} in`}
        className="w-auto"
      >
        <CardRow cards={[]} slots={2} size={size} />
      </BetWindow>
    );
  if (!table || table.dealer.length === 0) return null;
  const acting =
    data?.phase === "play" && data.turnId !== user.id
      ? table.seats.find((s) => s.userId === data.turnId)
      : undefined;
  const dealerTotal =
    table.dealerTotal === undefined
      ? undefined
      : table.dealerTotal > 21
        ? "Bust"
        : String(table.dealerTotal);
  return (
    <div className="flex flex-col items-center gap-1.5">
      <StageRow label="Dealer" detail={dealerTotal}>
        <CardRow cards={table.dealer} size={size} />
      </StageRow>
      {/* Its room is always kept (the invisible row), even when nobody else is playing (your turn, the dealer's), so
          the dealer's hand never moves; one player's hand slides out as the next one's slides in, in the same spot. */}
      <div className="grid justify-items-center [&>*]:[grid-area:1/1]">
        <div className="invisible" aria-hidden>
          <StageRow label="-" detail={undefined}>
            <CardRow cards={["??"]} size={size} />
          </StageRow>
        </div>
        <AnimatePresence initial={false}>
          {acting && (
            <motion.div
              key={acting.userId}
              initial={reduced ? { opacity: 0 } : { opacity: 0, x: 28 }}
              animate={{ opacity: 1, x: 0 }}
              exit={reduced ? { opacity: 0 } : { opacity: 0, x: -28 }}
              transition={{ duration: reduced ? 0 : 0.26, ease: [0.2, 0.8, 0.2, 1] }}
            >
              <ActingHand seat={acting} size={size} />
            </motion.div>
          )}
        </AnimatePresence>
      </div>
    </div>
  );
}

/** The seat whose turn it is: their hands side by side (a split makes two), the one being played bright. */
function ActingHand({ seat, size }: { seat: JackblackSeat; size: "md" | "fluid" }) {
  const name = usePerson(seat.userId)?.name ?? "…";
  const split = seat.hands.length > 1;
  const current = seat.hands.find((h) => h.current) ?? seat.hands[0];
  const playing = playingHand(seat.hands);
  return (
    <StageRow label={name} detail={current ? handLabel(current, split) : undefined}>
      <span className="flex gap-2">
        {seat.hands.map((hand, i) => (
          <span key={i} className={cn("transition-opacity", splitHandLook(i, playing))}>
            <CardRow cards={hand.cards} size={size} />
          </span>
        ))}
      </span>
    </StageRow>
  );
}

function StageRow({
  label,
  detail,
  children,
}: {
  label: string;
  detail: string | undefined;
  children: React.ReactNode;
}) {
  return (
    <div className="flex flex-col items-center gap-0.5">
      {children}
      <p className="flex max-w-40 items-center gap-1 font-mono text-[10px] font-bold uppercase leading-tight">
        <span className="truncate text-foreground/70">{label}</span>
        {detail && <span className="text-foreground">{detail}</span>}
      </p>
    </div>
  );
}
