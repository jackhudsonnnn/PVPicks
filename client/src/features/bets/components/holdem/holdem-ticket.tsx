import { secondsUntil, signed } from "@/features/bets/cards";
import { formatCents } from "@/lib/money";
import { cn } from "@/lib/utils";
import { PersonAvatar } from "@/features/people";
import { STREET_LABEL, positionOf, type HoldemGame } from "@/features/bets/holdem";
import type { TicketProps } from "@/features/bets/components/mode-views";
import {
  CardGameTicket,
  type CardGameParts,
} from "@/features/bets/components/card-game/card-game-ticket";
import {
  PlayRow,
  type People,
  PlayerName,
  TimerRing,
} from "@/features/bets/components/card-game/play-area";
import { DealtCard, Deck, PlayingCard } from "@/features/bets/components/widgets/playing-cards";

/** The deck and the five board cards: face down before the flop, then three, four and five turned over. */
function Board({ board }: { board: string[] }) {
  return (
    <div
      className="flex items-center gap-1.5"
      aria-label={`Board: ${board.join(" ") || "no cards yet"}`}
    >
      <Deck />
      <span className="w-0.5" />
      {Array.from({ length: 5 }, (_, i) =>
        board[i] ? (
          <DealtCard key={`${i}-${board[i]}`} code={board[i]} size="lg" />
        ) : (
          <PlayingCard key={i} code="??" size="lg" />
        ),
      )}
    </div>
  );
}

/**
 * Someone at the hand: position, stack, and whether they're to act, folded, all in or betting. Your own tile carries
 * your cards beside you (owner decision, 2026-12-09), so they're never scrolled out of view apart from you.
 */
function SeatTile({
  game,
  seat,
  timeLeft,
  mine,
  ...people
}: People & {
  game: HoldemGame;
  seat: NonNullable<HoldemGame["seats"]>[number];
  /** The share of the turn timer left, for whoever's to act. */
  timeLeft: number | null;
  /** Your hole cards and what they make, on your own tile. */
  mine?: NonNullable<HoldemGame["me"]> | undefined;
}) {
  const turn = game.toActId === seat.userId;
  const position = positionOf(game, seat.userId);
  return (
    <li
      data-to-act={turn || undefined}
      className={cn(
        "flex shrink-0 snap-start items-center gap-2 rounded-lg border border-border bg-muted p-1.5 text-center",
        turn && "border-primary/70 bg-primary/10",
        seat.folded && "opacity-50",
      )}
    >
      {mine && (
        <span className="flex flex-col items-center justify-center gap-1 pl-0.5">
          <span className="flex -space-x-2">
            {mine.hole.map((c, i) => (
              <DealtCard
                key={`${game.hand}-${i}-${c}`}
                code={c}
                size="xl"
                from={{ x: -40, y: -60 }}
              />
            ))}
          </span>
          <span className="max-w-[6rem] truncate font-mono text-[10px] font-bold uppercase text-muted-foreground">
            {mine.handName ?? "Your hand"}
          </span>
        </span>
      )}
      <span className="flex w-[5.25rem] flex-col items-center justify-center gap-0.5">
        <span className="relative">
          {turn && timeLeft !== null ? (
            <TimerRing fraction={timeLeft}>
              <PersonAvatar
                id={seat.userId}
                size="sm"
                user={people.user}
                expire={people.expire}
                queryKey={people.peopleKey}
              />
            </TimerRing>
          ) : (
            <span className="inline-flex p-1">
              <PersonAvatar
                id={seat.userId}
                size="sm"
                user={people.user}
                expire={people.expire}
                queryKey={people.peopleKey}
              />
            </span>
          )}
          {position && (
            <span className="absolute -bottom-1 left-1/2 -translate-x-1/2 whitespace-nowrap rounded bg-foreground px-1 font-mono text-[10px] font-black text-background">
              {position}
            </span>
          )}
        </span>
        <span className="mt-1 w-full truncate text-[11px] font-semibold text-foreground">
          <PlayerName id={seat.userId} {...people} />
        </span>
        <span className="font-mono text-[10px] font-bold text-foreground/80">
          {formatCents(game.stacks?.[seat.userId] ?? 0)}
        </span>
        <span
          className={cn(
            "w-full truncate font-mono text-[10px] font-bold uppercase",
            turn ? "animate-pulse text-primary" : "text-muted-foreground",
          )}
        >
          {turn
            ? "To act"
            : seat.folded
              ? "Folded"
              : seat.allIn
                ? "All in"
                : seat.committed > 0
                  ? `Bet ${formatCents(seat.committed)}`
                  : " "}
        </span>
      </span>
    </li>
  );
}

