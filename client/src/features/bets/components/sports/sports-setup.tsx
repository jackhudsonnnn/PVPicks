import { Switch } from "@/components/ui/switch";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { LoadingList } from "@/components/loading";
import { GameChoices, type TickerGame } from "@/features/sports";
import { snapTo, suggestionNote } from "@/features/bets/sports-model";
import type { SportsDraft } from "@/features/bets/use-sports-draft";
import { Section, ValueSlider } from "@/features/bets/components/form-parts";
import { PlayerSetup } from "./player-setup";

/** How many games in a league switch the game list to a sideways-scrolling row. */
const SCROLL_FROM = 5;

/**
 * The sports part of the proposal sheet: the league and game, then the player setup (stat, players, line or target)
 * or the score line, and whether overtime counts. State lives in {@link useSportsDraft}.
 */
export function SportsSetup({ draft }: { draft: SportsDraft }) {
  const {
    leagues,
    league,
    pickLeague,
    lostGame,
    ticker,
    games,
    gameId,
    pickGame,
    playerMode,
    game,
    roster,
    statKey,
    secondStatKey,
    chooseSecondStat,
    secondStatFollows,
    chooseStat,
    playerIds,
    choosePlayers,
    line,
    lineUnset,
    lineSource,
    setLine,
    secondTarget,
    secondFollows,
    setSecondTarget,
    scoreMode,
    lineRule,
    targetRules,
    draft: worked,
    overtime,
    setOvertime,
  } = draft;
  const leagueGames = games.filter((g) => g.league === league);
  return (
    <>
      <Section label="Game" need={["game"]}>
        <SegmentedTabs<TickerGame["league"]>
          size="sm"
          ariaLabel="League"
          tabs={leagues.map((l) => ({ id: l, label: l }))}
          value={league}
          onChange={pickLeague}
        />
        {lostGame && (
          <p className="text-sm text-loss">
            That game can't take new bets any more (it's over or postponed). Pick another.
          </p>
        )}
        {ticker.data === null ? (
          <p className="text-sm text-muted-foreground">
            Live scores are unavailable, so games can't be picked right now.
          </p>
        ) : leagueGames.length === 0 ? (
          ticker.isPending ? (
            <LoadingList label="Loading games" rows={3} rowClassName="h-12" />
          ) : (
            <p className="text-sm text-muted-foreground">No {league} games left today.</p>
          )
        ) : (
          <GameChoices
            games={leagueGames}
            value={gameId}
            onPick={pickGame}
            // Five or more games scroll sideways in one row instead of stacking down the sheet.
            layout={leagueGames.length >= SCROLL_FROM ? "row" : "stack"}
          />
        )}
        {/* What the bet would follow that isn't a number, worded by the server (Predict Drive: which drive). */}
        {game && worked?.gameId === game.id && worked.liveStats?.state && (
          <p className="text-sm text-muted-foreground">{worked.liveStats.state.text}</p>
        )}
      </Section>
      {playerMode && game && (
        <PlayerSetup
          mode={playerMode}
          roster={roster.data}
          stat={statKey}
          onStat={chooseStat}
          playerIds={playerIds}
          onPlayers={(ids) => choosePlayers(ids)}
          line={line}
          lineUnset={lineUnset}
          lineSource={lineSource}
          onLine={setLine}
          lineRule={lineRule}
          targetRules={targetRules}
          playerCount={worked?.playerCount ?? null}
          second={secondTarget}
          onSecond={setSecondTarget}
          secondFollows={secondFollows}
          secondStat={secondStatKey}
          onSecondStat={chooseSecondStat}
          secondStatFollows={secondStatFollows}
        />
      )}
      {scoreMode && game && (
        <Section label="Setup" need={["line", "stat", "players", "targets"]}>
          <div className="grid gap-1.5 text-xs font-medium text-muted-foreground">
            {scoreMode === "totals" ? "Total points line" : `${game.home.abbreviation} spread`}
            {lineRule ? (
              <ValueSlider
                value={line}
                step={lineRule.step}
                min={lineRule.min}
                max={lineRule.max}
                label={scoreMode === "totals" ? "Total points line" : "Home team spread"}
                format={(v) => (scoreMode === "spreads" && v > 0 ? `+${v}` : String(v))}
                placeholder={lineUnset ? "Set a line" : undefined}
                note={suggestionNote(lineSource)}
                // Totals run into the hundreds; 399.5 covers any game. Spreads stay under 100.
                sliderMax={scoreMode === "totals" ? Math.max(399.5, lineRule.min) : undefined}
                onChange={(v) => setLine(snapTo(lineRule, v))}
              />
            ) : (
              <LoadingList label="Loading the line" rows={1} rowClassName="h-10" />
            )}
            {scoreMode === "totals" && game.status === "LIVE" && worked?.liveStats?.rows[0] && (
              <span className="font-normal">
                Now: {worked.liveStats.rows[0].current ?? 0} combined. The line starts above that.
              </span>
            )}
          </div>
        </Section>
      )}
      {(scoreMode || (playerMode && game)) && (
        <div className="flex items-center justify-between gap-4 rounded-xl border bg-surface p-3">
          <span className="min-w-0">
            <span className="block text-sm font-semibold">Overtime counts</span>
            <span className="block text-xs text-muted-foreground">
              {overtime
                ? scoreMode
                  ? "Points scored in overtime count."
                  : "Stats in overtime count."
                : "Decided at the end of regulation."}
            </span>
          </span>
          <Switch checked={overtime} onCheckedChange={setOvertime} aria-label="Overtime counts" />
        </div>
      )}
    </>
  );
}
