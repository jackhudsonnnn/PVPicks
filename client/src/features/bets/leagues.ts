import type { components } from "@/lib/api-schema.gen";

/**
 * A league a mode is in, as `GET /modes` says (`ProposalOptions` modes' `leagues`): the two sports leagues, Custom
 * (U2Pick, which can also be about either league's games) and Card games (Jackblack, Hold'em). The mode cards show
 * them as pills and the bet box's League dropdown filters by them.
 */
export type BetLeague = components["schemas"]["BetLeague"];

/** Every league, in the order the app lists them. */
export const BET_LEAGUES: readonly BetLeague[] = ["NBA", "NFL", "CUSTOM", "CARD_GAMES"];

/** What players see for each league. */
export const LEAGUE_LABELS: Record<BetLeague, string> = {
  NBA: "NBA",
  NFL: "NFL",
  CUSTOM: "Custom",
  CARD_GAMES: "Card games",
};

const SPORTS_PILL = "border-status-pending/30 bg-status-pending/10 text-status-pending";

/** Pill colors by league (owner decision, 2026-12-09): sports orange, Custom blue, Card games red. */
export const LEAGUE_PILLS: Record<BetLeague, string> = {
  NBA: SPORTS_PILL,
  NFL: SPORTS_PILL,
  CUSTOM: "border-sky-500/30 bg-sky-500/10 text-sky-500",
  CARD_GAMES: "border-loss/30 bg-loss/10 text-loss",
};

/** Whether the league is a sports league (one whose games the table can turn off and the feed follows). */
export const isSportsLeague = (league: BetLeague): league is "NBA" | "NFL" =>
  league === "NBA" || league === "NFL";
