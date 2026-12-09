import { Fragment, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { ChevronLeft, Plus, Search, Ticket } from "lucide-react";
import { useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, motion, useReducedMotionConfig } from "motion/react";
import { Button } from "@/components/ui/button";
import {
  useSeatMarks,
  type SeatMarks,
  FeltCenter,
  useNeedsYou,
  MODES,
  MiniCards,
  isCardGame,
  type Bet,
  formatClock,
  secondsLeft,
  ticketStatus,
} from "@/features/bets";
import { cn } from "@/lib/utils";
import type { Table } from "@/features/tables/api";
import { type User, PersonAvatar, usePerson } from "@/features/people";
import { arrangeSeats, seatPosition } from "@/features/tables/seating";
import { formatCents } from "@/lib/money";
import { useNow } from "@/lib/use-now";

/** The longest the stadium-shaped felt gets: its long side at most this many times its short side. */
const MAX_STRETCH = 1.9;
/** Room around the felt for the seats that sit on its edge (avatar above, name and chip below), in px. */
const SEAT_ROOM = { x: 40, top: 46, bottom: 52 };
/** More room under the felt when the seats show cards under their names (Hold'em), in px. */
const CARDS_UNDER_ROOM = 44;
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
 * in the middle, and Bet and Open ticket (or Join bet) under it; while you're playing a card game, its buttons take
 * that row (`useFeltGameControls`, the ticket's own). A seat opens that person's profile (in Jackblack it first shows
 * their hands in the middle); the "others" spot opens who didn't fit.
 */
export function Felt({
  table,
  bets,
  focused,
  onFocus,
  onOpenOthers,
  onSelectUser,
  onPropose,
  proposeBlock,
  onOpenTicket,
  joining,
  onJoin,
  joinDisabled,
  gameControls,
  raisePanel,
  ...people
}: People & {
  table: Table;
  bets: Bet[];
  focused: Bet | undefined;
  onFocus: (id: string) => void;
  /** The "+n" seat: the focused bet's Details when they're its players, else a list of who didn't fit. */
  onOpenOthers: () => void;
  onSelectUser: (userId: string) => void;
  /** Starts a bet here (the proposal sheet). */
  onPropose: () => void;
  /** Why you can't start a bet here, or null when you can; Bet is disabled with it as its hint. */
  proposeBlock: string | null;
  /** Opens the focused bet's ticket, where it's picked, called or played. */
  onOpenTicket: () => void;
  /** You can still join the focused bet (`useCanJoin`): your seat is held at the bottom and Open ticket says Join bet. */
  joining: boolean;
  /** Joins it: takes a card game seat, or opens a pick bet's ticket to pick a side. */
  onJoin: () => void;
  /** Another bet action is running or uncertain. */
  joinDisabled: boolean;
  /** The focused card game's buttons while you're playing it: they take the bottom row, with the ticket as an icon. */
  gameControls?: ReactNode;
  /** Hold'em's raise amount, sliding up over the bottom of the felt. */
  raisePanel?: ReactNode;
}) {
  const { user } = people;
  const { seated, rail } = arrangeSeats(table.memberIds, user.id, focused, { joining });
  // The seat tapped to show its cards in the middle (Jackblack), forgotten when another bet comes to the felt.
  const [view, setView] = useState<{ betId: string; userId: string } | null>(null);
  const viewing = view && view.betId === focused?.id ? view.userId : undefined;
  // What each seat shows about the focused bet, from its mode (the same marks, drawn the same way, for every mode).
  const marksOf = useSeatMarks(focused, user, viewing);
  const reduced = !!useReducedMotionConfig();
  const seatTransition = { duration: reduced ? 0 : 0.18 };
  // Cards under the names need room under the bottom seat.
  const cardsUnder = seated.some((id) => marksOf(id).cards?.under);
  const { ref, size } = useFeltSize(cardsUnder ? CARDS_UNDER_ROOM : 0);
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
        <BetRail
          bets={bets}
          focusedId={focused?.id}
          onFocus={choose}
          table={table}
          user={user}
          peopleKey={people.peopleKey}
        />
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
                  <FeltCenter bet={focused} table={table} viewing={viewing} {...people} />
                ) : (
                  <NoBets block={proposeBlock} />
                )}
              </motion.div>
            </AnimatePresence>
          </motion.div>
          {slots.map(({ id, index: seat }) => {
            const pos = seatPosition(seat, Math.max(seatCount, 2), aspect);
            const marks = marksOf(id);
            return (
              <Fragment key={id}>
                <motion.div
                  className="absolute z-10"
                  style={{ x: "-50%", y: "-50%", left: `${pos.left}%`, top: `${pos.top}%` }}
                  initial={reduced ? false : { opacity: 0, scale: 0.85 }}
                  animate={{ opacity: 1, scale: 1 }}
                  transition={seatTransition}
                >
                  <Seat
                    id={id}
                    focused={focused}
                    marks={marks}
                    held={joining && id === user.id}
                    onClick={() =>
                      marks.viewable && !marks.viewed && focused
                        ? setView({ betId: focused.id, userId: id })
                        : onSelectUser(id)
                    }
                    {...people}
                  />
                </motion.div>
                <AnimatePresence>
                  {marks.cards && !marks.cards.under && (
                    <SeatCards
                      key={`cards-${focused?.id}`}
                      cards={marks.cards}
                      pos={pos}
                      size={size}
                    />
                  )}
                  {marks.betCents !== undefined && (
                    <BetChip
                      key="bet"
                      cents={marks.betCents}
                      pos={pos}
                      size={size}
                      // Beside the cards when there are some in front of the seat.
                      beside={marks.cards && !marks.cards.under ? (marks.cards.big ? 52 : 34) : 0}
                    />
                  )}
                </AnimatePresence>
              </Fragment>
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
              <span className="relative mt-0.5 w-full rounded-md border border-foreground/10 bg-felt-rim/50 px-1 py-0.5 text-center text-foreground/85 backdrop-blur-[2px]">
                <span className="block truncate text-[10px] font-semibold leading-tight sm:text-[11px]">
                  {rail.length} other{rail.length === 1 ? "" : "s"}
                </span>
              </span>
            </motion.button>
          )}
        </div>
      </div>
      {gameControls ? (
        // Your move (or your pre-moves) in the card game, from its ticket's own buttons, on a strip of the table's rail;
        // the ticket stays a tap away.
        <div className="on-felt relative mx-auto w-full shrink-0 px-1 pt-1 sm:max-w-lg">
          <AnimatePresence>
            {raisePanel && (
              <motion.div
                key="raise"
                className="absolute inset-x-1 bottom-full z-30 mb-2 rounded-xl bg-felt-rim p-2 shadow-xl"
                initial={reduced ? false : { y: 24, opacity: 0 }}
                animate={{ y: 0, opacity: 1 }}
                exit={reduced ? { opacity: 0 } : { y: 24, opacity: 0 }}
                transition={{ duration: reduced ? 0 : 0.18 }}
              >
                {raisePanel}
              </motion.div>
            )}
          </AnimatePresence>
          <div className="flex items-center gap-1.5 rounded-xl bg-felt-rim p-1.5">
            <div className="min-w-0 flex-1">{gameControls}</div>
            {focused && (
              <Button
                size="icon"
                variant="outline"
                className="size-9 shrink-0 border-white/25 bg-black/20 text-white hover:bg-black/35 hover:text-white"
                onClick={onOpenTicket}
                aria-label={`Open ticket: ${focused.question}`}
              >
                <Ticket />
              </Button>
            )}
          </div>
        </div>
      ) : (
        // The table's two actions: start a bet, and open the focused one's ticket (where it's picked, called or played),
        // or join it while you aren't in it yet.
        <div className="flex shrink-0 justify-center gap-2 px-1 pt-1">
          <Button
            variant="outline"
            className="h-9 shrink-0 px-4 sm:h-10"
            disabled={!!proposeBlock}
            title={proposeBlock ?? undefined}
            onClick={onPropose}
          >
            <Plus /> Bet
          </Button>
          {focused &&
            (joining ? (
              // Until you're in: a card game seats you right here, a pick bet opens its ticket to pick a side.
              <Button
                variant="hero"
                className="h-9 min-w-0 flex-1 sm:h-10 sm:max-w-80"
                onClick={onJoin}
                disabled={joinDisabled}
                aria-label={`Join bet: ${focused.question}`}
              >
                <Plus /> Join bet
              </Button>
            ) : (
              <Button
                variant="hero"
                className="h-9 min-w-0 flex-1 sm:h-10 sm:max-w-80"
                onClick={onOpenTicket}
                aria-label={`Open ticket: ${focused.question}`}
              >
                <Ticket /> Open ticket
              </Button>
            ))}
        </div>
      )}
    </div>
  );
}

/**
 * The felt's size inside the space it has, leaving room for the seats on its edge: as wide as it can be, and as tall,
 * up to MAX_STRETCH times longer than wide (or the other way round on a wide screen). `room` is the height there is.
 */
function useFeltSize(extraBottom = 0) {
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
  const roomY = box ? box.height - SEAT_ROOM.top - SEAT_ROOM.bottom - extraBottom : FALLBACK.height;
  const w = Math.max(160, roomX);
  const h = Math.max(160, roomY);
  const size =
    h >= w
      ? { width: w, height: Math.min(h, w * MAX_STRETCH) }
      : { width: Math.min(w, h * MAX_STRETCH), height: h };
  return { ref, size: { ...size, room: h } };
}

function NoBets({ block }: { block: string | null }) {
  return (
    <div className="flex flex-col items-center gap-1.5 text-center">
      <p className="font-display text-xl font-bold uppercase text-foreground/80">No open bets</p>
      <p className="text-xs text-foreground/60">{block ?? "Start one with Bet below."}</p>
    </div>
  );
}

/**
 * The open bets as a row of chips above the felt, newest first and never reordered (owner decision, 2026-12-08: a
 * new bet goes to the start and nothing else moves): tap one to put it on the felt. Bets waiting on you (a pick to
 * make, your move, a result to call) have a dot. Search, at its start, opens over the whole row (`RailSearch`).
 */
function BetRail({
  bets,
  focusedId,
  onFocus,
  table,
  user,
  peopleKey,
}: {
  bets: Bet[];
  focusedId: string | undefined;
  onFocus: (id: string) => void;
  table: Table;
  user: User;
  peopleKey: readonly string[];
}) {
  const row = useRef<HTMLDivElement>(null);
  const [searching, setSearching] = useState(false);
  const now = useNow(bets.some((b) => b.status === "ACTIVE"));
  useEffect(() => {
    const chip = row.current?.querySelector<HTMLElement>("[aria-current='true']");
    chip?.scrollIntoView?.({ block: "nearest", inline: "center", behavior: "smooth" });
  }, [focusedId]);
  // A new chip at the start doesn't shove the row along when you've scrolled it: the focused chip stays put.
  const anchor = useRef<{ id: string; left: number } | null>(null);
  const ids = bets.map((b) => b.id).join();
  useLayoutEffect(() => {
    const node = row.current;
    const chip = node?.querySelector<HTMLElement>("[aria-current='true']");
    const before = anchor.current;
    if (node && chip && before && before.id === focusedId && node.scrollLeft > 0)
      node.scrollLeft += chip.offsetLeft - before.left;
    anchor.current = chip && focusedId ? { id: focusedId, left: chip.offsetLeft } : null;
  }, [ids, focusedId]);
  if (searching)
    return (
      <RailSearch
        bets={bets}
        now={now}
        user={user}
        peopleKey={peopleKey}
        onPick={(id) => {
          setSearching(false);
          onFocus(id);
        }}
        onClose={() => setSearching(false)}
      />
    );
  return (
    <div className="flex shrink-0 items-center gap-1.5 pt-1.5">
      <Button
        variant="outline"
        size="icon"
        className="size-9 shrink-0 rounded-full"
        onClick={() => setSearching(true)}
        aria-label="Search tickets"
      >
        <Search />
      </Button>
      <div
        ref={row}
        role="toolbar"
        aria-label="Open bets"
        className="flex min-w-0 flex-1 gap-1.5 overflow-x-auto px-1 pb-1 pt-1.5 [scrollbar-width:none]"
      >
        {bets.map((bet) => (
          <RailChip
            key={bet.id}
            bet={bet}
            focused={bet.id === focusedId}
            onClick={() => onFocus(bet.id)}
            table={table}
            user={user}
            now={now}
          />
        ))}
      </div>
    </div>
  );
}

const STATUS_WORDS: Record<ReturnType<typeof ticketStatus>, string> = {
  active: "active open picking",
  pending: "pending live locked in play",
  resolved: "resolved settled done",
  washed: "washed",
};

/**
 * Search over the table's active and pending tickets, covering the whole rail: by mode, question, status and who's in
 * (names come from the people already loaded for the seats). Results drop down over the felt; picking one puts it on
 * the felt. The back caret (or Escape) closes it.
 */
function RailSearch({
  bets,
  now,
  user,
  peopleKey,
  onPick,
  onClose,
}: {
  bets: Bet[];
  now: number;
  user: User;
  peopleKey: readonly string[];
  onPick: (id: string) => void;
  onClose: () => void;
}) {
  const [query, setQuery] = useState("");
  const queryClient = useQueryClient();
  const nameOf = (id: string) => {
    if (id === user.id) return `you ${user.username}`;
    const data = queryClient.getQueryData<{ username?: string; displayName?: string }>([
      ...peopleKey,
      "profile",
      id,
    ]);
    return data?.username ?? data?.displayName ?? "";
  };
  const tokens = query.toLowerCase().split(/\s+/).filter(Boolean);
  const results = bets
    .filter((bet) => bet.status === "ACTIVE" || bet.status === "PENDING")
    .filter((bet) => {
      if (tokens.length === 0) return true;
      const mode = MODES.find((m) => m.id === bet.modeId);
      const text = [
        mode?.name,
        bet.question,
        STATUS_WORDS[ticketStatus(bet)],
        bet.forFun ? "4fun" : "",
        ...[...new Set([bet.proposerId, ...bet.participantIds])].map(nameOf),
      ]
        .join(" ")
        .toLowerCase();
      return tokens.every((t) => text.includes(t));
    });
  return (
    <div className="relative z-30 shrink-0 pt-1.5">
      <div className="flex items-center gap-1.5">
        <Button
          variant="outline"
          size="icon"
          className="size-9 shrink-0 rounded-full"
          onClick={onClose}
          aria-label="Close search"
        >
          <ChevronLeft />
        </Button>
        <input
          autoFocus
          type="search"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Escape") onClose();
            if (e.key === "Enter" && results[0]) onPick(results[0].id);
          }}
          placeholder="Search modes, status, peers, etc"
          aria-label="Search tickets"
          className="h-9 min-w-0 flex-1 rounded-full border bg-surface px-4 text-sm outline-none focus-visible:ring-2 focus-visible:ring-primary"
        />
      </div>
      <ul
        aria-label="Matching tickets"
        className="absolute inset-x-0 top-full mt-1.5 max-h-[min(20rem,50dvh)] overflow-y-auto rounded-xl border bg-surface p-1 shadow-xl"
      >
        {results.length === 0 ? (
          <li className="px-3 py-2 text-sm text-muted-foreground">No tickets match.</li>
        ) : (
          results.map((bet) => {
            const mode = MODES.find((m) => m.id === bet.modeId)!;
            const Icon = mode.icon;
            const status = ticketStatus(bet);
            return (
              <li key={bet.id}>
                <button
                  type="button"
                  onClick={() => onPick(bet.id)}
                  className="flex w-full items-center gap-2 rounded-lg px-3 py-2 text-left text-sm hover:bg-accent"
                >
                  <Icon className="size-4 shrink-0" />
                  <span className="min-w-0 flex-1 truncate">
                    {isCardGame(bet.modeId) ? mode.name : bet.question}
                  </span>
                  <span className="shrink-0 font-mono text-[11px] uppercase text-muted-foreground">
                    {status === "active" ? formatClock(secondsLeft(bet, now)) : "Live"}
                  </span>
                </button>
              </li>
            );
          })
        )}
      </ul>
    </div>
  );
}

