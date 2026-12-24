import { useLatest } from "@/lib/use-latest";
import { useDebounced } from "@/lib/use-debounced";
import { userKey } from "@/lib/query-keys";
import { useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import {
  getSportsDraft,
  type BetLiveStats,
  type DraftNumber,
  type SportsDraftTerms,
} from "@/features/bets/api";
import type { ModeDef } from "@/features/bets/modes";
import type { ProposalSeed } from "@/features/bets/proposal-seed";
import { useUser } from "@/features/people";
import { type TickerGame, useGamePlayers, useTicker } from "@/features/sports";
import {
  isPlayerMode,
  isScoreMode,
  isSportsMode,
  proposableGames,
  type PlayerMode,
  type ScoreMode,
  type SportsMode,
} from "@/features/bets/sports-model";

const LEAGUES: TickerGame["league"][] = ["NBA", "NFL"];

/** How long the setup must stay still before the server works it out again. */
const DRAFT_DEBOUNCE_MS = 300;

/**
 * A sports proposal being set up in the proposal sheet: the game (by league), the line or targets, whether overtime
 * counts, and for the player modes the stat and players. The server works the terms out (`GET /modes/{mode}/draft`):
 * the question and choices, what's wrong, each number's range and step, and a suggested line or target. A line or
 * target the proposer hasn't set follows the suggestion; one they set is raised if the game passes it. It fills in
 * from a seed (a resent or typed bet), and builds the preview and the proposal to send.
 */
export function useSportsDraft(
  mode: ModeDef | null,
  open: boolean,
  seed: ProposalSeed | undefined,
  /**
   * Leagues whose games can't take this bet (the server's `betting.leagues` for the table, and the mode's `leagues`
   * from `GET /modes`): they aren't offered.
   */
  leaguesOff: readonly string[] = [],
) {
  const user = useUser();
  const leagues = LEAGUES.filter((l) => !leaguesOff.includes(l));
  const [gameId, setGameId] = useState<string | null>(null);
  const [league, setLeague] = useState<TickerGame["league"]>("NBA");
  // The line (or King Of The Hill's first target) the proposer set; null follows the server's suggestion.
  const [ownLine, setOwnLine] = useState<number | null>(null);
  // King Of The Hill's second player's target and stat, once the proposer sets them; until then each follows the
  // first player's.
  const [ownSecond, setOwnSecond] = useState<number | null>(null);
  const [ownSecondStat, setOwnSecondStat] = useState<string | null>(null);
  const [overtime, setOvertime] = useState(true);
  const [stat, setStat] = useState<string | null>(null);
  const [playerIds, setPlayerIds] = useState<string[]>([]);
  const ticker = useTicker(user.id);
  const sportsMode: SportsMode | null = mode && isSportsMode(mode.id) ? mode.id : null;
  const scoreMode: ScoreMode | null = mode && isScoreMode(mode.id) ? mode.id : null;
  const playerMode: PlayerMode | null = mode && isPlayerMode(mode.id) ? mode.id : null;
  const games = proposableGames(ticker.data).filter((g) => leagues.includes(g.league));
  const game = games.find((g) => g.id === gameId);
  // A resent bet's game that can't take new bets any more (it's over or postponed).
  const lostGame = gameId !== null && ticker.data !== undefined && !game;
  const roster = useGamePlayers(user.id, playerMode ? (game?.id ?? null) : null);
  const statKey = stat ?? roster.data?.stats[0]?.key ?? null;
  const picked = playerIds
    .map((id) => roster.data?.players.find((p) => p.id === id))
    .filter((p) => p !== undefined);
  const labelOf = (key: string | null) =>
    roster.data?.stats.find((s) => s.key === key)?.label ?? "";
  const statLabel = labelOf(statKey);
  const secondStatKey = playerMode === "king_of_the_hill" ? (ownSecondStat ?? statKey) : null;
  const secondStatFollows = ownSecondStat === null;

  // King Of The Hill targets the proposer set (from the last draft's numbers); none asks for the suggested ones.
  const [sentTargets, setSentTargets] = useState<number[]>([]);
  // The server's draft of the terms as they stand: the last one asked for keeps showing while the next loads.
  const terms: SportsDraftTerms | null = sportsMode
    ? {
        gameId: game?.id ?? null,
        line: sportsMode === "king_of_the_hill" ? null : ownLine,
        includesOvertime: overtime,
        stat: playerMode === "player_props" ? statKey : null,
        players: playerMode ? playerIds : [],
        targets: playerMode === "king_of_the_hill" ? sentTargets : [],
        stats:
          playerMode === "king_of_the_hill" && statKey
            ? secondStatKey && secondStatKey !== statKey
              ? [statKey, secondStatKey]
              : [statKey]
            : [],
      }
    : null;
  // Debounced by its text: the terms object is new on every render, which would restart the wait each time.
  const termsKey = terms ? JSON.stringify(terms) : null;
  const settledKey = useDebounced(termsKey, DRAFT_DEBOUNCE_MS);
  const settled: SportsDraftTerms | null = settledKey ? JSON.parse(settledKey) : null;
  const draftQuery = useQuery({
    queryKey: userKey(user.id, "sports-draft", sportsMode ?? "none", settledKey ?? "none"),
    queryFn: ({ signal }) => getSportsDraft(sportsMode!, settled!, signal),
    enabled: open && sportsMode !== null && settled !== null,
    placeholderData: keepPreviousData,
    // A live game moves the floors (the combined score, a player's number) and the live stats.
    refetchInterval: game?.status === "LIVE" ? 15_000 : false,
  });
  // Only a draft of this mode counts (a kept one can be the previous mode's while the new one loads).
  const draft = draftQuery.data?.mode === sportsMode ? draftQuery.data : undefined;
  const current = draft !== undefined && !draftQuery.isPlaceholderData && settledKey === termsKey;

  // The draft's notes as toasts (a player with no line to start from), each once while it stays in the drafts: a live
  // game's refetch doesn't repeat it, and picking another player without a line adds theirs.
  const notesKey = current ? JSON.stringify(draft.notes) : null;
  const shownNotes = useRef<string[]>([]);
  useEffect(() => {
    if (!open || sportsMode === null) {
      shownNotes.current = [];
      return;
    }
    if (notesKey === null) return;
    const notes: string[] = JSON.parse(notesKey);
    for (const note of notes) if (!shownNotes.current.includes(note)) toast(note);
    shownNotes.current = notes;
  }, [notesKey, open, sportsMode]);

  const lineRule: DraftNumber | null = draft?.line ?? null;
  const targetRules: DraftNumber[] = draft?.targets ?? [];
  // The line or first target shown and sent: the proposer's, else the suggestion. With neither the line is unset: the
  // slider waits at the server's start, and the server's problem ("Set a line.") holds the proposal back.
  const firstRule = lineRule ?? targetRules[0] ?? null;
  const line = ownLine ?? firstRule?.suggested ?? firstRule?.start ?? 0;
  const lineUnset = ownLine === null && firstRule !== null && firstRule.suggested === null;
  // Where a followed suggestion came from (the form labels it); none once the proposer sets their own.
  const lineSource = ownLine === null ? (firstRule?.source ?? null) : null;
  // The second target: their own once set; else, with a stat of their own, the server's suggestion for them; else the
  // first target, raised to their lowest allowed.
  const secondRule = targetRules[1];
  const secondTarget =
    ownSecond ??
    (secondRule
      ? ownSecondStat !== null
        ? (secondRule.suggested ?? secondRule.start)
        : Math.max(line, secondRule.min)
      : line);
  // It follows the first only while it shares the first player's stat; with a stat of its own it has its own suggestion.
  const secondFollows = ownSecond === null && ownSecondStat === null;
  // Once the proposer sets a target, both go to the server, which checks them and words the question with them.
  const wantTargets =
    playerMode === "king_of_the_hill" &&
    playerIds.length === 2 &&
    (ownLine !== null || ownSecond !== null)
      ? [line, secondTarget]
      : [];
  const wantKey = wantTargets.join(",");
  useEffect(() => {
    setSentTargets(wantKey ? wantKey.split(",").map(Number) : []);
  }, [wantKey]);

  // A line or target the proposer set that the game has since passed moves up to the lowest allowed (the server
  // refuses one at or below what's already happened).
  useEffect(() => {
    const [first, second] = draft?.targets ?? [];
    const lowest = draft?.line ?? first;
    if (ownLine !== null && lowest && ownLine < lowest.min) setOwnLine(lowest.min);
    if (ownSecond !== null && second && ownSecond < second.min) setOwnSecond(second.min);
  }, [ownLine, ownSecond, draft]);

  // A seed's game, players, stat, line and overtime (a resent or typed bet), once the sheet opens with it (only when
  // new terms are handed over, not as they change). What it leaves out starts empty: a typed bet with no game leaves
  // the game to pick.
  const handed = useLatest(seed);
  const handedKey = seed?.key;
  useEffect(() => {
    const seed = handed.current;
    if (!open || !handedKey || !seed || !isSportsMode(seed.modeId)) return;
    reset();
    setGameId(seed.gameId);
    setOvertime(seed.includesOvertime ?? true);
    const config = seed.config;
    // King Of The Hill keeps one stat per player; a second one that differs is the proposer's own.
    const stats = Array.isArray(config["stats"]) ? config["stats"].map(String) : [];
    setStat(typeof config["stat"] === "string" ? config["stat"] : (stats[0] ?? null));
    setOwnSecondStat(stats.length === 2 && stats[0] !== stats[1] ? stats[1]! : null);
    const players = config["players"];
    setPlayerIds(Array.isArray(players) ? players.filter((p) => typeof p === "string") : []);
    if (config["line"] !== undefined && config["line"] !== null) setOwnLine(Number(config["line"]));
    const targets = Array.isArray(config["targets"]) ? config["targets"].map(Number) : [];
    if (targets.length === 2) {
      setOwnLine(targets[0]!);
      // Different targets come back as set; the same one keeps following.
      setOwnSecond(targets[0] === targets[1] ? null : targets[1]!);
    }
  }, [open, handedKey, handed]);
  const seedGame = seed?.gameId;
  useEffect(() => {
    if (seedGame && game && game.id === seedGame) setLeague(game.league);
  }, [seedGame, game]);

  /**
   * Why the sports part can't be sent yet, or null: the server's first problem, or that it's still working the
   * terms out.
   */
  const problem = !sportsMode
    ? null
    : !current
      ? draftQuery.isError
        ? "The setup couldn't be checked. Try again in a moment."
        : "Checking the setup…"
      : (draft.problems[0]?.message ?? null);

  function pickGame(next: TickerGame) {
    setGameId(next.id);
    // A new league starts from that league's suggested line; the same league keeps yours.
    if (scoreMode && (!game || game.league !== next.league)) setOwnLine(null);
    // Players and stats belong to a game, so a new game starts the player setup over.
    if (playerMode && next.id !== gameId) {
      setPlayerIds([]);
      setStat(null);
      setOwnSecondStat(null);
      setOwnLine(null);
      setOwnSecond(null);
    }
  }

  /** A new league selects its first open game (or none), which starts the game's setup over like any new game. */
  function pickLeague(next: TickerGame["league"]) {
    setLeague(next);
    if (game?.league === next) return;
    const first = games.find((g) => g.league === next);
    if (first) pickGame(first);
    else {
      setGameId(null);
      setPlayerIds([]);
      setStat(null);
      setOwnSecondStat(null);
      setOwnLine(null);
    }
  }

  /**
   * A newly chosen mode: a sports mode starts on `forGame` (from the game page), or else on the first open game in
   * your league (or the NFL), among the leagues that offer it (`nextLeaguesOff` is the new mode's closed leagues: this
   * render's are still the old mode's). A `forGame` that has stopped taking bets stays chosen, so the setup says so.
   */
  function startMode(
    next: ModeDef,
    forGame?: string | null,
    nextLeaguesOff: readonly string[] = leaguesOff,
  ) {
    setPlayerIds([]);
    setOwnLine(null);
    setOwnSecond(null);
    setStat(null);
    setOwnSecondStat(null);
    if (!isSportsMode(next.id)) return;
    const offered = LEAGUES.filter((l) => !nextLeaguesOff.includes(l));
    const openGames = proposableGames(ticker.data).filter((g) => offered.includes(g.league));
    const startLeague = offered.includes(league) ? league : (offered[0] ?? "NFL");
    const asked = forGame ? ticker.data?.find((g) => g.id === forGame) : undefined;
    const first = asked ?? openGames.find((g) => g.league === startLeague) ?? openGames[0];
    setGameId(forGame ?? first?.id ?? null);
    setLeague(first?.league ?? startLeague);
  }

  /** New players start the line or targets over at the server's suggestion. */
  function choosePlayers(ids: string[]) {
    setPlayerIds(ids);
    setOwnLine(null);
    setOwnSecond(null);
  }

  function chooseStat(next: string) {
    setStat(next);
    setOwnLine(null);
    setOwnSecond(null);
  }

  /** King Of The Hill: the second player's own stat (it stops following the first's) and its suggested target. */
  function chooseSecondStat(next: string) {
    setOwnSecondStat(next === statKey ? null : next);
    setOwnSecond(null);
  }

  function reset() {
    setGameId(null);
    setOvertime(true);
    setStat(null);
    setPlayerIds([]);
    setOwnLine(null);
    setOwnSecond(null);
    setOwnSecondStat(null);
  }

  /** The preview ticket's sports terms (question, choices, config), or null until the server has worded them. */
  function previewTerms() {
    if (!sportsMode || !game || !current || !draft.question) return null;
    return {
      modeId: sportsMode,
      config: scoreMode ? { line } : {},
      gameId: game.id,
      ...(sportsMode === "next_score" || sportsMode === "predict_drive"
        ? {}
        : { includesOvertime: overtime }),
      question: draft.question,
      choices: draft.choices,
    };
  }

  /** Details' live stats as they'll read once the bet is sent, from the server's draft. */
  function previewLiveStats(): BetLiveStats | null {
    return draft?.liveStats ?? null;
  }

  /** The proposal to send (wager and window from the sheet), or null when there's no game. */
  function proposal(wagerCents: number, durationSec: number) {
    if (!sportsMode || !game) return null;
    return {
      modeId: sportsMode,
      gameId: game.id,
      line: isScoreMode(sportsMode) || sportsMode === "player_props" ? line : null,
      targets: sportsMode === "king_of_the_hill" ? [line, secondTarget] : [],
      stat: playerMode === "player_props" ? statKey : null,
      stats:
        sportsMode === "king_of_the_hill" && statKey && secondStatKey
          ? [statKey, secondStatKey]
          : [],
      players: playerMode ? playerIds : [],
      includesOvertime: overtime,
      wagerCents,
      durationSec,
    };
  }

  return {
    /** The server is still working out the terms as they stand (a resend waits for it before judging them). */
    draftLoading: sportsMode !== null && !current && !draftQuery.isError,
    previewLiveStats,
    leagues,
    league,
    gameId,
    game,
    games,
    lostGame,
    ticker,
    roster,
    sportsMode,
    scoreMode,
    playerMode,
    draft,
    lineRule,
    targetRules,
    line,
    lineUnset,
    lineSource,
    setLine: setOwnLine,
    secondTarget,
    secondFollows,
    setSecondTarget: setOwnSecond,
    overtime,
    setOvertime,
    statKey,
    statLabel,
    secondStatKey,
    secondStatFollows,
    chooseSecondStat,
    playerIds,
    picked,
    problem,
    pickGame,
    pickLeague,
    startMode,
    choosePlayers,
    chooseStat,
    reset,
    previewTerms,
    proposal,
  };
}

export type SportsDraft = ReturnType<typeof useSportsDraft>;
