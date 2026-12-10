/**
 * The focused bet in the middle of the table's felt: its hero (mode, wager, question), a sports bet's scoreboard and its mode's
 * stage under it (`MODE_VIEWS`), the one live thing about it right now. Picking and calling happen on its ticket,
 * opened from under the felt; a card game is also played from the felt's bottom row (`useFeltGameControls`). The
 * server's projection decides everything shown; nothing here re-derives a rule.
 */
import { formatCents } from "@/lib/money";
import type { Bet } from "@/features/bets/api";
import { MODES, isCardGame } from "@/features/bets/modes";
import { useBetGame } from "@/features/bets/live-stats";
import { tickerStatus } from "@/features/sports";
import type { User } from "@/features/people";
import { MODE_VIEWS } from "./mode-views";
import { BetHero } from "./widgets/bet-hero";
import { Scoreboard } from "./widgets/scoreboard";

/**
 * The middle of the felt. Spacing is the stack's (`gap-2`, `sm:gap-3`): the hero and the stage bring no outer margins
 * (owner decision, 2026-12-09).
 */
export function FeltCenter({
  bet,
  user,
  expire,
  peopleKey,
  roomy = false,
  onPick,
}: {
  bet: Bet;
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
  /** A big phone's felt: the hero and the stage a size up (`sm` already is). */
  roomy?: boolean;
  /** While you can pick a side of a pick bet: opens its ticket with that side's confirmation. */
  onPick?: ((choice: string) => void) | undefined;
}) {
  const mode = MODES.find((m) => m.id === bet.modeId)!;
  const { Stage } = MODE_VIEWS[bet.modeId];
  const game = useBetGame(bet, user);
  return (
    <div className="flex w-full flex-col items-center gap-2 text-center sm:gap-3">
      <BetHero
        icon={mode.icon}
        mode={mode.name}
        wager={bet.forFun ? "4fun" : `${formatCents(bet.wagerCents)} pts`}
        // A card game's question is its name; its stage says the rest.
        question={isCardGame(bet.modeId) ? undefined : bet.question}
        large={roomy}
      />
      {game && (
        <Scoreboard
          away={game.away}
          home={game.home}
          status={tickerStatus(game)}
          live={game.status === "LIVE"}
        />
      )}
      <Stage
        bet={bet}
        user={user}
        expire={expire}
        peopleKey={peopleKey}
        roomy={roomy}
        onPick={onPick}
      />
    </div>
  );
}
