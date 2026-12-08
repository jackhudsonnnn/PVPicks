import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { Plus, Ticket } from "lucide-react";
import { AnimatePresence, motion, useReducedMotionConfig } from "motion/react";
import { Button } from "@/components/ui/button";
import {
  useJackblackSeatChips,
  useHoldemSeatChips,
  FeltCenter,
  useNeedsYou,
  MODES,
  type Bet,
  formatClock,
  secondsLeft,
  ticketStatus,
} from "@/features/bets";
import { cn } from "@/lib/utils";
import type { Table } from "@/features/tables/api";
import { type User, PersonAvatar, usePerson } from "@/features/people";
import { arrangeSeats, seatPosition, seatStatus, type SeatTone } from "@/features/tables/seating";
import { useNow } from "@/lib/use-now";

const TONE: Record<SeatTone, string> = {
  pick: "bg-foreground text-background",
  pass: "bg-muted text-muted-foreground",
  win: "bg-win text-primary-foreground",
  loss: "bg-loss text-primary-foreground",
  washed: "bg-status-washed text-primary-foreground",
};

/** The longest the stadium-shaped felt gets: its long side at most this many times its short side. */
const MAX_STRETCH = 1.9;
/** Room around the felt for the seats that sit on its edge (avatar above, name and chip below), in px. */
const SEAT_ROOM = { x: 40, top: 46, bottom: 52 };
/** Before the first measurement (and in tests), a phone-sized felt. */
const FALLBACK = { width: 300, height: 420 };

interface People {
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
}

/**
 * The card-room table, which fills the space it's given: a rail of the open bets along the top, the felt (a long
 * stadium on a phone, a wide one on a desktop) with members seated evenly around its edge and the focused bet played
 * in the middle, and the dock under it to pick or act. A seat opens that person's profile; the "others" spot opens
 * who didn't fit.
 */
