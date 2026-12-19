import { canTakeBets, type TickerGame } from "@/features/sports";

/**
 * Sports modes on the client: which modes bind to a game, the games that can take bets, and display helpers. The
 * rules (lines, targets, the question and choices, what's wrong) come from the server's draft
 * (`GET /modes/{mode}/draft`).
 */
export type ScoreMode = "totals" | "spreads";

const SCORE_MODES: readonly ScoreMode[] = ["totals", "spreads"];

export const isScoreMode = (mode: string): mode is ScoreMode =>
  (SCORE_MODES as readonly string[]).includes(mode);

/** Games that can take new bets: not yet Final, canceled or postponed. Live games first, then by start time. */
export function proposableGames(games: TickerGame[] | null | undefined) {
  return (games ?? []).filter(canTakeBets).sort(byLiveThenStart);
}

/** Every game of the day for the game page: the ones that can take bets first (as above), then the rest. */
export function gamesForPicking(games: TickerGame[] | null | undefined) {
  return [
    ...proposableGames(games),
    ...(games ?? []).filter((game) => !canTakeBets(game)).sort(byLiveThenStart),
  ];
}

function byLiveThenStart(a: TickerGame, b: TickerGame) {
  return (
    Number(b.status === "LIVE") - Number(a.status === "LIVE") ||
    a.startsAt.localeCompare(b.startsAt)
  );
}

/** "NYK 98 at BOS 101, Q4 1:22" style line for a ticket stub. */
export function scoreLine(game: TickerGame, status: string) {
  const score = (s: number | null) => (s === null ? "" : ` ${s}`);
  return `${game.away.abbreviation}${score(game.away.score)} at ${game.home.abbreviation}${score(game.home.score)}, ${status}`;
}

/** Player modes: players from the bet's game (server: SportsProposalService). */
export type PlayerMode = "player_props" | "king_of_the_hill";
const PLAYER_MODES: readonly PlayerMode[] = ["player_props", "king_of_the_hill"];
export const isPlayerMode = (mode: string): mode is PlayerMode =>
  (PLAYER_MODES as readonly string[]).includes(mode);

/** Every mode that binds to a game. */
export type SportsMode = ScoreMode | PlayerMode | "next_score" | "predict_drive";
export const isSportsMode = (mode: string): mode is SportsMode =>
  isScoreMode(mode) || isPlayerMode(mode) || mode === "next_score" || mode === "predict_drive";

/**
 * A value moved onto a server rule's allowed values (`min`, `min + step`, … up to `max`): the nearest one, for a
 * slider or typed number. The rule is the server's; this only snaps to it.
 */
export function snapTo(rule: { min: number; max: number; step: number }, value: number) {
  const steps = Math.round((value - rule.min) / rule.step);
  return Math.min(rule.max, Math.max(rule.min, rule.min + steps * rule.step));
}

/** The tag after a line the form starts with, by where the server's suggestion came from; none for the proposer's own. */
export function suggestionNote(source: "lines" | "average" | null): string | undefined {
  return source === "lines" ? "Suggested" : source === "average" ? "Season avg" : undefined;
}