function RailChip({
  bet,
  focused,
  onClick,
  table,
  user,
  now,
}: {
  bet: Bet;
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
  const card = isCardGame(bet.modeId);
  return (
    <button
      type="button"
      onClick={onClick}
      aria-current={focused}
      aria-label={`${mode.name}: ${bet.question}${needsYou ? " (waiting on you)" : ""}`}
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
  marks,
  held = false,
  onClick,
  ...people
}: People & {
  id: string;
  focused: Bet | undefined;
  /** What this seat shows about the focused bet (`useSeatMarks`). */
  marks: SeatMarks;
  /** Your seat at a bet you can still join, held for you: faded, with a dashed ring, until you're in. */
  held?: boolean;
  onClick: () => void;
}) {
  const { user, expire, peopleKey } = people;
  const person = usePerson(id, user, expire, peopleKey);
  const name = person?.name ?? "…";
  const { turn, out, dealer, result, viewable, viewed } = marks;
  const state = [
    turn && "their move",
    dealer && "dealer",
    out && "out of this hand",
    marks.betCents !== undefined && `${formatCents(marks.betCents)} in`,
  ].filter(Boolean);
  return (
    <button
      type="button"
      onClick={onClick}
      className={cn(
        "group relative flex w-20 flex-col items-center transition-[opacity,filter] duration-300 sm:w-24",
        out && "opacity-45 grayscale",
      )}
      aria-label={`${viewable && !viewed ? `Show ${id === user.id ? "your" : `${name}'s`} cards` : `${id === user.id ? "Your" : `${name}'s`} profile`}${state.length ? ` (${state.join(", ")})` : ""}`}
      aria-pressed={viewable ? !!viewed : undefined}
    >
      <span className="relative">
        {turn && <TurnRing deadline={turn.deadline} seconds={turn.seconds} />}
        {result?.won && <WinGlow key={result.key} />}
        <PersonAvatar
          id={id}
          size="md"
          className={cn(
            "size-8 text-xs ring-felt-rim transition-transform group-hover:scale-105 sm:size-10 sm:text-sm",
            id === user.id && "ring-primary",
            held && "opacity-50 outline-dashed outline-2 outline-offset-2 outline-primary",
          )}
          user={user}
          expire={expire}
          queryKey={peopleKey}
        />
        {focused?.proposerId === id && (
          <Badge className="-right-1" title="Proposer">
            P
          </Badge>
        )}
        {dealer && (
          <Badge
            className="-left-1 bg-background text-foreground ring-1 ring-foreground"
            title="Dealer"
          >
            D
          </Badge>
        )}
        {result?.cents !== undefined && result.cents !== 0 && (
          <ResultFloat key={result.key} cents={result.cents} />
        )}
      </span>
      <span
        className={cn(
          "relative mt-0.5 w-full rounded-md border border-foreground/10 bg-felt-rim/50 px-1 py-0.5 text-center text-foreground/85 backdrop-blur-[2px]",
          // Whose cards are in the middle.
          viewed && "border-primary text-foreground",
        )}
      >
        <span className="block truncate text-[10px] font-semibold leading-tight sm:text-[11px]">
          {name}
        </span>
      </span>
      {marks.cards?.under && (
        // Under the name and out of the seat's layout, so the picture stays on the rim.
        <span className="pointer-events-none absolute left-1/2 top-full mt-0.5 flex -translate-x-1/2 flex-col items-center gap-0.5">
          <MiniCards cards={marks.cards.codes} slots={0} size={marks.cards.big ? "md" : "sm"} />
          {marks.cards.label && <CardsLabel>{marks.cards.label}</CardsLabel>}
        </span>
      )}
    </button>
  );
}

function Badge({
  className,
  title,
  children,
}: {
  className: string;
  title: string;
  children: React.ReactNode;
}) {
  return (
    <span
      className={cn(
        "absolute -top-1 flex size-4 items-center justify-center rounded-full bg-foreground font-display text-[9px] font-black text-background",
        className,
      )}
      title={title}
    >
      {children}
    </span>
  );
}

/** Whose move it is: a ring around their picture that drains toward their deadline (full and pulsing with none). */
function TurnRing({ deadline, seconds }: { deadline: string | undefined; seconds: number }) {
  const now = useNow(!!deadline);
  const share =
    deadline && seconds > 0
      ? Math.min(1, Math.max(0, (Date.parse(deadline) - now) / (seconds * 1000)))
      : 1;
  const radius = 46;
  const around = 2 * Math.PI * radius;
  return (
    <svg
      viewBox="0 0 100 100"
      className={cn(
        "pointer-events-none absolute -inset-[5px] size-[calc(100%+10px)] -rotate-90",
        !deadline && "animate-pulse",
      )}
      aria-hidden
    >
      <circle
        cx="50"
        cy="50"
        r={radius}
        strokeWidth="7"
        strokeLinecap="round"
        strokeDasharray={around}
        strokeDashoffset={around * (1 - share)}
        className={cn(
          "fill-none transition-[stroke-dashoffset] duration-1000 ease-linear",
          share < 0.25 ? "stroke-loss" : "stroke-status-active",
        )}
      />
    </svg>
  );
}

/** A short win-colored ring that swells and fades around a winner's picture. */
function WinGlow() {
  const reduced = !!useReducedMotionConfig();
  return (
    <motion.span
      aria-hidden
      className="pointer-events-none absolute -inset-1 rounded-full ring-4 ring-win"
      initial={{ opacity: 0, scale: 1 }}
      animate={{ opacity: [0, 1, 1, 0], scale: reduced ? 1 : [1, 1.15, 1.25, 1.35] }}
      transition={{ duration: 2.2, times: [0, 0.15, 0.6, 1], ease: "easeOut" }}
    />
  );
}

/** A hand's result rising from the seat as +/− in the win or loss color, then fading. */
function ResultFloat({ cents }: { cents: number }) {
  const reduced = !!useReducedMotionConfig();
  return (
    <motion.span
      aria-hidden
      className={cn(
        "pointer-events-none absolute bottom-full left-1/2 z-20 -translate-x-1/2 whitespace-nowrap font-display text-sm font-black drop-shadow-[0_1px_2px_rgb(0_0_0/0.8)] sm:text-base",
        cents > 0 ? "text-win" : "text-loss",
      )}
      initial={{ opacity: 0, y: 6 }}
      animate={{ opacity: [0, 1, 1, 0], y: reduced ? 0 : [6, -6, -14, -24] }}
      transition={{ duration: 2.6, times: [0, 0.15, 0.7, 1], ease: "easeOut" }}
    >
      {formatCents(cents, true)}
    </motion.span>
  );
}

/**
 * A point between a seat and the middle of the felt, as left/top: far enough in to clear the seat's picture and name
 * (more along the long sides) plus `beyond` px, never past the middle; then `beside` px across that line (so a chip
 * sits next to the seat's cards instead of further in, where the middle's content is).
 */
function towardMiddle(
  pos: { left: number; top: number },
  size: { width: number; height: number },
  { beyond = 0, beside = 0 }: { beyond?: number; beside?: number } = {},
) {
  const dx = ((50 - pos.left) / 100) * size.width;
  const dy = ((50 - pos.top) / 100) * size.height;
  const length = Math.hypot(dx, dy) || 1;
  const [ux, uy] = [dx / length, dy / length];
  const reach = Math.min(length * 0.6, 48 + 16 * Math.abs(ux) + beyond);
  return {
    left: `calc(${pos.left}% + ${ux * reach - uy * beside}px)`,
    top: `calc(${pos.top}% + ${uy * reach + ux * beside}px)`,
  };
}

/** What a seat's cards make, under them. */
function CardsLabel({ children }: { children: ReactNode }) {
  return (
    <span className="max-w-24 truncate whitespace-nowrap rounded bg-felt-rim/80 px-1 font-mono text-[9px] font-bold uppercase leading-tight text-foreground sm:text-[10px]">
      {children}
    </span>
  );
}

/** How much further in than a lone chip cards sit, to clear the seat's badges. */
const CARDS_IN = 10;

/** Cards in front of a seat (`SeatMarks.cards`), with a short label under them. */
function SeatCards({
  cards,
  pos,
  size,
}: {
  cards: NonNullable<SeatMarks["cards"]>;
  pos: { left: number; top: number };
  size: { width: number; height: number };
}) {
  const reduced = !!useReducedMotionConfig();
  return (
    <motion.span
      className="pointer-events-none absolute z-10 flex flex-col items-center gap-0.5"
      // A little further in than a chip, to clear the seat's badges.
      style={{ x: "-50%", y: "-50%", ...towardMiddle(pos, size, { beyond: CARDS_IN }) }}
      initial={reduced ? false : { opacity: 0, scale: 0.6 }}
      animate={{ opacity: 1, scale: 1 }}
      exit={{ opacity: 0, scale: reduced ? 1 : 0.6 }}
      transition={{ duration: reduced ? 0 : 0.2 }}
    >
      <MiniCards cards={cards.codes} slots={0} size={cards.big ? "md" : "sm"} />
      {cards.label && <CardsLabel>{cards.label}</CardsLabel>}
    </motion.span>
  );
}

/** What a player has in front of them, as a chip between their seat and the middle of the felt. */
function BetChip({
  cents,
  pos,
  size,
  beside,
}: {
  cents: number;
  pos: { left: number; top: number };
  size: { width: number; height: number };
  /** How far across it sits, next to cards in front of the seat (none: straight in from the seat). */
  beside: number;
}) {
  const reduced = !!useReducedMotionConfig();
  return (
    <motion.span
      className="pointer-events-none absolute z-10 flex items-center gap-1 rounded-full border bg-felt-rim px-1.5 py-px font-mono text-[10px] font-bold tabular-nums shadow-md sm:text-[11px]"
      style={{
        x: "-50%",
        y: "-50%",
        ...(beside
          ? towardMiddle(pos, size, { beyond: CARDS_IN, beside })
          : towardMiddle(pos, size)),
      }}
      initial={reduced ? false : { opacity: 0, scale: 0.6 }}
      animate={{ opacity: 1, scale: 1 }}
      exit={{ opacity: 0, scale: reduced ? 1 : 0.6 }}
      transition={{ duration: reduced ? 0 : 0.2 }}
    >
      <span
        aria-hidden
        className="size-2 rounded-full bg-status-resolved ring-1 ring-foreground/40"
      />
      {formatCents(cents)}
    </motion.span>
  );
}