export function Felt({
  table,
  bets,
  focused,
  onFocus,
  onOpenOthers,
  onSelectUser,
  onPropose,
  onOpenTicket,
  ...people
}: People & {
  table: Table;
  bets: Bet[];
  focused: Bet | undefined;
  onFocus: (id: string) => void;
  /** The "+n" seat: the focused bet's Details when they're its players, else a list of who didn't fit. */
  onOpenOthers: () => void;
  onSelectUser: (userId: string) => void;
  /** Omitted when you can't start bets here. */
  onPropose?: (() => void) | undefined;
  /** Opens the focused bet's ticket, where it's picked, called or played. */
  onOpenTicket: () => void;
}) {
  const { user } = people;
  const { seated, rail } = arrangeSeats(table.memberIds, user.id, focused);
  // A focused card game shows on the felt: each player's chip from the game itself.
  const jackblack = focused?.modeId === "jackblack" ? focused : undefined;
  const jackblackChip = useJackblackSeatChips(jackblack, user);
  const holdem = focused?.modeId === "holdem" ? focused : undefined;
  const holdemChip = useHoldemSeatChips(holdem, user);
  const reduced = !!useReducedMotionConfig();
  const seatTransition = { duration: reduced ? 0 : 0.18 };
  const { ref, size } = useFeltSize();
  const aspect = size.height / size.width;
  // Keep mounted nodes in table order even when your bottom seat has a different index.
  const slots = seated.map((id, index) => ({ id, index }));
  slots.sort((a, b) => table.memberIds.indexOf(a.id) - table.memberIds.indexOf(b.id));
  const seatCount = seated.length + (rail.length > 0 ? 1 : 0);
  const othersPos = seatPosition(seated.length, Math.max(seatCount, 2), aspect);

  // Which way the bets moved (+1 next, -1 previous), so the middle slides in from that side.
  const dirRef = useRef(1);
  const index = focused ? bets.findIndex((b) => b.id === focused.id) : -1;
  const go = (d: number) => {
    if (bets.length < 2) return;
    dirRef.current = d;
    onFocus(bets[(index + d + bets.length) % bets.length]!.id);
  };
  const choose = (id: string) => {
    dirRef.current = bets.findIndex((b) => b.id === id) >= index ? 1 : -1;
    onFocus(id);
  };
  const dir = dirRef.current;

  return (
    <div className="flex h-full min-h-0 flex-col gap-2 pb-2 pt-2">
      {bets.length > 0 && (
        <BetRail bets={bets} focusedId={focused?.id} onFocus={choose} table={table} user={user} />
      )}
      <div ref={ref} className="relative min-h-0 flex-1">
        <div
          className="felt-table on-felt absolute"
          style={{
            width: size.width,
            height: size.height,
            left: "50%",
            top: SEAT_ROOM.top + (size.room - size.height) / 2,
            transform: "translateX(-50%)",
          }}
        >
          <div className="felt-line absolute inset-[5%]" />
          <motion.div
            className="absolute inset-x-[14%] inset-y-[13%] flex touch-pan-y items-center justify-center overflow-hidden"
            onPanEnd={(_, info) => {
              const { offset, velocity } = info;
              if (Math.abs(offset.x) < 40 && Math.abs(velocity.x) < 400) return;
              if (Math.abs(offset.x) < Math.abs(offset.y)) return;
              go(offset.x < 0 ? 1 : -1);
            }}
          >
            <AnimatePresence initial={false} mode="popLayout" custom={dir}>
              <motion.div
                key={focused?.id ?? "none"}
                className="flex w-full items-center justify-center"
                custom={dir}
                initial={reduced ? false : { x: dir * 60, opacity: 0 }}
                animate={{ x: 0, opacity: 1 }}
                exit={reduced ? { opacity: 0 } : { x: -dir * 60, opacity: 0 }}
                transition={{ duration: reduced ? 0 : 0.22, ease: [0.2, 0.8, 0.2, 1] }}
              >
                {focused ? (
                  <FeltCenter bet={focused} table={table} {...people} />
                ) : (
                  <NoBets onPropose={onPropose} />
                )}
              </motion.div>
            </AnimatePresence>
          </motion.div>
          {slots.map(({ id, index: seat }) => {
            const pos = seatPosition(seat, Math.max(seatCount, 2), aspect);
            return (
              <motion.div
                key={id}
                className="absolute z-10"
                style={{ x: "-50%", y: "-50%", left: `${pos.left}%`, top: `${pos.top}%` }}
                initial={reduced ? false : { opacity: 0, scale: 0.85 }}
                animate={{ opacity: 1, scale: 1 }}
                transition={seatTransition}
              >
                <Seat
                  id={id}
                  focused={focused}
                  chipOverride={jackblack ? jackblackChip(id) : holdem ? holdemChip(id) : undefined}
                  onClick={() => onSelectUser(id)}
                  {...people}
                />
              </motion.div>
            );
          })}
          {rail.length > 0 && (
            <motion.button
              key="others"
              onClick={onOpenOthers}
              className="group absolute z-10 flex w-16 flex-col items-center sm:w-20"
              style={{
                x: "-50%",
                y: "-50%",
                left: `${othersPos.left}%`,
                top: `${othersPos.top}%`,
              }}
              initial={reduced ? false : { opacity: 0, scale: 0.85 }}
              animate={{ opacity: 1, scale: 1 }}
              transition={seatTransition}
              aria-label={`${rail.length} other${rail.length === 1 ? "" : "s"} at this table`}
            >
              <span className="flex size-8 items-center justify-center rounded-full border-2 border-dashed border-foreground/40 bg-felt-rim font-display text-xs font-black transition-transform group-hover:scale-105 sm:size-10 sm:text-sm">
                +{rail.length}
              </span>
              <span className="relative mt-0.5 w-full rounded-md border bg-felt-rim px-1 py-0.5 text-center shadow-lg">
                <span className="block truncate text-[10px] font-semibold leading-tight sm:text-[11px]">
                  {rail.length} other{rail.length === 1 ? "" : "s"}
                </span>
              </span>
            </motion.button>
          )}
        </div>
      </div>
      {focused && (
        <div className="flex shrink-0 justify-center px-1 pt-1">
          <Button
            variant="hero"
            className="h-9 w-full sm:h-10 sm:w-auto sm:min-w-72"
            onClick={onOpenTicket}
            aria-label={`Open ${modeName(focused)} ticket: ${focused.question}`}
          >
            <Ticket /> Open {modeName(focused)} ticket
          </Button>
        </div>
      )}
    </div>
  );
}

