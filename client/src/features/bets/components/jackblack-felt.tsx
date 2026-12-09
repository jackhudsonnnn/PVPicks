import { AnimatePresence, motion, useReducedMotionConfig } from "motion/react";
import type { Bet } from "@/features/bets/api";
import { type User, usePerson } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import { handLabel, jackblackTable, useJackblackGame } from "@/features/bets/jackblack-game";
import { cn } from "@/lib/utils";
import { playersOf, type JackblackSeat } from "@/features/bets/jackblack";
import { MiniCards } from "./holdem-felt";

/**
 * Jackblack in the middle of the table's felt (owner decision, 2026-12-09): the dealer's hand, always (its hole card
 * face down until the flip), and under it the hand being played, with whose it is (its room kept when it's yours or
 * nobody's, so the dealer's hand stays put); then "N in" while seats fill. The seats show only totals, and your own cards under your
 * name, so on your turn your hand is at your seat, over your buttons. The seats'
 * marks come from `useJackblackSeatMarks`.
 */
export function JackblackStage({
  bet,
  user,
  expire,
  peopleKey,
  roomy = false,
}: {
  bet: Bet;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
  /** A big phone: the hands a size up. */
  roomy?: boolean;
}) {
  const size = roomy ? "lg" : "md";
  const reduced = !!useReducedMotionConfig();
  const status = ticketStatus(bet);
  const data = useJackblackGame(bet, user, status === "active" || status === "pending").data;
  const table = jackblackTable(data);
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
        <MiniCards cards={table.dealer} slots={0} size={size} />
      </StageRow>
      {/* Its room is always kept (the invisible row), even when nobody else is playing (your turn, the dealer's), so
          the dealer's hand never moves; one player's hand slides out as the next one's slides in, in the same spot. */}
      <div className="grid justify-items-center [&>*]:[grid-area:1/1]">
        <div className="invisible" aria-hidden>
          <StageRow label="-" detail={undefined}>
            <MiniCards cards={["??"]} slots={0} size={size} />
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
              <ActingHand
                seat={acting}
                user={user}
                expire={expire}
                peopleKey={peopleKey}
                size={size}
              />
            </motion.div>
          )}
        </AnimatePresence>
      </div>
    </div>
  );
}

/** The seat whose turn it is: their hands side by side (a split makes two), the one being played bright. */
function ActingHand({
  seat,
  user,
  expire,
  peopleKey,
  size,
}: {
  seat: JackblackSeat;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
  size: "md" | "lg";
}) {
  const name = usePerson(seat.userId, user, expire, peopleKey)?.name ?? "…";
  const split = seat.hands.length > 1;
  const current = seat.hands.find((h) => h.current) ?? seat.hands[0];
  return (
    <StageRow label={name} detail={current ? handLabel(current, split) : undefined}>
      <span className="flex gap-2">
        {seat.hands.map((hand, i) => (
          <span key={i} className={cn(split && !hand.current && "opacity-50")}>
            <MiniCards cards={hand.cards} slots={0} size={size} />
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
      <p className="flex max-w-40 items-center gap-1 font-mono text-[9px] font-bold uppercase leading-tight sm:text-[10px]">
        <span className="truncate text-foreground/70">{label}</span>
        {detail && <span className="text-foreground">· {detail}</span>}
      </p>
    </div>
  );
}

/**
 * The felt's count for a Jackblack game: how many are in, like every mode's pill. No "your move" pulse: the turn ring
 * and the move buttons already say it (owner decision, 2026-12-09).
 */
export function JackblackStatus({ bet, user }: { bet: Bet; user: User }) {
  const status = ticketStatus(bet);
  const live = status === "active" || status === "pending";
  const data = useJackblackGame(bet, user, live).data;
  // Who's in matters only while seats are filling; once the game starts the seats say it (owner decision, 2026-12-09).
  if (data && data.phase !== "waiting") return null;
  return <span>{data ? playersOf(data).length : 1} in</span>;
}
