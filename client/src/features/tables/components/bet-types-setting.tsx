/**
 * The Host panel's "Allowed bet types": one switch over every bet type the table offers (U2Pick, each sports mode,
 * each league, Jackblack and Hold'em), collapsed by default with each type's own control inside. The group switch
 * turns everything on (card games for everyone) or off in one request, and shows "mixed" when only some are on.
 * The server enforces each setting; this only sends them.
 */
import { useId, useState } from "react";
import { ChevronDown, Layers } from "lucide-react";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { SettingRow } from "@/components/settings";
import { Switch } from "@/components/ui/switch";
import { cn } from "@/lib/utils";
import { MODES } from "@/features/bets";
import {
  BET_TYPE_LEAGUES,
  BET_TYPE_SPORTS_MODES,
  type HoldemAccess,
  type JackblackAccess,
  type Table,
} from "@/features/tables/api";
import {
  JACKBLACK_ACCESS,
  type PanelProps,
  betTypeLevels,
  betTypesState,
  busy,
} from "./host-shared";

type Change = {
  u2pickEnabled?: boolean;
  jackblackAccess?: JackblackAccess;
  holdemAccess?: HoldemAccess;
  sportsModesOff?: Table["sportsModesOff"];
  leaguesOff?: Table["leaguesOff"];
};

const ALL_ON: Change = {
  u2pickEnabled: true,
  jackblackAccess: "everyone",
  holdemAccess: "everyone",
  sportsModesOff: [],
  leaguesOff: [],
};
const ALL_OFF: Change = {
  u2pickEnabled: false,
  jackblackAccess: "off",
  holdemAccess: "off",
  sportsModesOff: [...BET_TYPE_SPORTS_MODES],
  leaguesOff: [...BET_TYPE_LEAGUES],
};

/** A switch-shaped control with a third, "mixed", position: the thumb sits in the middle. */
function GroupSwitch({
  state,
  disabled,
  onToggle,
  label,
}: {
  state: "on" | "off" | "mixed";
  disabled: boolean;
  onToggle: () => void;
  label: string;
}) {
  return (
    <button
      type="button"
      role="checkbox"
      aria-checked={state === "on" ? true : state === "off" ? false : "mixed"}
      aria-label={label}
      disabled={disabled}
      onClick={onToggle}
      className={cn(
        "inline-flex h-5 w-9 shrink-0 cursor-pointer items-center rounded-full border-2 border-transparent shadow-sm transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:cursor-not-allowed disabled:opacity-50",
        state === "on" ? "bg-primary" : state === "mixed" ? "bg-primary/45" : "bg-input",
      )}
    >
      <span
        className={cn(
          "switch-thumb pointer-events-none block h-4 w-4 rounded-full bg-background shadow-lg transition-transform duration-200 ease-out",
          state === "on" ? "translate-x-4" : state === "mixed" ? "translate-x-2" : "translate-x-0",
        )}
      />
    </button>
  );
}

export function BetTypesSetting({ table, tableActions }: PanelProps) {
  const [open, setOpen] = useState(false);
  const region = useId();
  const disabled = busy(tableActions);
  const state = betTypesState(table);
  const count = betTypeLevels(table);
  const on = count.filter((v) => v === 1).length;
  const send = (change: Change) =>
    tableActions.start({ kind: "settings", tableId: table.id, ...change });
  const name = (id: string) => MODES.find((m) => m.id === id)?.name ?? id;
  const icon = (id: string) => MODES.find((m) => m.id === id)?.icon;

  /** The "off" list after flipping `id`: one that was on goes in, one that was off comes out. */
  const toggleList = <T extends string>(
    list: readonly T[],
    id: T,
    wasOn: boolean,
    all: readonly T[],
  ) => all.filter((x) => (x === id ? wasOn : list.includes(x)));

  const sub = "grid grid-cols-[minmax(0,1fr)_auto] items-center gap-3 py-2 text-sm";
  const heading =
    "pt-2 font-mono text-[10px] font-bold uppercase tracking-widest text-muted-foreground";

  return (
    <SettingRow
      icon={Layers}
      label="Allowed bet types"
      description={`U2Pick, each sports mode and league, and the card games. ${on} of ${count.length} on.`}
      control={
        <span className="flex items-center gap-2">
          <button
            type="button"
            aria-expanded={open}
            aria-controls={region}
            aria-label={open ? "Hide bet types" : "Show bet types"}
            onClick={() => setOpen((o) => !o)}
            className="flex size-7 items-center justify-center rounded-md text-muted-foreground hover:bg-muted hover:text-foreground"
          >
            <ChevronDown className={cn("size-4 transition-transform", open && "rotate-180")} />
          </button>
          <GroupSwitch
            state={state}
            disabled={disabled}
            label="All bet types"
            onToggle={() => send(state === "on" ? ALL_OFF : ALL_ON)}
          />
        </span>
      }
    >
      {open && (
        <div id={region} className="divide-y rounded-xl border bg-sidebar px-3">
          <p className={heading}>Custom</p>
          <label className={sub}>
            <span>U2Pick</span>
            <Switch
              aria-label="U2Pick"
              checked={table.u2pickEnabled}
              disabled={disabled}
              onCheckedChange={(v) => send({ u2pickEnabled: v })}
            />
          </label>
          <p className={heading}>Sports modes</p>
          {BET_TYPE_SPORTS_MODES.map((id) => {
            const Icon = icon(id);
            const isOn = !table.sportsModesOff.includes(id);
            return (
              <label key={id} className={sub}>
                <span className="flex items-center gap-2">
                  {Icon && <Icon className="size-4 text-muted-foreground" />}
                  {name(id)}
                </span>
                <Switch
                  aria-label={name(id)}
                  checked={isOn}
                  disabled={disabled}
                  onCheckedChange={() =>
                    send({
                      sportsModesOff: toggleList(
                        table.sportsModesOff,
                        id,
                        isOn,
                        BET_TYPE_SPORTS_MODES,
                      ),
                    })
                  }
                />
              </label>
            );
          })}
          <p className={heading}>Leagues</p>
          {BET_TYPE_LEAGUES.map((id) => {
            const isOn = !table.leaguesOff.includes(id);
            return (
              <label key={id} className={sub}>
                <span>{id} games</span>
                <Switch
                  aria-label={`${id} games`}
                  checked={isOn}
                  disabled={disabled}
                  onCheckedChange={() =>
                    send({ leaguesOff: toggleList(table.leaguesOff, id, isOn, BET_TYPE_LEAGUES) })
                  }
                />
              </label>
            );
          })}
          <p className={heading}>Card games</p>
          {(
            [
              ["Jackblack", "jackblackAccess", table.jackblackAccess],
              ["Hold'em", "holdemAccess", table.holdemAccess],
            ] as const
          ).map(([label, key, value]) => (
            <div key={key} className="grid gap-1.5 py-2 text-sm">
              {`Who can propose ${label}`}
              <SegmentedTabs<JackblackAccess>
                size="sm"
                ariaLabel={`Who can propose ${label}`}
                tabs={JACKBLACK_ACCESS.map((a) => ({ id: a.id, label: a.label, disabled }))}
                value={value}
                onChange={(access) => send({ [key]: access })}
              />
            </div>
          ))}
        </div>
      )}
    </SettingRow>
  );
}