/**
 * The felt's size inside the space it has, leaving room for the seats on its edge: as wide as it can be, and as tall,
 * up to MAX_STRETCH times longer than wide (or the other way round on a wide screen). `room` is the height there is.
 */
function useFeltSize() {
  const ref = useRef<HTMLDivElement>(null);
  const [box, setBox] = useState<{ width: number; height: number } | null>(null);
  useLayoutEffect(() => {
    const node = ref.current;
    if (!node) return;
    const measure = () => {
      const { width, height } = node.getBoundingClientRect();
      if (width > 0 && height > 0) setBox({ width, height });
    };
    measure();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(measure);
    observer.observe(node);
    return () => observer.disconnect();
  }, []);
  const roomX = box ? box.width - 2 * SEAT_ROOM.x : FALLBACK.width;
  const roomY = box ? box.height - SEAT_ROOM.top - SEAT_ROOM.bottom : FALLBACK.height;
  const w = Math.max(160, roomX);
  const h = Math.max(160, roomY);
  const size =
    h >= w
      ? { width: w, height: Math.min(h, w * MAX_STRETCH) }
      : { width: Math.min(w, h * MAX_STRETCH), height: h };
  return { ref, size: { ...size, room: h } };
}

function NoBets({ onPropose }: { onPropose?: (() => void) | undefined }) {
  return (
    <div className="flex flex-col items-center gap-3 text-center">
      <p className="font-display text-xl font-bold uppercase text-foreground/80">No open bets</p>
      {onPropose ? (
        <Button variant="hero" size="sm" onClick={onPropose}>
          <Plus /> Propose one
        </Button>
      ) : (
        <p className="text-xs text-foreground/60">You can't start bets here</p>
      )}
    </div>
  );
}

/**
 * The open bets as a row of chips above the felt, scrolling sideways: tap one to put it on the felt. Bets waiting on
 * you (a pick to make, your move, a result to call) come first, with a dot; then the rest by how soon they lock.
 */
function BetRail({
  bets,
  focusedId,
  onFocus,
  table,
  user,
}: {
  bets: Bet[];
  focusedId: string | undefined;
  onFocus: (id: string) => void;
  table: Table;
  user: User;
}) {
  const row = useRef<HTMLDivElement>(null);
  const now = useNow(bets.some((b) => b.status === "ACTIVE"));
  const rank = (bet: Bet) => {
    const status = ticketStatus(bet);
    if (status === "active") return secondsLeft(bet, now);
    return status === "pending" ? 1e7 : 2e7;
  };
  const order = [...bets].sort((a, b) => rank(a) - rank(b)).map((b) => b.id);
  useEffect(() => {
    const chip = row.current?.querySelector<HTMLElement>("[aria-current='true']");
    chip?.scrollIntoView?.({ block: "nearest", inline: "center", behavior: "smooth" });
  }, [focusedId]);
  return (
    <div
      ref={row}
      role="toolbar"
      aria-label="Open bets"
      className="flex shrink-0 gap-1.5 overflow-x-auto px-1 pb-1 pt-1.5 [scrollbar-width:none]"
    >
      {bets.map((bet) => (
        <RailChip
          key={bet.id}
          bet={bet}
          rank={order.indexOf(bet.id)}
          total={bets.length}
          focused={bet.id === focusedId}
          onClick={() => onFocus(bet.id)}
          table={table}
          user={user}
          now={now}
        />
      ))}
    </div>
  );
}

