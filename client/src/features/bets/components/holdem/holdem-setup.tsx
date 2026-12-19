import { formatCents } from "@/lib/money";
import type { HoldemRules } from "@/features/bets/holdem";
import type { CardGameSettings, Quote } from "@/features/bets/api";
import { Field, RangeSlider, Section, Stepper } from "@/features/bets/components/form-parts";

/**
 * Hold'em's setup, laid out like every proposal's Game and Setup sections. The big blind and the join window are
 * the sheet's shared wager slider and window tabs, under these; how the mode works is in its info view
 * (`ModeInfo`).
 */
export function HoldemSetup({
  rules,
  settings,
  onChange,
}: {
  rules: HoldemRules;
  settings: CardGameSettings;
  onChange: (rules: HoldemRules) => void;
}) {
  return (
    <>
      <Section label="Setup" need={["rules"]}>
        <Field label="Players" hint={`${settings.players.min}–${settings.players.max}`}>
          <RangeSlider
            low={rules.minPlayers}
            high={rules.maxPlayers}
            min={settings.players.min}
            max={settings.players.max}
            label="Players"
            unit="players"
            onChange={(minPlayers, maxPlayers) => onChange({ ...rules, minPlayers, maxPlayers })}
          />
        </Field>
        <Field
          label="Decision timer"
          hint={`${settings.decisionSec.min}–${settings.decisionSec.max}s`}
        >
          <Stepper
            value={rules.decisionSec}
            step={5}
            min={settings.decisionSec.min}
            max={settings.decisionSec.max}
            label="Decision timer"
            format={(v) => `${v}s`}
            onChange={(v) => onChange({ ...rules, decisionSec: v })}
          />
        </Field>
      </Section>
    </>
  );
}

/** Under the big blind slider: everyone's stack, and what a game holds against each player's points limit. */
export function HoldemWorstCase({
  rules,
  settings,
  bigBlindCents,
  quote,
}: {
  rules: HoldemRules;
  settings: CardGameSettings;
  bigBlindCents: number;
  quote: Quote | undefined;
}) {
  const stack = settings.stackBigBlinds;
  return (
    <p className="text-xs text-muted-foreground">
      {stack !== undefined && (
        <>
          Everyone starts every hand on{" "}
          <span className="font-semibold text-foreground">
            {formatCents(bigBlindCents * stack)}
          </span>{" "}
          ({stack} big blinds; small blind {formatCents(Math.floor(bigBlindCents / 2))}).{" "}
        </>
      )}
      {quote && (
        <>
          Losing it every hand is the worst case:{" "}
          <span className="font-semibold text-foreground">{formatCents(quote.fewestCents)}</span>{" "}
          with {rules.minPlayers} players
          {rules.maxPlayers > rules.minPlayers && (
            <>
              , up to{" "}
              <span className="font-semibold text-foreground">{formatCents(quote.mostCents)}</span>{" "}
              with {rules.maxPlayers}
            </>
          )}
          . It's held against each player's points limit while the game is on.
        </>
      )}
    </p>
  );
}