/** In a hand, every seat in table order, your cards on your own. */
function Seats({
  game,
  timeLeft,
  ...people
}: People & { game: HoldemGame; timeLeft: number | null }) {
  return (
    <PlayRow label="Seats">
      {(game.seats ?? []).map((seat) => (
        <SeatTile
          key={seat.userId}
          game={game}
          seat={seat}
          timeLeft={timeLeft}
          mine={seat.userId === people.user.id ? game.me : undefined}
          {...people}
        />
      ))}
    </PlayRow>
  );
}

/** Between hands: everyone's result and the hands shown at a showdown. */
function Results({ game, ...people }: People & { game: HoldemGame }) {
  const hand = game.history?.at(-1);
  if (!hand) return null;
  const winners = new Set(hand.pots.flatMap((pot) => pot.winners));
  return (
    <PlayRow label="Hand results">
      {Object.entries(hand.deltas).map(([id, delta]) => (
        <li
          key={id}
          className={cn(
            "flex w-28 shrink-0 snap-start flex-col items-center justify-center gap-1 rounded-lg border border-border bg-muted p-1.5 text-center",
            winners.has(id) && "border-primary/70 bg-primary/10",
          )}
        >
          <span className="w-full truncate text-[11px] font-semibold text-foreground">
            <PlayerName id={id} {...people} />
          </span>
          {hand.shown[id] ? (
            <span className="flex -space-x-2">
              {hand.shown[id].map((c) => (
                <PlayingCard key={c} code={c} size="sm" />
              ))}
            </span>
          ) : (
            <span className="h-8" />
          )}
          <span className="w-full truncate text-[10px] text-muted-foreground">
            {hand.handNames[id] ?? (winners.has(id) ? "Everyone folded" : " ")}
          </span>
          <span
            className={cn(
              "font-mono text-[10px] font-bold",
              delta > 0 ? "text-win" : delta < 0 ? "text-loss" : "text-muted-foreground",
            )}
          >
            {delta === 0 ? "±0" : signed(delta)}
          </span>
        </li>
      ))}
    </PlayRow>
  );
}

/** What's happening while it's played, and between hands, in one line. */
function statusLine(
  game: HoldemGame,
  { user, now, actingName }: { user: People["user"]; now: number; actingName: string },
) {
  const left = secondsUntil(game.deadline, now);
  const timer = left !== null ? `, ${left}s left` : "";
  if (game.phase === "results")
    return `Hand ${game.hand} done.${left !== null ? ` Next deal in ${left}s.` : ""}`;
  const street = game.street ? STREET_LABEL[game.street] : "";
  if (game.toActId === user.id) return `${street}, your move${timer}`;
  return `${street}, ${actingName} to act${timer}`;
}

/** The deck, the board and the pot: this hand's, or the last hand's between hands. */
function TableRegion({ game }: { game: HoldemGame }) {
  const last = game.phase === "results" ? game.history?.at(-1) : undefined;
  const board = game.phase === "play" ? (game.board ?? []) : (last?.board ?? []);
  const pot =
    game.phase === "play"
      ? (game.pot ?? 0)
      : last
        ? last.pots.reduce((sum, p) => sum + p.amount, 0)
        : null;
  return (
    <div className="flex w-full items-center justify-between gap-2">
      <Board board={board} />
      {pot !== null && (
        <p className="shrink-0 text-right font-mono text-[10px] font-bold uppercase tracking-wider text-foreground/80">
          Pot
          <span className="block text-base text-primary">{formatCents(pot)}</span>
        </p>
      )}
    </div>
  );
}

const HOLDEM: CardGameParts<"holdem"> = {
  mode: "holdem",
  progress: {
    unit: "Hand",
    at: (game, players, status) => {
      const hands = game?.hands ?? Math.max(1, players);
      if (!game || game.phase === "waiting" || status === "washed") return [0, hands];
      return [game.phase === "done" ? (game.history?.length ?? hands) : (game.hand ?? 0), hands];
    },
  },
  stake: (bet, game) => {
    const bigBlind = game?.bigBlindCents ?? bet.wagerCents;
    return {
      label: "Blinds",
      value: bet.forFun
        ? "4fun"
        : `${formatCents(Math.floor(bigBlind / 2))}/${formatCents(bigBlind)}`,
    };
  },
  intro:
    "No-limit Texas hold'em: the button moving round, everyone on a fresh 10-big-blind stack every hand. You only see your own cards until a showdown, where everyone still in shows.",
  idleTable: <Board board={[]} />,
  Table: TableRegion,
  Seats,
  Results,
  acting: (game) => game.toActId,
  status: statusLine,
};

/**
 * A Hold'em bet as a ticket (`CardGameTicket`): the deck, board and pot; every seat, your cards on your own; the
 * hand's results; and your buttons (join or leave, fold / check or call / raise, pre-moves), the raise amount over
 * the felt.
 */
export function HoldemTicket(props: TicketProps) {
  return <CardGameTicket {...props} parts={HOLDEM} />;
}