function RailChip({
  bet,
  rank,
  total,
  focused,
  onClick,
  table,
  user,
  now,
}: {
  bet: Bet;
  rank: number;
  total: number;
  focused: boolean;
  onClick: () => void;
  table: Table;
  user: User;
  now: number;
}) {
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  const Icon = mode.icon;
  const status = ticketStatus(bet);
  const needsYou = useNeedsYou(bet, user, table);
  const card = bet.modeId === "jackblack" || bet.modeId === "holdem";
  return (
    <button
      type="button"
      onClick={onClick}
      aria-current={focused}
      aria-label={`${mode.name}: ${bet.question}${needsYou ? " (waiting on you)" : ""}`}
      // Bets waiting on you first, by CSS order, since whether one is comes from a hook per chip.
      style={{ order: needsYou ? rank : total + rank }}
      className={cn(
        "relative flex h-9 shrink-0 items-center gap-1.5 rounded-full border px-3 text-xs font-semibold transition-colors",
        focused
          ? "border-primary bg-primary text-primary-foreground"
          : "bg-surface hover:bg-accent",
      )}
    >
      <Icon className="size-3.5 shrink-0" />
      {/* Card games by name; the rest by their question, since a row of "U2Pick"s says nothing. */}
      <span className="max-w-36 truncate">{card ? mode.name : bet.question}</span>
      {status === "active" ? (
        // A plain clock: dozens of rolling ones in a row would be noise.
        <span className="font-mono text-[11px] tabular-nums opacity-90">
          {formatClock(secondsLeft(bet, now))}
        </span>
      ) : (
        <span
          className={cn(
            "font-mono text-[9px] uppercase opacity-75",
            status === "resolved" && "text-status-resolved",
          )}
        >
          {status === "pending" ? "Live" : status === "resolved" ? "Done" : "Washed"}
        </span>
      )}
      {needsYou && (
        <span
          aria-hidden
          className="absolute -right-0.5 -top-0.5 size-2.5 animate-pulse rounded-full bg-invite ring-2 ring-background"
        />
      )}
    </button>
  );
}

function Seat({
  id,
  focused,
  chipOverride,
  onClick,
  ...people
}: People & {
  id: string;
  focused: Bet | undefined;
  /** A Jackblack game's chip for this seat (its total or result), in place of the pick chip. */
  chipOverride?: { label: string; tone: SeatTone } | null | undefined;
  onClick: () => void;
}) {
  const { user, expire, peopleKey } = people;
  const person = usePerson(id, user, expire, peopleKey);
  const chip = chipOverride !== undefined ? chipOverride : seatStatus(focused, id, user.id);
  const name = person?.name ?? "…";
  return (
    <button
      type="button"
      onClick={onClick}
      className="group flex w-16 flex-col items-center sm:w-20"
      aria-label={`${name}'s profile`}
    >
      <span className="relative">
        <PersonAvatar
          id={id}
          size="md"
          className={cn(
            "size-8 text-xs ring-felt-rim transition-transform group-hover:scale-105 sm:size-10 sm:text-sm",
            id === user.id && "ring-primary",
          )}
          user={user}
          expire={expire}
          queryKey={peopleKey}
        />
        {focused?.proposerId === id && (
          <span
            className="absolute -right-1 -top-1 flex size-4 items-center justify-center rounded-full bg-foreground font-display text-[9px] font-black text-background"
            title="Proposer"
          >
            P
          </span>
        )}
      </span>
      <span className="relative mt-0.5 w-full rounded-md border bg-felt-rim px-1 py-0.5 text-center shadow-lg">
        <span className="block truncate text-[10px] font-semibold leading-tight sm:text-[11px]">
          {name}
        </span>
      </span>
      {chip && (
        <span
          className={cn(
            "mt-0.5 max-w-full truncate rounded-full px-1.5 py-px font-mono text-[9px] font-bold uppercase",
            TONE[chip.tone],
          )}
        >
          {chip.label}
        </span>
      )}
    </button>
  );
}

const modeName = (bet: Bet) => MODES.find((m) => m.id === bet.modeId)?.name ?? "bet";
