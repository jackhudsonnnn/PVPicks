import { formatCents } from "@/lib/money";
import { STATUSES, type Bet } from "@/features/bets";

/**
 * Seats around the felt. With more people than seats, the last seat becomes an "N others" spot. Ten fit the
 * stadium-shaped felt at phone and desktop sizes, so a full Hold'em game (nine) seats everyone.
 */
const SEAT_CAP = 10;

/**
 * Who sits at the felt: with a bet focused, the people in it (owner decision, 2026-11-24: who's in is public from the
 * start), so you sit only if you've joined; with none, everyone at the table. You take the bottom seat when you're
 * seated; the rest keep joining order (table order with no bet).
 */
export function arrangeSeats(
  memberIds: string[],
  me: string,
  focused: Bet | undefined,
  cap = SEAT_CAP,
) {
  const inBet = focused ? new Set(focused.participantIds) : null;
  const eligible = inBet
    ? focused!.participantIds.filter((id) => memberIds.includes(id))
    : memberIds;
  const others = eligible.filter((id) => id !== me);
  const all = eligible.includes(me) ? [me, ...others] : others;
  // `fromBet`: everyone seated (and on the rail) is in the focused ticket, not just at the table.
  const fromBet = inBet !== null;
  if (all.length <= cap) return { seated: all, rail: [] as string[], fromBet };
  return { seated: all.slice(0, cap - 1), rail: all.slice(cap - 1), fromBet };
}

/**
 * Seat centers on the stadium-shaped felt's edge (straight sides, round ends), as % of the felt box whose height is
 * `aspect` times its width. Seats are spread evenly by distance along the edge, not by angle, so they don't bunch at
 * the round ends of a long table. Seat 0 sits at the bottom center; the rest go clockwise from there (left, top, right).
 */
export function seatPosition(index: number, count: number, aspect = 1) {
  const w = 1;
  const h = aspect;
  const tall = h >= w;
  const r = (tall ? w : h) / 2;
  const straight = Math.abs(h - w);
  const perimeter = 2 * straight + 2 * Math.PI * r;
  let s = ((((index / count) % 1) + 1) % 1) * perimeter;
  const arc = (cx: number, cy: number, from: number, length: number) => {
    const t = from + length / r;
    return { x: cx + r * Math.cos(t), y: cy + r * Math.sin(t) };
  };
  // Clockwise on screen (y down) from the bottom center: angles grow from 90° (bottom) to 180° (left).
  const segments: { length: number; at: (d: number) => { x: number; y: number } }[] = tall
    ? [
        { length: (Math.PI * r) / 2, at: (d) => arc(r, h - r, Math.PI / 2, d) },
        { length: straight, at: (d) => ({ x: 0, y: h - r - d }) },
        { length: Math.PI * r, at: (d) => arc(r, r, Math.PI, d) },
        { length: straight, at: (d) => ({ x: w, y: r + d }) },
        { length: (Math.PI * r) / 2, at: (d) => arc(r, h - r, 0, d) },
      ]
    : [
        { length: straight / 2, at: (d) => ({ x: w / 2 - d, y: h }) },
        { length: Math.PI * r, at: (d) => arc(r, r, Math.PI / 2, d) },
        { length: straight, at: (d) => ({ x: r + d, y: 0 }) },
        { length: Math.PI * r, at: (d) => arc(w - r, r, -Math.PI / 2, d) },
        { length: straight / 2, at: (d) => ({ x: w - r - d, y: h }) },
      ];
  for (const segment of segments) {
    if (s <= segment.length || segment === segments.at(-1)) {
      const { x, y } = segment.at(Math.min(s, segment.length));
      return { left: (x / w) * 100, top: (y / h) * 100 };
    }
    s -= segment.length;
  }
  return { left: 50, top: 100 };
}

export type SeatTone = "pick" | "pass" | "win" | "loss" | "washed";

/**
 * The chip under a seat for the focused bet. While Active only your own pick is known, so others show nothing.
 */
export function seatStatus(
  bet: Bet | undefined,
  userId: string,
  me: string,
): { label: string; tone: SeatTone } | null {
  if (!bet) return null;
  if (isCardGame(bet.modeId)) return cardGameSeat(bet, userId);
  if (bet.status === "ACTIVE") {
    // Your own pick; everyone else is just "In" (their side stays private until lock).
    if (userId === me && bet.myParticipation === "picked")
      return { label: bet.myPick!, tone: "pick" };
    if (userId === me && bet.myParticipation === "no_guess")
      return { label: "No guess", tone: "pass" };
    return bet.participantIds.includes(userId) ? { label: "In", tone: "pass" } : null;
  }
  const pick = bet.picks?.find((p) => p.userId === userId);
  if (!pick) return null;
  if (bet.status === "PENDING") return { label: pick.choice, tone: "pick" };
  if (bet.status === "WASHED") return { label: STATUSES.WASHED.label, tone: "washed" };
  if (bet.forFun)
    return pick.choice === bet.winningChoice
      ? { label: "Won", tone: "win" }
      : { label: "Lost", tone: "loss" };
  const delta = bet.deltasCents?.[userId] ?? 0;
  return delta >= 0
    ? { label: `Won ${formatCents(delta, true)}`, tone: "win" }
    : { label: `Lost ${formatCents(-delta)}`, tone: "loss" };
}

/** The card games (Jackblack, Hold'em) are played on their tickets, never picked. */
const isCardGame = (modeId: Bet["modeId"]) => modeId === "jackblack" || modeId === "holdem";

/**
 * The card games have no picks: their players are the bet's participants. (The felt shows the live game's chips from
 * the game itself; this is the fallback.)
 */
function cardGameSeat(bet: Bet, userId: string): { label: string; tone: SeatTone } | null {
  const playing = bet.participantIds.includes(userId);
  if (!playing) return null;
  if (bet.status === "ACTIVE") return { label: "In", tone: "pick" };
  if (bet.status === "PENDING") return { label: "Playing", tone: "pick" };
  if (bet.status === "WASHED") return { label: STATUSES.WASHED.label, tone: "washed" };
  const delta = bet.deltasCents?.[userId] ?? 0;
  if (bet.forFun || delta === 0) return { label: "Even", tone: "pass" };
  return delta > 0
    ? { label: `Up ${formatCents(delta, true)}`, tone: "win" }
    : { label: `Down ${formatCents(-delta)}`, tone: "loss" };
}

/**
 * How long a finished bet stays on the felt after its result, so everyone sees how it ended (a card game longer, for
 * its last hand and "Run it back").
 */
const FINISHED_MS = 8_000;
const FINISHED_HAND_MS = 20_000;

/** When a finished bet leaves the felt, or null for a bet that's still open. */
export function leavesFeltAt(bet: Bet): number | null {
  if (bet.status === "ACTIVE" || bet.status === "PENDING" || !bet.closedAt) return null;
  return Date.parse(bet.closedAt) + (isCardGame(bet.modeId) ? FINISHED_HAND_MS : FINISHED_MS);
}

/**
 * The bets on the felt, newest first: the open ones, any that finished a moment ago (their result beat), and `keepId`
 * when it's finished but you're still looking at it.
 */
export function openBets(bets: Bet[], now = Date.now(), keepId?: string) {
  return bets
    .filter((bet) => {
      const leaves = leavesFeltAt(bet);
      return bet.status === "ACTIVE" || bet.status === "PENDING" || bet.id === keepId
        ? true
        : leaves !== null && now < leaves;
    })
    .sort((a, b) => b.createdAt.localeCompare(a.createdAt));
}
