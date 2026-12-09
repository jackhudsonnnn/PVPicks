import { Switch } from "@/components/ui/switch";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { formatCents } from "@/lib/money";
import {
  PLAYER_LIMITS,
  RULE_LIMITS,
  worstCase,
  type JackblackRules,
} from "@/features/bets/jackblack";
import { Field, RangeSlider, Section, Stepper } from "@/features/bets/components/form-parts";

/**
 * Jackblack's own rules, laid out like every proposal's Game and Setup sections; how the mode works is in its
 * info view (`ModeInfo`), not here. The ante and the join window are
 * the sheet's shared wager slider and window tabs, under these. Every number is held inside its minimum and
 * maximum.
 */
export function JackblackSetup({
  rules,
  onChange,
}: {
  rules: JackblackRules;
  onChange: (rules: JackblackRules) => void;
}) {
  const set = <K extends keyof JackblackRules>(key: K, value: JackblackRules[K]) =>
    onChange({ ...rules, [key]: value });
  return (
    <>
      <Section label="Game">
        <Field label="A natural wins">
          <SegmentedTabs<JackblackRules["blackjackPays"]>
            size="sm"
            ariaLabel="A natural wins"
            tabs={[
              { id: "3:2", label: "3:2" },
              { id: "6:5", label: "6:5" },
            ]}
            value={rules.blackjackPays}
            onChange={(v) => set("blackjackPays", v)}
          />
        </Field>
        <div className="flex items-center justify-between gap-4 rounded-xl border bg-surface p-3">
          <span className="min-w-0">
            <span className="block text-sm font-semibold">Doubling</span>
            <span className="block text-xs text-muted-foreground">
              {rules.doubling
                ? "Players can double any two cards, after splits too."
                : "No doubling down."}
            </span>
          </span>
          <Switch
            checked={rules.doubling}
            onCheckedChange={(on) => set("doubling", on)}
            aria-label="Doubling"
          />
        </div>
        <div className="flex items-center justify-between gap-4 rounded-xl border bg-surface p-3">
          <span className="min-w-0">
            <span className="block text-sm font-semibold">Splitting</span>
            <span className="block text-xs text-muted-foreground">
              {rules.splitting ? "Players can split a pair once a round." : "No splitting."}
            </span>
          </span>
          <Switch
            checked={rules.splitting}
            onCheckedChange={(on) => set("splitting", on)}
            aria-label="Splitting"
          />
        </div>
      </Section>

      <Section label="Setup">
        <Field
          label="Players"
          hint={`${PLAYER_LIMITS.min}–${PLAYER_LIMITS.max}, the dealer included`}
        >
          <RangeSlider
            low={rules.minPlayers}
            high={rules.maxPlayers}
            min={PLAYER_LIMITS.min}
            max={PLAYER_LIMITS.max}
            label="Players"
            unit="players"
            onChange={(minPlayers, maxPlayers) => onChange({ ...rules, minPlayers, maxPlayers })}
          />
        </Field>
        <Field
          label="Decision timer"
          hint={`${RULE_LIMITS.decisionSec.min}–${RULE_LIMITS.decisionSec.max}s`}
        >
          <Stepper
            value={rules.decisionSec}
            step={5}
            min={RULE_LIMITS.decisionSec.min}
            max={RULE_LIMITS.decisionSec.max}
            label="Decision timer"
            format={(v) => `${v}s`}
            onChange={(v) => set("decisionSec", v)}
          />
        </Field>
      </Section>
    </>
  );
}

/** Under the wager slider: what a game can hold against your points limit. */
export function JackblackWorstCase({
  rules,
  anteCents,
}: {
  rules: JackblackRules;
  anteCents: number;
}) {
  return (
    <p className="text-xs text-muted-foreground">
      Worst case per player:{" "}
      <span className="font-semibold text-foreground">
        {formatCents(worstCase(rules, anteCents, rules.minPlayers))}
      </span>{" "}
      with {rules.minPlayers} players
      {rules.maxPlayers > rules.minPlayers && (
        <>
          , up to{" "}
          <span className="font-semibold text-foreground">
            {formatCents(worstCase(rules, anteCents, rules.maxPlayers))}
          </span>{" "}
          with {rules.maxPlayers}
        </>
      )}{" "}
      (every hand split, doubled and lost). It's held against each player's points limit while the
      game is on.
    </p>
  );
}
