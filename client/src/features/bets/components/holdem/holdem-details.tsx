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
import { holdemRulesFromConfig, type HoldemGame } from "@/features/bets/holdem";
import { cardSettingsOf, useCardGameQuote, useProposalOptions } from "@/features/bets/modes";
import { gameOf, gamePlayers } from "@/features/bets/card-game";
import { useCardGame } from "@/features/bets/use-card-game";
import {
  CardGamePlayers,
  type CardGameDetailsProps,
} from "@/features/bets/components/card-game/card-game-details";
import { auditHoldem } from "@/features/bets/card-audit";

/** Hold'em's sections in the Details dialog, in place of the pick-mode facts and the picks list. */

type Props = CardGameDetailsProps;

/** The game at a glance, its fixed rules, and the shuffle audit. */
export function HoldemFacts({
  bet,
  table,
  user,
  expire,
  peopleKey,
  onNavigate,
}: Props & { onNavigate?: (() => void) | undefined }) {
  const rules = holdemRulesFromConfig(bet.config);
  const status = ticketStatus(bet);
  const game = gameOf(
    useCardGame(bet, user, status === "active" || status === "pending").data,
    "holdem",
  );
  const players = game ? gamePlayers(game).length : null;
  const big = bet.forFun ? 100 : bet.wagerCents;
  // Before the deal the server's setup says the stack; once dealt, the game does.
  const stackBigBlinds = cardSettingsOf(
    useProposalOptions(!game?.stackCents),
    "holdem",
  )?.stackBigBlinds;
  const stack =
    game?.stackCents ?? (stackBigBlinds === undefined ? undefined : big * stackBigBlinds);
  const quote = useCardGameQuote(
    "holdem",
    { wagerCents: bet.wagerCents, ...rules, ...(players === null ? {} : { players }) },
    !bet.forFun,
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
        <FactRow label="Blinds">
          {formatCents(Math.floor(big / 2))} / {formatCents(big)}
          {bet.forFun && " (4fun play chips)"}
        </FactRow>
        {stack !== undefined && (
          <FactRow label="Stack">
            {formatCents(stack)} ({Math.round(stack / big)} big blinds), fresh every hand
          </FactRow>
        )}
        <FactRow label="Players">
          {players === null
            ? `${rules.minPlayers}–${rules.maxPlayers}`
            : `${players} of ${rules.maxPlayers} (at least ${rules.minPlayers})`}
        </FactRow>
        {game?.hands !== undefined && <FactRow label="Hands">{game.hands}</FactRow>}
        {!bet.forFun && quote && (
          <FactRow label="Worst case each">
            {quote.fewestCents === quote.mostCents
              ? formatCents(quote.mostCents)
              : `${formatCents(quote.fewestCents)}–${formatCents(quote.mostCents)}`}{" "}
            pts
          </FactRow>
        )}
      </FactSection>

      <FactSection title="Rules">
        <FactRow label="Game">No-limit Texas hold'em</FactRow>
        <FactRow label="Hands">One each; the button moves one seat a hand</FactRow>
        <FactRow label="Stacks">
          Everyone starts every hand on the same stack; nobody busts out
        </FactRow>
        <FactRow label="Showdown">Everyone still in shows</FactRow>
        <FactRow label="Turn timer">{rules.decisionSec}s, then check if you can, else fold</FactRow>
        <FactRow label="Ties">Split; odd chips go one each to the winners at random</FactRow>
      </FactSection>

      {game && (game.shuffles?.length ?? 0) > 0 && (
        <ShuffleAudit
          unit="Hand"
          intro={
            game.phase === "done"
              ? "Every hand's deck, revealed now the game is over and checked here against the fingerprint shown from the deal and the cards dealt. Every hand is visible below, folded ones too."
              : "Each hand's deck is fixed at the deal and hidden. Its fingerprint is here now; once the game is over every deck is revealed so anyone can check it. That also reveals every hand, folded ones included."
          }
          // Once it's over, only the hands that were dealt (a game can end early).
          shuffles={(game.shuffles ?? []).filter(
            (s) => game.phase !== "done" || (game.history ?? []).some((h) => h.number === s.round),
          )}
          done={game.phase === "done"}
          check={() => auditHoldem(game)}
        />
      )}
    </>
  );
}

/** Each player's result, then each hand: who won the pots with what, and every hand once the game is over. */
/** Every hand played, in Details. */
function Hands({ game, name }: { game: HoldemGame; name: (id: string) => ReactNode }) {
  return (
    <>
      {(game.history ?? []).map((hand) => (
        <FactSection
          key={hand.number}
          title={`Hand ${hand.number}, ${hand.board.length ? `board ${hand.board.join(" ")}` : "no flop"}`}
        >
          {hand.pots.map((pot, i) => (
            <div key={i} className="py-1.5 text-sm">
              <span className="font-medium">{formatCents(pot.amount)}</span>{" "}
              <span className="text-muted-foreground">{i === 0 ? "pot" : "side pot"} to</span>{" "}
              {pot.winners.map((id, w) => (
                <span key={id}>
                  {w > 0 && " & "}
                  {name(id)}
                </span>
              ))}
              {pot.handName && <span className="text-muted-foreground"> with {pot.handName}</span>}
            </div>
          ))}
          {Object.entries(hand.holes ?? hand.shown).map(([id, cards]) => (
            <div key={id} className="flex items-center gap-2 py-1.5 text-sm">
              <span className="min-w-0 flex-1 break-words">
                {name(id)}
                <span className="block font-mono text-xs text-muted-foreground">
                  {cards.join(" ")}
                  {hand.handNames[id] && ` (${hand.handNames[id]})`}
                </span>
              </span>
              <Delta cents={hand.deltas[id] ?? 0} />
            </div>
          ))}
        </FactSection>
      ))}
    </>
  );
}

export function HoldemPlayers(props: CardGameDetailsProps) {
  return <CardGamePlayers {...props} mode="holdem" History={Hands} />;
}
