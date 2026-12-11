import type { ReactNode } from "react";
import { Link } from "@tanstack/react-router";
import { formatCents } from "@/lib/money";
import {
  Delta,
  FactRow,
  FactSection,
  ShuffleAudit,
} from "@/features/bets/components/details-parts";
import { PersonName } from "@/features/people";
import { ticketStatus } from "@/features/bets/ticket-model";
import { rulesFromConfig, type JackblackGame } from "@/features/bets/jackblack";
import { useCardGameQuote } from "@/features/bets/modes";
import { RESULT } from "@/features/bets/jackblack-game";
import { gameOf, gamePlayers } from "@/features/bets/card-game";
import { useCardGame } from "@/features/bets/use-card-game";
import {
  CardGamePlayers,
  type CardGameDetailsProps,
} from "@/features/bets/components/card-game/card-game-details";
import { auditGame } from "@/features/bets/card-audit";

/** Jackblack's sections in the Details dialog, in place of the pick-mode facts and the picks list. */

type Props = CardGameDetailsProps;

/** The game at a glance and its rules. */
export function JackblackFacts({
  bet,
  table,
  user,
  expire,
  peopleKey,
  onNavigate,
}: Props & { onNavigate?: (() => void) | undefined }) {
  const rules = rulesFromConfig(bet.config);
  const status = ticketStatus(bet);
  const game = gameOf(
    useCardGame(bet, user, status === "active" || status === "pending").data,
    "jackblack",
  );
  const players = game ? gamePlayers(game).length : null;
  const dealt = players !== null && players >= 2;
  const quote = useCardGameQuote(
    "jackblack",
    { wagerCents: bet.wagerCents, ...rules, ...(dealt ? { players } : {}) },
    !bet.forFun && dealt,
  ).data;
  return (
    <>
      <FactSection title="Game">
        <FactRow label="Table">
          {onNavigate ? (
            <Link
              to="/tables/$tableId"
              params={{ tableId: table.id }}
              search={{ bet: bet.id }}
              onClick={onNavigate}
              className="text-primary underline underline-offset-2"
            >
              {table.emoji} {table.name}
            </Link>
          ) : (
            <>
              {table.emoji} {table.name}
            </>
          )}
        </FactRow>
        <FactRow label="Proposed by">
          <PersonName id={bet.proposerId} user={user} expire={expire} queryKey={peopleKey} />
        </FactRow>
        <FactRow label="Ante">
          {formatCents(bet.wagerCents)} pts a hand{bet.forFun && " (4fun, no points)"}
        </FactRow>
        <FactRow label="Players">
          {players === null
            ? `${rules.minPlayers}–${rules.maxPlayers}`
            : `${players} of ${rules.maxPlayers} (at least ${rules.minPlayers})`}
        </FactRow>
        {game?.rounds !== undefined && <FactRow label="Rounds">{game.rounds}</FactRow>}
        {!bet.forFun && dealt && quote && (
          <FactRow label="Worst case each">{formatCents(quote.mostCents)} pts</FactRow>
        )}
      </FactSection>

      <FactSection title="Rules">
        <FactRow label="Dealing">Everyone deals once, random order</FactRow>
        <FactRow label="Shoe">Fresh every round, 1–8 decks at random, hidden</FactRow>
        <FactRow label="A natural wins">{rules.blackjackPays}</FactRow>
        <FactRow label="Dealer">Draws to 17, stands on soft 17</FactRow>
        <FactRow label="Double down">
          {rules.doubling ? "Any two cards, after splits too" : "Off"}
        </FactRow>
        <FactRow label="Splits">
          {rules.splitting ? "Once a round; aces get one card each" : "Off"}
        </FactRow>
        <FactRow label="Decision timer">{rules.decisionSec}s, then you stand</FactRow>
      </FactSection>

      {game && (game.shuffles?.length ?? 0) > 0 && (
        <ShuffleAudit
          unit="Round"
          intro={
            game.phase === "done"
              ? "Each round's hidden shoe, revealed now that the game is over and checked here against the fingerprint shown from the deal and the cards dealt."
              : "Each round's shoe is fixed at the deal and hidden. Its fingerprint is here now; the deck count and seed are revealed once the game is over, so anyone can check them."
          }
          shuffles={game.shuffles ?? []}
          done={game.phase === "done"}
          check={() => auditGame(game)}
        />
      )}
    </>
  );
}

/** Each round: who dealt, their hand, and every seat's result; then each player's total. */
/** Every round played, in Details. */
function Rounds({ game, name }: { game: JackblackGame; name: (id: string) => ReactNode }) {
  return (
    <>
      {(game.history ?? []).map((round) => (
        <FactSection key={round.number} title={`Round ${round.number}`}>
          <div className="flex items-center gap-2 py-1.5 text-sm">
            <span className="min-w-0 flex-1 break-words">
              {name(round.dealerId)}
              <span className="block text-xs text-muted-foreground">
                Dealer, {round.dealerTotal > 21 ? "bust" : round.dealerTotal}
              </span>
            </span>
            <Delta cents={round.dealerDeltaCents} />
          </div>
          {round.seats.map((seat) => (
            <div key={seat.userId} className="flex items-center gap-2 py-1.5 text-sm">
              <span className="min-w-0 flex-1 break-words">
                {name(seat.userId)}
                <span className="block text-xs text-muted-foreground">
                  {seat.hands
                    .map(
                      (h) => `${h.result ? RESULT[h.result] : h.total}${h.doubled ? " (2×)" : ""}`,
                    )
                    .join(", ")}
                </span>
              </span>
              <Delta cents={seat.deltaCents ?? 0} />
            </div>
          ))}
        </FactSection>
      ))}
    </>
  );
}

export function JackblackPlayers(props: CardGameDetailsProps) {
  return <CardGamePlayers {...props} mode="jackblack" History={Rounds} />;
}
