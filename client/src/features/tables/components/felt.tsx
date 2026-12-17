import { plural } from "@/lib/plural";
import { keys } from "@/lib/query-keys";
import { Fragment, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { ChevronLeft, Plus, Search, Ticket } from "lucide-react";
import { BrandMark } from "@/components/brand-mark";
import { useQueryClient } from "@tanstack/react-query";
import { AnimatePresence, motion, useReducedMotionConfig } from "motion/react";
import { Button } from "@/components/ui/button";
import {
  useSeatMarks,
  type SeatMarks,
  FeltCenter,
  useNeedsYou,
  MODES,
  CardRow,
  DrainRing,
  isCardGame,
  type Bet,
  type FeltTier,
  feltTier,
  formatClock,
  secondsLeft,
  ticketStatus,
} from "@/features/bets";
import { cn } from "@/lib/utils";
import type { Table } from "@/features/tables/api";
import { PersonAvatar, usePerson, useUser } from "@/features/people";
import { onlyWatching, SEARCH_GROUPS, searchGroup } from "@/features/tables/felt-focus";
import { arrangeSeats, seatPosition } from "@/features/tables/seating";
import { formatCents } from "@/lib/money";
import { useNow } from "@/lib/use-now";

/** The longest the stadium-shaped felt gets: its long side at most this many times its short side. */
const MAX_STRETCH = 1.9;
/**
 * Room around the felt for the seats that sit on its edge (avatar above; name, then points and cards below), in px.
 * The same in every mode and state, so the felt never resizes (owner decision, 2026-12-08).
 */
const SEAT_ROOM = { x: 40, top: 46, bottom: 52 };
/**
 * A phone felt this wide (a Pro Max-size phone, not a standard one) draws the middle a size up: the header and
 * Jackblack's hands. Wider felts are tablets and desktops (`sm`), which already draw it bigger.
 */
const ROOMY_WIDTH = { min: 330, max: 480 };
/** Before the first measurement (and in tests), a phone-sized felt. */
const FALLBACK = { width: 300, height: 420 };

/**
 * The card-room table, which fills the space it's given: a rail of the open bets along the top, the felt (a long
 * stadium on a phone, a wide one on a desktop) with members seated evenly around its edge and the focused bet played
 * in the middle, and Bet and Open ticket (or Join bet) under it; while you're playing a card game, its buttons take
 * that row (`useFeltGameControls`, the ticket's own). A seat opens that person's profile; the "others" spot opens who
 * didn't fit.
 */
/** Thread on the felt: faint, centered, behind everything, with a soft shadow. */
const STITCH =
  "pointer-events-none absolute left-1/2 -translate-x-1/2 text-white/[0.055] [filter:drop-shadow(0_2px_1px_rgb(0_0_0/0.35))] [stroke-linejoin:round] [stroke:rgb(255_255_255/0.07)]";

/**
 * "P2PICKS" in the top left's wordmark type (`font-display`, black, uppercase), as thread: drawn in SVG so its letters
 * get the same running stitch as the mark, and stretched to one width whatever the font's metrics.
 */
function StitchedWordmark({ className }: { className: string }) {
  return (
    <svg
      aria-hidden
      viewBox="0 0 400 70"
      className={cn("font-display font-black uppercase", className)}
    >
      <text
        x="200"
        y="58"
        textAnchor="middle"
        fontSize="68"
        textLength="380"
        lengthAdjust="spacingAndGlyphs"
        fill="currentColor"
        className="[stroke-dasharray:4_4] [stroke-width:1.5]"
      >
        P2PICKS
      </text>
    </svg>
  );
}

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
  onPick,
  onDetails,
  joining,
  onJoin,
  joinDisabled,
  gameControls,
  raisePanel,
}: {
  table: Table;
  bets: Bet[];
  focused: Bet | undefined;
  onFocus: (id: string) => void;
  /** The "+n" seat: the focused bet's Details when they're its players (`fromBet`), else a list of who didn't fit. */
  onOpenOthers: (rail: string[], fromBet: boolean) => void;
  onSelectUser: (userId: string) => void;
  /** Starts a bet here (the proposal sheet). */
  onPropose: () => void;
  /** Why you can't start a bet here, or null when you can; Bet is disabled with it as its hint. */
  proposeBlock: string | null;
  /** Opens the focused bet's ticket on the Tickets page, where it's called and its Details and history are. */
  onOpenTicket: () => void;
  /** While you can pick a side of the focused pick bet: tapping one on the felt asks to confirm it. */
  onPick?: ((choice: string) => void) | undefined;
  /** Opens the focused bet's details (the circled i after its question). */
  onDetails: () => void;
  /** You can still join the focused bet (`useCanJoin`): your seat is held at the bottom. */
  joining: boolean;
  /** Takes the focused card game's seat; with it, Open ticket says Join bet. A pick bet has none: its sides are the join. */
  onJoin?: (() => void) | undefined;
  /** Another bet action is running or uncertain. */
  joinDisabled: boolean;
  /** The focused card game's buttons while you're playing it: they take the bottom row, with the ticket as an icon. */
  gameControls?: ReactNode;
  /** Hold'em's raise amount, sliding up over the bottom of the felt. */
  raisePanel?: ReactNode;
}) {
  const user = useUser();
  const { ref, size } = useFeltSize();
  // The felt's look for its size (`FeltTier`). It depends on the screen, never on the game, so nothing moves mid-hand.
  const tier = feltTier(size.height);
  const { seated, rail, fromBet } = arrangeSeats(table.memberIds, user.id, focused, {
    joining,
    tier,
  });
  // What each seat shows about the focused bet, from its mode (the same marks, drawn the same way, for every mode).
  const marksOf = useSeatMarks(focused);
  const reduced = !!useReducedMotionConfig();
  const seatTransition = { duration: reduced ? 0 : 0.18 };
  const aspect = size.height / size.width;
  // Your cards on the felt above your seat at the full look (measured with the tallest middle: a Jackblack dealer
  // hand over a hand being played); leaner, beside your seat.
  const cardsWhere = tier === "full" ? "felt" : "beside";
  const roomy = size.width >= ROOMY_WIDTH.min && size.width < ROOMY_WIDTH.max;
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
      {/* Always there, empty or not, so the felt keeps its size. */}
      <BetRail bets={bets} focusedId={focused?.id} onFocus={choose} />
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
          {/* The P2Picks mark near the top and the wordmark near the bottom, stitched into the cloth (owner decision,
              2026-12-09): a faint thread fill, a running stitch round each edge, a soft shadow. */}
          <BrandMark
            aria-hidden
            className={cn(
              STITCH,
              "top-[19%] w-[24%] max-w-36 [stroke-dasharray:12_10] [stroke-width:5]",
            )}
          />
          <StitchedWordmark className={cn(STITCH, "bottom-[16%] w-[30%] max-w-44")} />
          {/* A size container: the middle's widgets scale with its height (`cqh`, as the scoreboard's scores do). */}
          <motion.div
            className="absolute inset-x-[14%] inset-y-[13%] flex touch-pan-y items-center justify-center overflow-hidden [container-type:size]"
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
                className="flex h-full w-full items-center justify-center"
                custom={dir}
                initial={reduced ? false : { x: dir * 60, opacity: 0 }}
                animate={{ x: 0, opacity: 1 }}
                exit={reduced ? { opacity: 0 } : { x: -dir * 60, opacity: 0 }}
                transition={{ duration: reduced ? 0 : 0.22, ease: [0.2, 0.8, 0.2, 1] }}
              >
                {focused ? (
                  <FeltCenter
                    bet={focused}
                    tier={tier}
                    roomy={roomy}
                    onPick={onPick}
                    onDetails={onDetails}
                  />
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
                    tier={tier}
                    // Only your own cards go on the felt above you; a spectator's bottom seat keeps them beside it.
                    bottom={seat === 0 ? (id === user.id ? cardsWhere : "beside") : undefined}
                    onClick={() => onSelectUser(id)}
                  />
                </motion.div>
                {/* A pick bet's winner (won) or a card game's (points up). */}
                {marks.result && (marks.result.won || (marks.result.cents ?? 0) > 0) && (
                  <PotFlight key={`pot-${marks.result.key}`} pos={pos} size={size} />
                )}
                <AnimatePresence>
                  {seat === 0 && id === user.id && cardsWhere === "felt" && marks.cards?.under && (
                    <CardsOnFelt key={`cards-${focused?.id}`} cards={marks.cards} pos={pos} />
                  )}
                </AnimatePresence>
              </Fragment>
            );
          })}
          {rail.length > 0 && (
            <motion.button
              key="others"
              onClick={() => onOpenOthers(rail, fromBet)}
              className={cn(
                "group absolute z-10 flex flex-col items-center",
                tier === "tight" ? "w-14" : "w-16 sm:w-20",
              )}
              style={{
                x: "-50%",
                y: "-50%",
                left: `${othersPos.left}%`,
                top: `${othersPos.top}%`,
              }}
              initial={reduced ? false : { opacity: 0, scale: 0.85 }}
              animate={{ opacity: 1, scale: 1 }}
              transition={seatTransition}
              aria-label={`${plural(rail.length, "other")} at this table`}
            >
              <span
                className={cn(
                  "flex items-center justify-center rounded-full border-2 border-dashed border-foreground/40 bg-felt-rim font-display text-xs font-black transition-transform group-hover:scale-105",
                  tier === "tight" ? "size-7" : "size-8 sm:size-10 sm:text-sm",
                )}
              >
                +{rail.length}
              </span>
              <span className="relative mt-0.5 w-full rounded-md border border-foreground/10 bg-felt-rim/75 px-1 py-0.5 text-center text-foreground/85">
                <span className="block truncate text-[10px] font-semibold leading-tight sm:text-[11px]">
                  {plural(rail.length, "other")}
                </span>
              </span>
            </motion.button>
          )}
        </div>
      </div>
      {gameControls ? (
        // Your move (or your pre-moves) in the card game, from its ticket's own buttons, on a strip of the table's rail;
        // the ticket stays a tap away.
        <div className="on-felt relative mx-auto h-[52px] w-full shrink-0 px-1 pt-1 sm:max-w-lg">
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
            {/* Bet stays on the left as an icon, so the moves keep their width (owner decision, 2026-12-09). */}
            <Button
              size="icon"
              variant="outline"
              className="size-9 shrink-0"
              disabled={!!proposeBlock}
              title={proposeBlock ?? undefined}
              onClick={onPropose}
              aria-label="New Bet"
            >
              <Plus />
            </Button>
            <div className="min-w-0 flex-1">{gameControls}</div>
            {focused && (
              <Button
                size="icon"
                variant="hero"
                className="size-9 shrink-0"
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
        // The same height as the game's buttons, so the felt doesn't move when they swap.
        <div className="flex h-[52px] shrink-0 items-center justify-center gap-2 px-1 pt-1">
          <Button
            variant="outline"
            className="h-9 shrink-0 px-4 sm:h-10"
            disabled={!!proposeBlock}
            title={proposeBlock ?? undefined}
            onClick={onPropose}
          >
            <Plus /> New Bet
          </Button>
          {focused &&
            (joining && onJoin ? (
              // Until you're in, a card game seats you right here.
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
 * Chips that share a title also name their proposer ("Jackblack, Ann"; owner decision, 2026-12-09).
 */
function BetRail({
  bets,
  focusedId,
  onFocus,
}: {
  bets: Bet[];
  focusedId: string | undefined;
  onFocus: (id: string) => void;
}) {
  const titles = new Map<string, number>();
  for (const bet of bets) titles.set(chipTitle(bet), (titles.get(chipTitle(bet)) ?? 0) + 1);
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
  return (
    // Search slides out over the rail rather than replacing it, so the felt below never moves.
    <div className="relative flex shrink-0 items-center gap-1.5 pt-1.5">
      <AnimatePresence>
        {searching && (
          <RailSearch
            key="search"
            bets={bets}
            now={now}
            onPick={(id) => {
              setSearching(false);
              onFocus(id);
            }}
            onClose={() => setSearching(false)}
          />
        )}
      </AnimatePresence>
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
        inert={searching}
        className="flex min-w-0 flex-1 gap-1.5 overflow-x-auto px-1 pb-1 pt-1.5 [scrollbar-width:none]"
      >
        {bets.map((bet) => (
          <RailChip
            key={bet.id}
            bet={bet}
            focused={bet.id === focusedId}
            onClick={() => onFocus(bet.id)}
            now={now}
            namesProposer={(titles.get(chipTitle(bet)) ?? 0) > 1}
          />
        ))}
      </div>
    </div>
  );
}

/** ", Ann" after a chip's title; mounted only on chips that share a title, so others never load a profile. */
function ProposerSuffix({ id }: { id: string }) {
  const person = usePerson(id);
  return person ? <span className="font-normal opacity-80">, {person.name}</span> : null;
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
 * the felt. The back caret, Escape or a tap outside it closes it.
 */
function RailSearch({
  bets,
  now,
  onPick,
  onClose,
}: {
  bets: Bet[];
  now: number;
  onPick: (id: string) => void;
  onClose: () => void;
}) {
  const user = useUser();
  const [query, setQuery] = useState("");
  const queryClient = useQueryClient();
  const nameOf = (id: string) => {
    if (id === user.id) return `you ${user.username}`;
    const data = queryClient.getQueryData<{ username?: string; displayName?: string }>(
      keys.profile(user.id, id),
    );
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
  // Open bets you can join or are in, then yours, then the rest (each newest first, as the rail): empty groups skipped.
  const grouped = SEARCH_GROUPS.map((group) => ({
    ...group,
    bets: results.filter((bet) => searchGroup(bet, user.id) === group.id),
  })).filter((group) => group.bets.length > 0);
  const reduced = !!useReducedMotionConfig();
  const ease = [0.2, 0.8, 0.2, 1] as const;
  // A tap anywhere but the search bar or its results closes it (owner decision, 2026-12-09).
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const away = (event: PointerEvent) => {
      if (!box.current?.contains(event.target as Node)) onClose();
    };
    document.addEventListener("pointerdown", away, true);
    return () => document.removeEventListener("pointerdown", away, true);
  }, [onClose]);
  return (
    // Over the rail at its exact size, opening from the search button on the left.
    // Only the bar is clipped as it slides; the results hang below it.
    <motion.div ref={box} className="absolute inset-0 z-30" exit={{ opacity: 1 }}>
      <motion.div
        className="flex h-full w-full items-center gap-1.5 bg-background pr-1 pt-1.5"
        initial={reduced ? false : { clipPath: "inset(0 calc(100% - 2.5rem) 0 0)" }}
        animate={{ clipPath: "inset(0 0% 0 0)" }}
        exit={reduced ? { opacity: 0 } : { clipPath: "inset(0 calc(100% - 2.5rem) 0 0)" }}
        transition={{ duration: reduced ? 0 : 0.22, ease }}
      >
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
            if (e.key === "Enter" && grouped[0]) onPick(grouped[0].bets[0]!.id);
          }}
          placeholder="Search modes, status, peers, etc"
          aria-label="Search tickets"
          className="h-9 min-w-0 flex-1 rounded-full border bg-surface px-4 text-sm outline-none focus-visible:ring-2 focus-visible:ring-primary"
        />
      </motion.div>
      <motion.div
        className="absolute inset-x-0 top-full mt-1.5 max-h-[min(20rem,50dvh)] overflow-y-auto rounded-xl border bg-surface p-1 shadow-xl"
        initial={reduced ? false : { opacity: 0, y: -6 }}
        animate={{
          opacity: 1,
          y: 0,
          transition: { duration: reduced ? 0 : 0.18, delay: reduced ? 0 : 0.12 },
        }}
        exit={{ opacity: 0, transition: { duration: reduced ? 0 : 0.12 } }}
      >
        {results.length === 0 ? (
          <p className="px-3 py-2 text-sm text-muted-foreground">No tickets match.</p>
        ) : (
          <>
            <div
              aria-hidden
              className={cn(
                SEARCH_COLUMNS,
                "sticky top-0 bg-surface px-3 pb-1 pt-1.5 font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground",
              )}
            >
              <span>Proposer</span>
              <span>Description</span>
              <span className="text-right">Status</span>
            </div>
            <div role="region" aria-label="Matching tickets">
              {grouped.map((group) => (
                <section key={group.id} aria-label={group.label}>
                  <h4 className="px-3 pb-0.5 pt-2 font-mono text-[10px] font-bold uppercase tracking-wider text-muted-foreground">
                    {group.label}
                  </h4>
                  <ul aria-label={`${group.label} tickets`}>
                    {group.bets.map((bet) => {
                      const status = ticketStatus(bet);
                      return (
                        <li key={bet.id}>
                          <button
                            type="button"
                            onClick={() => onPick(bet.id)}
                            className={cn(
                              SEARCH_COLUMNS,
                              "w-full rounded-lg px-3 py-2 text-left text-sm hover:bg-accent",
                              group.id === "watching" && "opacity-70 hover:opacity-100",
                            )}
                          >
                            <ProposerName id={bet.proposerId} />
                            <span className="min-w-0 truncate">{chipTitle(bet)}</span>
                            <span className="text-right font-mono text-[11px] uppercase text-muted-foreground">
                              {status === "active" ? formatClock(secondsLeft(bet, now)) : "Live"}
                            </span>
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                </section>
              ))}
            </div>
          </>
        )}
      </motion.div>
    </motion.div>
  );
}

/** The search results' columns: proposer, description, status. */
const SEARCH_COLUMNS = "grid grid-cols-[minmax(0,6.5rem)_minmax(0,1fr)_3rem] items-center gap-3";

/** A search result's proposer: "You", or their name once loaded (most already are, from the seats). */
function ProposerName({ id }: { id: string }) {
  const person = usePerson(id);
  return <span className="min-w-0 truncate text-muted-foreground">{person?.name ?? ""}</span>;
}

/** A chip's title: card games by name; the rest by their question, since a row of "U2Pick"s says nothing. */
function chipTitle(bet: Bet): string {
  return isCardGame(bet.modeId) ? MODES.find((m) => m.id === bet.modeId)!.name : bet.question;
}

/** `namesProposer` when another chip shares this one's title, so the chip names its proposer to tell them apart. */
function RailChip({
  bet,
  focused,
  onClick,
  now,
  namesProposer,
}: {
  bet: Bet;
  focused: boolean;
  onClick: () => void;
  now: number;
  namesProposer: boolean;
}) {
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  const Icon = mode.icon;
  const status = ticketStatus(bet);
  const needsYou = useNeedsYou(bet);
  const user = useUser();
  // Locked and you're only watching: dimmed, in its place (the rail never reorders), so your bets stand out.
  const watching = !focused && onlyWatching(bet, user.id);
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
        watching && "opacity-55 hover:opacity-100",
      )}
    >
      <Icon className="size-3.5 shrink-0" />
      <span className="max-w-36 truncate">
        {chipTitle(bet)}
        {namesProposer && <ProposerSuffix id={bet.proposerId} />}
      </span>
      {status === "active" ? (
        // A plain clock: dozens of rolling ones in a row would be noise.
        <span className="font-mono text-[11px] tabular-nums opacity-90">
          {formatClock(secondsLeft(bet, now))}
        </span>
      ) : (
        <span
          className={cn(
            "font-mono text-[10px] uppercase opacity-75",
            // Gold on a plain chip; on the focused (green) chip it takes the chip's own text color.
            status === "resolved" && !focused && "text-status-resolved",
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
  tier,
  bottom,
  onClick,
}: {
  /**
   * The bottom seat (yours, when you're in) keeps nothing under its name, so the felt needs no room there (owner
   * decisions, 2026-12-09): its chip, pill or tag sit to the left of the picture, and its cards on the felt above it
   * (`CardsOnFelt`), or to the right of the picture where the felt is too short for them.
   */
  bottom?: "felt" | "beside" | undefined;
  id: string;
  focused: Bet | undefined;
  /** What this seat shows about the focused bet (`useSeatMarks`). */
  marks: SeatMarks;
  /** Your seat at a bet you can still join, held for you: faded, with a dashed ring, until you're in. */
  held?: boolean;
  /** The felt's look: a smaller seat at `tight`, where a pick's side is left off (and shorter at `compact`). */
  tier: FeltTier;
  onClick: () => void;
}) {
  const user = useUser();
  const person = usePerson(id);
  const name = person?.name ?? "…";
  const { turn, out, dealer, result } = marks;
  const tight = tier === "tight";
  // A pick's side: shorter at the compact look, left off at the tight one (its name says it to screen readers).
  const side = marks.side && !tight && (
    <CardsLabel className={tier === "compact" ? "max-w-16" : undefined}>{marks.side}</CardsLabel>
  );
  const word = marks.tag ? <CardsLabel>{marks.tag}</CardsLabel> : side;
  const state = [
    turn && "their move",
    dealer && "dealer",
    out && "out of this hand",
    marks.betCents !== undefined && `${formatCents(marks.betCents)} in`,
    marks.tag,
    marks.side,
    marks.pill && `${marks.pill} in`,
  ].filter(Boolean);
  return (
    <button
      type="button"
      onClick={onClick}
      className={cn(
        "group relative flex flex-col items-center transition-[opacity,filter] duration-300",
        tight ? "w-16" : "w-20 sm:w-24",
        out && "opacity-45 grayscale",
      )}
      aria-label={`${id === user.id ? "Your" : `${name}'s`} profile${state.length ? ` (${state.join(", ")})` : ""}`}
    >
      <span className="relative">
        {turn && <TurnRing deadline={turn.deadline} seconds={turn.seconds} />}
        {result?.won && <WinGlow key={result.key} />}
        <PersonAvatar
          id={id}
          size="md"
          className={cn(
            "ring-felt-rim transition-transform group-hover:scale-105",
            tight ? "size-7 text-[11px]" : "size-8 text-xs sm:size-10 sm:text-sm",
            id === user.id && "ring-primary",
            held && "opacity-50 outline-dashed outline-2 outline-offset-2 outline-primary",
          )}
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
      <span className="relative mt-0.5 w-full rounded-md border border-foreground/10 bg-felt-rim/75 px-1 py-0.5 text-center text-foreground/85">
        <span className="block truncate text-[10px] font-semibold leading-tight sm:text-[11px]">
          {name}
        </span>
      </span>
      {bottom ? (
        <>
          {bottom === "beside" && marks.cards?.under && (
            // Right beside the picture (not the name's edge), so a long split still fits a narrow phone.
            <span
              className={cn(
                "pointer-events-none absolute top-0 flex flex-col items-start gap-1",
                tight ? "left-[calc(50%+18px)]" : "left-[calc(50%+22px)] sm:left-[calc(50%+26px)]",
              )}
            >
              {/* Keyed by bet: switching bets shows their cards, it doesn't deal them. */}
              <Hands key={focused?.id} cards={marks.cards} fan />
              {marks.cards.label && <CardsLabel>{marks.cards.label}</CardsLabel>}
            </span>
          )}
          {(marks.betCents !== undefined || marks.pill) && (
            <span className="pointer-events-none absolute right-full top-1 mr-1 flex flex-col items-end gap-1">
              {marks.betCents !== undefined && (
                <SeatChip key={marks.betCents}>{formatCents(marks.betCents)}</SeatChip>
              )}
              {marks.pill && <SeatChip key={marks.pill}>{marks.pill}</SeatChip>}
            </span>
          )}
          {/* The tag (Fold, All in, a split's totals) or a pick's side under the name, as at every other seat. */}
          {word && (
            <span className="pointer-events-none absolute left-1/2 top-full mt-0.5 -translate-x-1/2">
              {word}
            </span>
          )}
        </>
      ) : (
        (marks.betCents !== undefined || marks.cards?.under || word || marks.pill) && (
          // Under the name, out of the seat's layout so the picture stays on the rim: their cards (when the mode puts them
          // here) beside the points they have in, then what the cards make (or the seat's tag).
          <span className="pointer-events-none absolute left-1/2 top-full mt-0.5 flex -translate-x-1/2 flex-col items-center gap-0.5">
            <span className="flex items-center gap-1">
              {marks.cards?.under && <Hands key={focused?.id} cards={marks.cards} />}
              {marks.betCents !== undefined && (
                <SeatChip key={marks.betCents}>{formatCents(marks.betCents)}</SeatChip>
              )}
              {/* With no cards, the tag (or a pick's side) shares the row (a short felt has no height to spare). */}
              {!marks.cards?.under && word}
              {/* Under the name with the totals, not out on the felt (owner decision, 2026-12-09). */}
              {marks.pill && <SeatChip key={marks.pill}>{marks.pill}</SeatChip>}
            </span>
            {marks.cards?.under && marks.cards.label && (
              <CardsLabel>{marks.cards.label}</CardsLabel>
            )}
          </span>
        )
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
        "absolute -top-1 flex size-4 items-center justify-center rounded-full bg-foreground font-display text-[10px] font-black text-background",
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
  const share = deadline && seconds > 0 ? (Date.parse(deadline) - now) / (seconds * 1000) : 1;
  return (
    <DrainRing
      share={share}
      urgent={share < 0.25}
      thickness={7}
      pulse={!deadline}
      className="absolute -inset-[5px] size-[calc(100%+10px)]"
    />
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

/** At a result, a stack of chips sliding from the pot in the middle to a winner's seat, then gone. */
function PotFlight({
  pos,
  size,
}: {
  pos: { left: number; top: number };
  size: { width: number; height: number };
}) {
  const reduced = !!useReducedMotionConfig();
  if (reduced) return null;
  const dx = ((50 - pos.left) / 100) * size.width;
  const dy = ((50 - pos.top) / 100) * size.height;
  return (
    <motion.span
      aria-hidden
      className="pointer-events-none absolute z-20 flex -translate-x-1/2 -translate-y-1/2"
      style={{ left: `${pos.left}%`, top: `${pos.top}%` }}
      initial={{ x: dx, y: dy, opacity: 0, scale: 0.8 }}
      animate={{
        x: [dx, dx, 0, 0],
        y: [dy, dy, 0, 0],
        opacity: [0, 1, 1, 0],
        scale: [0.8, 1, 1, 0.6],
      }}
      transition={{ duration: 0.9, times: [0, 0.15, 0.8, 1], ease: [0.4, 0, 0.2, 1] }}
    >
      {[0, 1, 2].map((i) => (
        <span
          key={i}
          className="-ml-1 size-3 rounded-full bg-status-resolved shadow ring-1 ring-foreground/50 first:ml-0"
        />
      ))}
    </motion.span>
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

/** A seat's hands side by side (a Jackblack split makes two), each with its badge on its last card. */
function Hands({ cards, fan = false }: { cards: NonNullable<SeatMarks["cards"]>; fan?: boolean }) {
  return (
    <span className="flex gap-2">
      {cards.hands.map((hand, i) => (
        <span
          key={i}
          // A split being played: the hand in play glows, the other dims (the classes match `splitHandLook`).
          className={cn(
            "relative transition-opacity",
            cards.playing !== undefined &&
              (i === cards.playing
                ? "rounded-md ring-2 ring-primary shadow-[0_0_14px_-2px_var(--color-primary)]"
                : "opacity-45"),
          )}
        >
          <CardRow
            cards={hand}
            size={cards.big ? "md" : "xs"}
            fan={fan && hand.length > 2 ? (cards.hands.flat().length > 8 ? "tight" : true) : false}
          />
          {cards.badges?.[i] && (
            <span className="absolute -bottom-3 -right-3 whitespace-nowrap rounded-full bg-felt-rim px-1 font-mono text-[10px] font-bold uppercase leading-snug text-foreground ring-1 ring-foreground/30">
              {cards.badges[i]}
            </span>
          )}
        </span>
      ))}
    </span>
  );
}

/** The bottom seat's cards on the felt above it, what they make under them. */
function CardsOnFelt({
  cards,
  pos,
}: {
  cards: NonNullable<SeatMarks["cards"]>;
  pos: { left: number; top: number };
}) {
  const reduced = !!useReducedMotionConfig();
  return (
    <motion.span
      className="pointer-events-none absolute z-10 flex flex-col items-center gap-1.5"
      // Bottom edge, with the totals hanging off it, just clear of the seat's picture and its turn ring.
      style={{ left: `${pos.left}%`, top: `${pos.top}%`, x: "-50%", y: "calc(-100% - 46px)" }}
      initial={reduced ? false : { opacity: 0, scale: 0.8 }}
      animate={{ opacity: 1, scale: 1 }}
      exit={{ opacity: 0, scale: reduced ? 1 : 0.8 }}
      transition={{ duration: reduced ? 0 : 0.2 }}
    >
      <Hands cards={cards} fan />
      {cards.label && <CardsLabel>{cards.label}</CardsLabel>}
    </motion.span>
  );
}

/** What a seat's cards make, under them. */
function CardsLabel({
  children,
  className,
}: {
  children: ReactNode;
  className?: string | undefined;
}) {
  return (
    <span
      className={cn(
        "inline-block max-w-24 truncate whitespace-nowrap rounded bg-felt-rim/80 px-1 font-mono text-[10px] font-bold uppercase leading-tight text-foreground",
        className,
      )}
    >
      {children}
    </span>
  );
}

/**
 * A chip at a seat: the points a player has in right now (Hold'em's street bet) or its pill (`SeatMarks.pill`:
 * Jackblack's "2x"), a chip dot and a short word. Keyed by its text where it's used, so a change pops it again.
 */
function SeatChip({ children }: { children: ReactNode }) {
  const reduced = !!useReducedMotionConfig();
  return (
    <motion.span
      className="flex items-center gap-1 whitespace-nowrap rounded-full border bg-felt-rim px-1.5 py-px font-mono text-[10px] font-bold tabular-nums text-foreground shadow-md sm:text-[11px]"
      initial={reduced ? false : { opacity: 0, scale: 0.6 }}
      animate={{ opacity: 1, scale: 1 }}
      transition={{ duration: reduced ? 0 : 0.2 }}
    >
      <span
        aria-hidden
        className="size-2 rounded-full bg-status-resolved ring-1 ring-foreground/40"
      />
      {children}
    </motion.span>
  );
}
