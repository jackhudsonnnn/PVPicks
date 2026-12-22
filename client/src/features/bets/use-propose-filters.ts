import { useCallback, useEffect, useMemo, useState } from "react";
import { useUser } from "@/features/people";
import { useTicker } from "@/features/sports";
import type { ProposalOptions, SuggestedBetsFilters } from "@/features/bets/api";
import { LEAGUE_LABELS, type BetLeague } from "@/features/bets/leagues";
import { isSportsMode, proposableGames } from "@/features/bets/sports-model";

/** A dropdown's choice: its id and what the dropdown shows, kept so a tab that doesn't list it can still name it. */
export type FilterPick = { id: string; label: string };
export type ProposeFilters = { league?: FilterPick; game?: FilterPick; mode?: FilterPick };
export type FilterName = keyof ProposeFilters;

/**
 * The League, Game and Mode dropdowns of the Propose sheet's For you and Type a bet tabs: one choice for both, so a
 * filter set in one tab is set in the other. Each tab lists its own choices (For you the server's, Type a bet what the
 * table offers) and shows a chosen one it doesn't list by name. Back to Any when the sheet closes (owner decision,
 * 2026-12-21).
 *
 * A choice keeps the others consistent, as the server's choices nest: a league drops a mode or game outside it, a game
 * sets its league and drops a mode outside it, and a mode outside the league sets the league back to Any (one that
 * isn't a sports mode drops the game). The modes' leagues come from `GET /modes`, a game's from the ticker.
 */
export function useProposeFilters(open: boolean, offer: ProposalOptions | undefined) {
  const user = useUser();
  const ticker = useTicker(user.id);
  const [filters, setFilters] = useState<ProposeFilters>({});
  useEffect(() => {
    if (!open) setFilters({});
  }, [open]);

  const choose = useCallback(
    (name: FilterName, pick: FilterPick | null) => {
      const leaguesOf = (mode: string): readonly string[] =>
        offer?.modes.find((m) => m.id === mode)?.leagues ?? [];
      const leagueOfGame = (id: string): BetLeague | undefined =>
        proposableGames(ticker.data).find((g) => g.id === id)?.league;
      setFilters((now) => {
        const next: ProposeFilters = { ...now };
        if (!pick) {
          delete next[name];
          return next;
        }
        next[name] = pick;
        const gameLeague = next.game ? leagueOfGame(next.game.id) : undefined;
        if (name === "league") {
          if (next.mode && !leaguesOf(next.mode.id).includes(pick.id)) delete next.mode;
          if (next.game && gameLeague !== pick.id) delete next.game;
        } else if (name === "game") {
          if (gameLeague) next.league = { id: gameLeague, label: LEAGUE_LABELS[gameLeague] };
          if (next.mode && gameLeague && !leaguesOf(next.mode.id).includes(gameLeague))
            delete next.mode;
        } else {
          if (next.league && !leaguesOf(pick.id).includes(next.league.id)) delete next.league;
          if (
            next.game &&
            (!isSportsMode(pick.id) || !gameLeague || !leaguesOf(pick.id).includes(gameLeague))
          )
            delete next.game;
        }
        return next;
      });
    },
    [offer, ticker.data],
  );

  /** The ids, as the suggested bets endpoint takes them. */
  const ids: SuggestedBetsFilters = useMemo(
    () => ({
      ...(filters.league ? { league: filters.league.id } : {}),
      ...(filters.game ? { gameId: filters.game.id } : {}),
      ...(filters.mode ? { mode: filters.mode.id } : {}),
    }),
    [filters],
  );
  return { filters, ids, choose };
}

export type ProposeFilterState = ReturnType<typeof useProposeFilters>;
