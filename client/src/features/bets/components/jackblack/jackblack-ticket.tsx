import { secondsUntil, signed } from "@/features/bets/cards";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { PersonAvatar, usePerson } from "@/features/people";
import type { Bet } from "@/features/bets/api";
import {
  deciding,
  mySeat,
  stillToPlay,
  type JackblackGame,
  type JackblackSeat,
} from "@/features/bets/jackblack";
import { RESULT, handLabel } from "@/features/bets/jackblack-game";
import type { TicketProps } from "@/features/bets/components/mode-views";
import {
  CardGameTicket,
  type CardGameParts,
} from "@/features/bets/components/card-game/card-game-ticket";
import {
  PlayRow,
  type People,
  PlayerName,
  Tile,
  TimerRing,
} from "@/features/bets/components/card-game/play-area";
import { DealtCard, Deck, PlayingCard } from "@/features/bets/components/widgets/playing-cards";

/** Cards in the ticket come out of the shoe at the felt's top left. */
const SHOE_FROM_DEALER = { x: -64, y: 0 };
const SHOE_FROM_SEAT = { x: -48, y: -110 };
/** Seconds between cards in the opening deal. */
const DEAL_GAP = 0.14;

/** One seat in a live round: name, whether it's their turn, waiting for it or done, and their hands. */
function Spot({
  seat,
  turn,
  order,
  seats,
  timeLeft,
  ...people
}: People & {
  seat: JackblackSeat;
  /** It's this seat's turn. */
  turn: boolean;
  order: number;
  seats: number;
  /** The share of the decision timer left, on this seat's turn. */
  timeLeft: number | null;
}) {
  const { user, expire, peopleKey } = people;
  const thinking = turn;
  const waiting = !turn && stillToPlay(seat);
  return (
    <li
      data-to-act={turn || undefined}
      className={cn(
        "flex min-w-[10rem] shrink-0 snap-start flex-col gap-1 rounded-lg border border-border bg-muted p-2",
        turn && "border-primary/70 bg-primary/10",
      )}
    >
      <div className="flex items-center gap-1.5 text-[11px]">
        {thinking && timeLeft !== null ? (
          <TimerRing fraction={timeLeft}>
            <PersonAvatar
              id={seat.userId}
              size="xs"
              user={user}
              expire={expire}
              queryKey={peopleKey}
            />
          </TimerRing>
        ) : (
          <PersonAvatar
            id={seat.userId}
            size="xs"
            user={user}
            expire={expire}
            queryKey={peopleKey}
          />
        )}
        <span className="min-w-0 flex-1 truncate font-semibold text-foreground">
          <PlayerName id={seat.userId} {...people} />
        </span>
        <span
          className={cn(
            "font-mono text-[10px] font-bold uppercase",
            thinking
              ? "animate-pulse text-primary"
              : waiting
                ? "text-muted-foreground"
                : "text-muted-foreground",
          )}
        >
          {thinking
            ? seat.userId === user.id
              ? "Your turn"
              : "Playing"
            : waiting
              ? "Waiting"
              : "Done"}
        </span>
      </div>
      <div className="flex flex-1 items-center gap-1.5">
        {seat.hands.map((h, i) => (
          <div
            key={i}
            className={cn("shrink-0 space-y-1 rounded-md p-1", h.current && "ring-2 ring-primary")}
          >
            <div className="flex -space-x-2">
              {h.cards.map((code, c) => (
                <DealtCard
                  key={`${c}-${code}`}
                  code={code}
                  size="lg"
                  from={SHOE_FROM_SEAT}
                  delay={
                    h.cards.length <= 2 && seat.hands.length === 1
                      ? (c * (seats + 1) + order) * DEAL_GAP
                      : 0
                  }
                />
              ))}
            </div>
            <p className="font-mono text-[10px] font-bold text-foreground/80">
              {handLabel(h, seat.hands.length > 1)}
              {h.doubled && " 2×"}
            </p>
          </div>
        ))}
      </div>
    </li>
  );
}

/** In a round, every seat with its cards (public, like a real table; only choices stay hidden until everyone has chosen). */
function Seats({
  game,
  timeLeft,
  ...people
}: People & { game: JackblackGame; timeLeft: number | null }) {
  const seats = game.seats ?? [];
  return (
    <PlayRow label="Seats">
      {seats.map((seat, order) => (
        <Spot
          key={`${game.round}-${seat.userId}`}
          seat={seat}
          turn={game.phase === "play" && game.turnId === seat.userId}
          order={order}
          seats={seats.length}
          timeLeft={timeLeft}
          {...people}
        />
      ))}
    </PlayRow>
  );
}

