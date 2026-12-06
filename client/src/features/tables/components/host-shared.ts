/** Types and settings shared by the Host and About panels. */
import { type ComponentType } from "react";
import {
  ChartBar,
  Images,
  Lock,
  MessageSquareText,
  PenLine,
  SmilePlus,
  Ticket,
} from "lucide-react";
import { type Bet, type BetActions } from "@/features/bets";
import {
  BET_TYPE_LEAGUES,
  BET_TYPE_SPORTS_MODES,
  type Table,
  type Permission,
  type TableBalance,
} from "@/features/tables/api";
import { type User } from "@/features/people";
import type { useTableActions } from "@/features/tables/actions";

type TableActions = ReturnType<typeof useTableActions>;

export interface People {
  user: User;
  expire: () => void;
  peopleKey: readonly string[];
}

export interface PanelProps extends People {
  table: Table;
  bets: Bet[] | undefined;
  balances: TableBalance[] | undefined;
  tableActions: TableActions;
  betActions: BetActions;
  className?: string;
}

export const PERMISSIONS: {
  id: Permission;
  label: string;
  description: string;
  icon: ComponentType<{ className?: string }>;
}[] = [
  { id: "bets", label: "Bets", description: "Start bets and make picks.", icon: Ticket },
  { id: "text", label: "Messages", description: "Send text messages.", icon: MessageSquareText },
  {
    id: "react",
    label: "Reactions",
    description: "React to messages.",
    icon: SmilePlus,
  },
  { id: "gifs", label: "GIFs", description: "Send GIFs.", icon: Images },
  { id: "polls", label: "Polls", description: "Start polls in the chat.", icon: ChartBar },
];

export const SWITCHES = [
  {
    id: "hostsOnlyBets",
    label: "Only hosts start bets",
    description: "Members can still pick on any bet.",
    icon: Lock,
    isOn: (t: Table) => t.hostsOnlyBets,
  },
  {
    id: "u2pickEnabled",
    label: "Allow U2Pick bets",
    description: "Custom bets with your own question and options.",
    icon: PenLine,
    isOn: (t: Table) => t.u2pickEnabled,
  },
  {
    id: "pollsEnabled",
    label: "Allow polls",
    description: "Members can start polls in the chat. Existing polls stay open.",
    icon: ChartBar,
    isOn: (t: Table) => t.pollsEnabled,
  },
] as const;

/** Who may propose a card game (Jackblack, Hold'em) at the table. */
export const JACKBLACK_ACCESS = [
  { id: "everyone", label: "Everyone" },
  { id: "hosts", label: "Hosts" },
  { id: "off", label: "Off" },
] as const;

export const busy = (actions: { busy: boolean; pending: unknown; storageError: unknown }) =>
  actions.busy || !!actions.pending || !!actions.storageError;

/** Whether the table has bets that block deleting it or removing members. */
export function hasOpenBets(bets: Bet[] | undefined) {
  return (bets ?? []).some(
    (bet) =>
      bet.status === "ACTIVE" ||
      bet.status === "PENDING" ||
      (bet.status === "SETTLED" && !bet.pointsSettled),
  );
}

/** The Allowed bet types group (bet-types-setting.tsx). */
/** Every type's state: 1 on, 0 off, 0.5 a card game open to hosts only. */
export function betTypeLevels(table: Table) {
  const card = (access: string) => (access === "everyone" ? 1 : access === "hosts" ? 0.5 : 0);
  return [
    table.u2pickEnabled ? 1 : 0,
    ...BET_TYPE_SPORTS_MODES.map((m) => (table.sportsModesOff.includes(m) ? 0 : 1)),
    ...BET_TYPE_LEAGUES.map((l) => (table.leaguesOff.includes(l) ? 0 : 1)),
    card(table.jackblackAccess),
    card(table.holdemAccess),
  ];
}

/** All on, all off, or a mix. */
export function betTypesState(table: Table): "on" | "off" | "mixed" {
  const all = betTypeLevels(table);
  if (all.every((v) => v === 1)) return "on";
  if (all.every((v) => v === 0)) return "off";
  return "mixed";
}
