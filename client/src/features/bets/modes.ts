import {
  Club,
  Crown,
  Flame,
  PenLine,
  Route,
  Scale,
  Spade,
  Split,
  Target,
  type LucideIcon,
} from "lucide-react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { z } from "zod";
import { useDebounced } from "@/lib/use-debounced";
import { getProposalOptions, quoteCardGame, type ProposalOptions } from "./api";
import type { ModeId } from "./types";

/**
 * A bet mode as the guide and proposal sheet describe it. The server owns each mode's fields, questions,
 * resolution, limits and whether it can be proposed (`useProposalOptions`).
 */
export interface ModeDef {
  id: ModeId;
  name: string;
  tagline: string;
  description: string;
  icon: LucideIcon;
  /** U2Pick: no game; the proposer writes the question and options and picks who settles it. */
  custom?: boolean;
  /**
   * A card game played on its ticket, not picked (Jackblack, Hold'em): no game; players join during a join window,
   * the wager is the ante or big blind, and the game deals when the window closes.
   */
  cardGame?: "jackblack" | "holdem";
}

export const MODES: ModeDef[] = [
  {
    id: "spreads",
    name: "Spreads",
    tagline: "Who covers the spread?",
    description:
      "The home team gets a point handicap: pick the side that covers it. At a 0-point spread it's simply who wins, and a tie washes.",
    icon: Scale,
  },
  {
    id: "totals",
    name: "Totals",
    tagline: "Over / Under the total",
    description:
      "The proposer sets a line for the combined final score. Will the game finish over or under it?",
    icon: Target,
  },
  {
    id: "player_props",
    name: "Player Props",
    tagline: "One player, one line",
    description:
      "Will a single athlete finish over or under a stat line set by the proposer? Classic player prop, peer-to-peer.",
    icon: Split,
  },
  {
    id: "king_of_the_hill",
    name: "King Of The Hill",
    tagline: "First to the milestone",
    description:
      "A race between two players, each with their own stat and target: who reaches theirs first? If the game ends before either does, Neither wins.",
    icon: Crown,
  },
  {
    id: "next_score",
    name: "Next Score",
    tagline: "Call the next score",
    description:
      "Which team scores next, and how: a touchdown or field goal (NFL), or a 3 or a 2 (NBA)? Or no more scores before the end. Safeties and free throws don't count.",
    icon: Flame,
  },
  {
    id: "predict_drive",
    name: "Predict Drive",
    tagline: "Call how the drive ends",
    description: "Call how an NFL drive ends: a touchdown, a field goal, a punt or a turnover.",
    icon: Route,
  },
  {
    id: "u2pick",
    name: "U2Pick",
    tagline: "Your bet, your options",
    description:
      "Bet on anything. Write the question and the options, then choose who gets to call the result: anyone, people not in it, the host, or just you.",
    icon: PenLine,
    custom: true,
  },
  {
    id: "jackblack",
    name: "Jackblack",
    tagline: "Everyone takes a turn dealing",
    description:
      "Blackjack where the deal goes round the table: everyone who joins banks a round against the rest, in a random order. Players act in turn from the dealer's left, as at a card table.",
    icon: Spade,
    cardGame: "jackblack",
  },
  {
    id: "holdem",
    name: "Hold'em",
    tagline: "No-limit poker, once round the table",
    description:
      "No-limit Texas hold'em: one hand each with the button moving round, small and big blinds, everyone on a fresh 10-big-blind stack every hand. You see only your own cards; the board, the bets and the pot are out in the open.",
    icon: Club,
    cardGame: "holdem",
  },
];

/** Whether a mode is a card game (played and dealt, not picked); `ModeDef.cardGame` decides. */
export const isCardGame = (modeId: ModeId) => !!MODES.find((m) => m.id === modeId)?.cardGame;

/**
 * What the proposal sheet offers, from `GET /modes`: the wager and pick window limits, which modes can be proposed and
 * each card game's setup. Undefined while loading, so the sheet shows modes as unavailable until the server says.
 */
export function useProposalOptions(enabled = true) {
  return useQuery({
    queryKey: ["modes"],
    queryFn: ({ signal }) => getProposalOptions(signal),
    enabled,
    staleTime: 5 * 60_000,
  }).data;
}

/** Which modes the server accepts proposals for. */
export const availabilityOf = (options: ProposalOptions | undefined) =>
  options && new Map(options.modes.map((m) => [m.id, m.available]));

/** A card game's setup ranges and starting rules. */
export const cardSettingsOf = (
  options: ProposalOptions | undefined,
  mode: "jackblack" | "holdem",
) => options?.modes.find((m) => m.id === mode)?.settings;

/** The settings a quote sends: the form's own values, round-tripped through the debounce as JSON. */
const settingsSchema = z.record(z.string(), z.union([z.string(), z.number(), z.boolean()]));

/**
 * What a card game puts at risk with these settings, as the server works it out. Settings settle for 200 ms before
 * the request (a slider drag sends one), and the last answer stays up meanwhile. A refusal's message says what's
 * wrong with the settings.
 */
export function useCardGameQuote(
  mode: "jackblack" | "holdem",
  settings: Record<string, string | number | boolean>,
  enabled = true,
) {
  // Debounced as a string: a fresh object each render would restart the timer for ever.
  const current = JSON.stringify(settings);
  const settled = useDebounced(current, 200);
  return useQuery({
    queryKey: ["modes", mode, "quote", settled],
    queryFn: ({ signal }) => quoteCardGame(mode, settingsSchema.parse(JSON.parse(settled)), signal),
    // Only once the settings have settled, never for a stale set.
    enabled: enabled && settled === current,
    staleTime: Infinity,
    placeholderData: keepPreviousData,
  });
}