/** Between rounds: how the dealer and every seat did. */
function Results({ game, ...people }: People & { game: JackblackGame }) {
  const round = game.history?.at(-1);
  if (!round) return null;
  const rows = [
    { id: round.dealerId, cents: round.dealerDeltaCents, label: "Dealer" },
    ...round.seats.map((seat) => ({
      id: seat.userId,
      cents: seat.deltaCents ?? 0,
      label: seat.hands.map((h) => (h.result ? RESULT[h.result] : String(h.total))).join("/"),
    })),
  ];
  return (
    <PlayRow label="Round results">
      {rows.map((row) => (
        <Tile
          key={row.id}
          id={row.id}
          line={`${row.label} ${row.cents === 0 ? "±0" : signed(row.cents)}`}
          tone={row.cents > 0 ? "win" : row.cents < 0 ? "loss" : "muted"}
          highlight={row.id === people.user.id}
          {...people}
        />
      ))}
    </PlayRow>
  );
}

/** The table region: the shoe, then the dealer's hand (or where it will be dealt). */
function TableRegion({
  game,
  bet,
  user,
  expire,
  peopleKey,
}: People & { game: JackblackGame; bet: Bet }) {
  const revealed = !!game.dealer && game.dealer[1] !== undefined && game.dealer[1] !== "??";
  const dealerId = game.phase === "results" ? game.history?.at(-1)?.dealerId : game.dealerId;
  const dealer = usePerson(dealerId ?? bet.proposerId, user, expire, peopleKey);
  const dealerName = dealerId === user.id ? "You" : (dealer?.name ?? "…");
  const round = game.phase === "results" ? game.history?.at(-1) : undefined;
  const live = game.phase === "play" || game.phase === "dealer";
  const cards = round ? round.dealer : live ? (game.dealer ?? []) : [];
  const seats = game.seats?.length ?? 0;
  const total = round ? round.dealerTotal : game.dealerTotal;
  return (
    <div className="flex w-full items-center gap-3">
      <Deck label="Shoe" />
      <div className="min-w-0 flex-1">
        <div className="flex -space-x-3">
          {cards.length > 0
            ? cards.map((code, c) => (
                <DealtCard
                  key={`${game.round}-${c}-${code}`}
                  code={code}
                  size="xl"
                  // Face down, cards slide from the shoe in deal order; turned over, the hole card flips.
                  from={round || (revealed && c === 1) ? undefined : SHOE_FROM_DEALER}
                  delay={!revealed && !round ? (c * (seats + 1) + seats) * DEAL_GAP : 0}
                />
              ))
            : [0, 1].map((i) => <PlayingCard key={i} code="??" size="xl" />)}
        </div>
        <p className="mt-1 truncate font-mono text-[10px] font-bold uppercase tracking-wider text-foreground/80">
          {round || live
            ? `Dealer ${dealerName}${total !== undefined ? ` (${total > 21 ? "bust" : total})` : ""}`
            : game.phase === "done"
              ? "Game over"
              : "Dealer drawn at the deal"}
        </p>
      </div>
    </div>
  );
}

/** What's happening while it's played, and between rounds, in one line. */
function statusLine(
  game: JackblackGame,
  { user, now, actingName }: { user: People["user"]; now: number; actingName: string },
) {
  const left = secondsUntil(game.deadline, now);
  const timer = left !== null ? `, ${left}s left` : "";
  if (game.phase === "results") {
    const last = game.round !== undefined && game.round === game.rounds;
    const after = left !== null ? ` ${last ? "Final standings" : "Next deal"} in ${left}s.` : "";
    return `${last ? "Last round" : `Round ${game.round}`} done.${after}`;
  }
  const dealing = game.dealerId === user.id;
  if (game.phase === "dealer")
    return dealing ? `Your turn to deal${timer}.` : "The dealer's playing their hand…";
  if (deciding(game, user.id)) return `Your move${timer}.`;
  const mine = mySeat(game, user.id);
  const next = mine && stillToPlay(mine) ? " You're up after." : "";
  if (dealing) return `You're dealing. ${actingName}'s turn${timer}.`;
  return `${actingName}'s turn${timer}.${next}`;
}

const JACKBLACK: CardGameParts<"jackblack"> = {
  mode: "jackblack",
  // Rounds: everyone deals once (counted from who's in until the deal).
  progress: {
    unit: "Round",
    at: (game, players, status) => {
      const rounds = game?.rounds ?? Math.max(1, players);
      if (!game || game.phase === "waiting" || status === "washed") return [0, rounds];
      return [game.phase === "done" ? rounds : (game.round ?? 0), rounds];
    },
  },
  stake: (bet) => ({ label: "Ante", value: bet.forFun ? "4fun" : formatCents(bet.wagerCents) }),
  intro:
    "Everyone who joins deals once, in a random order, and banks that round against the rest. Players act in turn from the dealer's left, as at a card table.",
  idleTable: <Deck label="Shoe" />,
  Table: TableRegion,
  Seats,
  Results,
  acting: (game) => game.turnId,
  status: statusLine,
};

/**
 * A Jackblack bet as a ticket (`CardGameTicket`): the shoe and the dealer's hand; every seat's cards; the round's
 * results; and your buttons (join or leave, hit / stand / double / split, the dealer's button).
 */
export function JackblackTicket(props: TicketProps) {
  return <CardGameTicket {...props} parts={JACKBLACK} />;
}
