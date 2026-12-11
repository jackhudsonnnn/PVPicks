import type { ComponentType, ReactNode } from "react";
import type { Bet } from "@/features/bets/api";
import { secondsUntil } from "@/features/bets/cards";
import { useNow } from "@/lib/use-now";
import { type User, usePerson } from "@/features/people";
import { secondsLeft, ticketStatus } from "@/features/bets/ticket-model";
import {
  cardRules,
  gameOf,
  gamePlayers,
  type CardGame,
  type CardMode,
} from "@/features/bets/card-game";
import { useCardGame } from "@/features/bets/use-card-game";
import type { TicketProps } from "@/features/bets/components/mode-views";
import { TicketFrame } from "@/features/bets/components/ticket-frame";
import { TicketByline } from "@/features/bets/components/ticket-byline";
import { useActingInView } from "@/features/bets/components/card-game/use-acting-in-view";
import { useGameControls } from "@/features/bets/components/card-game/game-controls";
import {
  PlayArea,
  PlayNote,
  PlayRow,
  type People,
  Standings,
  Tile,
  finalLine,
  joinLine,
} from "@/features/bets/components/card-game/play-area";

type Status = ReturnType<typeof ticketStatus>;

/**
 * What a card game brings to the shared ticket (`CardGameTicket`): only what differs between games. Everything else
 * (the frame, who's in while the join window is open, the standings, the washed note, the join and final status lines,
 * the turn timer and the buttons) is the same for every card game.
 */
export interface CardGameParts<M extends CardMode> {
  mode: M;
  /** The subtitle's unit ("Round", "Hand") and where the game is: [now, of]. */
  progress: {
    unit: string;
    at: (game: GameOf<M> | undefined, players: number, status: Status) => [number, number];
  };
  /** The stake stat: the ante, the blinds. */
  stake: (bet: Bet, game: GameOf<M> | undefined) => { label: string; value: string };
  /** A preview's one-paragraph summary. */
  intro: string;
  /** The table region before the game is read. */
  idleTable: ReactNode;
  /** The table region: the shoe and the dealer's hand, the deck and the board. */
  Table: ComponentType<People & { game: GameOf<M>; bet: Bet }>;
  /** The people row while it's played: every seat. */
  Seats: ComponentType<People & { game: GameOf<M>; timeLeft: number | null }>;
  /** The people row between rounds or hands: how everyone did. */
  Results: ComponentType<People & { game: GameOf<M> }>;
  /** Who's acting (named in the status line and kept in view in the seats). */
  acting: (game: GameOf<M>) => string | undefined;
  /** The status line while it's played and between rounds or hands. */
  status: (game: GameOf<M>, at: { user: User; now: number; actingName: string }) => string;
}

type GameOf<M extends CardMode> = Extract<CardGame, { mode: M }>;

/** The people row for the phases every card game shares, and the mode's own while it's played. */
function PeopleRow<M extends CardMode>({
  parts,
  game,
  at,
  status,
  washReason,
  timeLeft,
  ...people
}: People & {
  parts: CardGameParts<M>;
  game: GameOf<M>;
  at: number;
  status: Status;
  washReason: string | undefined;
  timeLeft: number | null;
}) {
  // Keep whoever's acting in view.
  const row = useActingInView(`${at}-${parts.acting(game)}`);
  if (status === "washed") return <PlayNote>{washReason ?? "Washed"}</PlayNote>;
  if (game.phase === "waiting")
    return (
      <PlayRow label="Players">
        {gamePlayers(game).map((id) => (
          <Tile key={id} id={id} line="In" highlight={id === people.user.id} {...people} />
        ))}
      </PlayRow>
    );
  if (game.phase === "done") return <Standings totals={game.totals} {...people} />;
  if (game.phase === "results") return <parts.Results game={game} {...people} />;
  return (
    <div ref={row} className="h-full">
      <parts.Seats game={game} timeLeft={timeLeft} {...people} />
    </div>
  );
}

/**
 * A card game as a ticket. The felt keeps the same regions in every phase (owner decisions, 2026-11-23): the table
 * (the mode's), a row of people that scrolls sideways (who's in, every seat, the last round's or hand's results, the
 * standings), one status line, and your buttons (`useGameControls`, the same decision as the felt's). A raise amount
 * opens over the felt. Rules, the shuffle audit and every round are in Details.
 */
export function CardGameTicket<M extends CardMode>({
  parts,
  bet,
  table,
  user,
  expire,
  peopleKey,
  className,
  actions,
}: TicketProps & { parts: CardGameParts<M> }) {
  const people = { user, expire, peopleKey };
  const preview = !actions;
  const status = ticketStatus(bet);
  const live = !preview && (status === "active" || status === "pending");
  const query = useCardGame(bet, user, live, !preview);
  const now = useNow(live);
  const left = secondsLeft(bet, now);
  const game = gameOf(query.data, parts.mode);
  const players = game ? gamePlayers(game) : [];
  const rules = cardRules(bet);
  const [at, of] = parts.progress.at(game, players.length, status);
  const acting = game && parts.acting(game);
  const actingPerson = usePerson(acting ?? bet.proposerId, user, expire, peopleKey);
  const { node: controls, raise } = useGameControls({ bet, table, user, game, actions, left });

  const statusLine = () => {
    if (!game) return "";
    if (status === "washed") return "Washed: nothing was played.";
    if (game.phase === "waiting")
      return joinLine({
        left,
        joined: players.includes(user.id),
        full: players.length >= rules.maxPlayers,
        canJoin: bet.viewerCanJoin,
      });
    if (game.phase === "done") return finalLine(game.totals, user.id);
    return parts.status(game, { user, now, actingName: actingPerson?.name ?? "…" });
  };

  return (
    <TicketFrame
      bet={bet}
      table={table}
      preview={preview}
      now={now}
      clockLabel="Time left to join"
      subtitle={
        <span className="font-bold uppercase tracking-wider">{`${parts.progress.unit} ${at} / ${of}`}</span>
      }
      stats={[
        parts.stake(bet, game),
        // Who's in the game: the joined players, then the playing order.
        { label: "Participants", value: game ? players.length : bet.pickCount },
      ]}
      className={className}
    >
      <TicketByline bet={bet} table={table} {...people} preview={preview} />
      {preview ? (
        <p className="text-sm text-ticket-muted">{parts.intro}</p>
      ) : !game ? (
        <PlayArea
          table={parts.idleTable}
          people={
            <PlayNote>
              {query.isPending ? "Shuffling…" : "The game can't be shown right now."}
            </PlayNote>
          }
          status=""
        />
      ) : (
        <PlayArea
          table={<parts.Table game={game} bet={bet} {...people} />}
          people={
            <PeopleRow
              parts={parts}
              game={game}
              at={at}
              status={status}
              washReason={bet.washReason}
              timeLeft={
                game.phase === "play" && game.deadline
                  ? (secondsUntil(game.deadline, now) ?? 0) / rules.decisionSec
                  : null
              }
              {...people}
            />
          }
          status={statusLine()}
          controls={controls}
          takeover={raise}
        />
      )}
    </TicketFrame>
  );
}
