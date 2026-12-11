import type { ComponentType, ReactNode } from "react";
import { Delta, FactSection, PlayerAvatar } from "@/features/bets/components/details-parts";
import type { Bet } from "@/features/bets/api";
import type { TableRef } from "@/features/tables";
import { type User, PersonName } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import { gameOf, gamePlayers, type CardGame, type CardMode } from "@/features/bets/card-game";
import { useCardGame } from "@/features/bets/use-card-game";

export interface CardGameDetailsProps {
  bet: Bet;
  table: TableRef;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
}

type GameOf<M extends CardMode> = Extract<CardGame, { mode: M }>;

/**
 * A card game's people in the Details dialog: everyone who joined with their result so far, then the mode's own
 * history (`History`: every round or hand, with a name for each player).
 */
export function CardGamePlayers<M extends CardMode>({
  mode,
  History,
  bet,
  table,
  user,
  expire,
  peopleKey,
}: CardGameDetailsProps & {
  mode: M;
  History: ComponentType<{ game: GameOf<M>; name: (id: string) => ReactNode }>;
}) {
  const status = ticketStatus(bet);
  const game = gameOf(
    useCardGame(bet, user, status === "active" || status === "pending").data,
    mode,
  );
  const players = game ? gamePlayers(game) : [];
  const name = (id: string) => (
    <PersonName id={id} user={user} expire={expire} queryKey={peopleKey} />
  );
  return (
    <>
      <FactSection title={`${players.length} Joined`}>
        {players.length === 0 ? (
          <p className="py-1.5 text-sm text-muted-foreground">Nobody has joined yet.</p>
        ) : (
          players.map((id) => (
            <div key={id} className="flex items-center gap-2 py-1.5 text-sm">
              <PlayerAvatar
                id={id}
                table={table}
                user={user}
                expire={expire}
                peopleKey={peopleKey}
              />
              <span className="min-w-0 flex-1 break-words">{name(id)}</span>
              {game?.totals?.[id] !== undefined && <Delta cents={game.totals[id]} />}
            </div>
          ))
        )}
      </FactSection>
      {game && <History game={game} name={name} />}
    </>
  );
}
