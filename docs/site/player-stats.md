# Player stats

The player modes (Player Props, King Of The Hill) resolve on live
per-player game stats, and Next Score (NFL and NBA) on team totals of those stats checked against the score. This page
describes where that data comes from, how it's stored, how each mode reads it,
and the edge cases they handle. All of it is implemented.

## Source and plan

The project has BallDontLie's **GOAT** plan for the NBA and the NFL ($39.99/month
per league, bought 2026-12-18; All-Star before that). Each league's plan is a
setting, `PVPICKS_BALLDONTLIE_PLAN_NBA` and `PVPICKS_BALLDONTLIE_PLAN_NFL`
(`FREE`, `ALL_STAR` or `GOAT`, default `GOAT` in dev and production), so the
NFL's drop to Free in its off-season is a config change (steps:
[Production, NFL off-season](/production#nfl-off-season)). A plan profile
(`sports/SportsPlan`) sets:

| Plan | Cap per league | Datasets | Live scoreboard and stats |
|---|---|---|---|
| `FREE` | 5 a minute | Games | Scoreboard every 60 s, no player stats |
| `ALL_STAR` | 60 a minute | Games, player stats, active players, season averages, injuries | Every 15 s |
| `GOAT` | 600 a minute | All of them, plus live box scores, play-by-play, lines and props | Every 5 s |

The scheduler polls games, player stats (live NBA stats from box scores),
active players, season averages, play-by-play, game lines and player props
(the consensus of the sources), injury reports, and a current-season backfill
in spare budget (see Polling). The propose form's suggested lines read the
game and prop lines (`sports.MarketLines`, below), and the player picker tags
players from the injury reports. The plays settle Predict Drive and help
decide Next Score and King Of The Hill (which play came first). Each sports mode is settled
from one dataset (`SportsProposalService.settledFrom`): Spreads and Totals
from the scoreboard, the player modes and Next Score from player stats. A
league whose plan lacks it doesn't offer the mode: `GET /modes` lists each
sports mode's `leagues`, the propose form shows only those leagues' games,
and the draft (so the proposal too) refuses another league's game. Predict Drive
(how an NFL drive ends) is settled from `PLAYS`, so only a plan with
play-by-play (GOAT) offers it ([below](#predict-drive-from-plays)). Next Score works for both leagues
from team totals of player stats (below); NBA ones wash more often, because
baskets come fast.

**Budget.** The cap is per league. The scheduler spends at most
`PVPICKS_SPORTS_BUDGET_PER_MINUTE` requests per league and minute; 0 (the
production default) means half the plan's cap, 300 on GOAT (owner,
2026-12-18), leaving room for manual checks and a dev stack on the same key.
Dev defaults to 5, and polls only when started with `PVPICKS_DEV_REAL_SPORTS=1`,
so a dev stack doesn't eat into production's budget. A busy
NFL Sunday at GOAT cadences is about 260 requests a minute and a 12-game NBA
night about 110 (see Polling), both inside the budget. Every request spends a token from the
league's bucket (`sports/FeedBudget`), which refills at the budget and holds
five seconds' worth.

**Lock delay.** How far the stored data can trail a live game is the bet's
league's live cadence, or two requests' worth of its budget when that is
slower (`SportsPlans.liveRefresh(League)`). Times
`PVPICKS_SPORTS_LOCK_DELAY_MULTIPLIER`, that is how long after lock a sports
bet starts counting: production's multiplier 3 makes 15 s on GOAT (45 s on
All-Star, 3 minutes on Free), and dev's 1 makes 24 s at 5 requests a minute.
Each league has its own, so the NFL on Free doesn't slow NBA bets; the
startup check holds the shortest one to at least 15 s.
The bet then counts from the first fetch after that, so a stalled feed can't
count plays made before lock ([Live bets start after lock](/reference/domain-rules#live-bets-start-after-lock)).

**Fetch log.** Each scoreboard fetch notes every game it saw that is live, due
within 15 minutes, or started in the last 12 hours (and any game that changed),
and each stats or plays fetch notes its games, in `game_observations`. The log is kept 7
days (`sports/ObservationCleanup`, daily at 04:50); a live NBA night adds tens
of thousands of small rows.

| League | Endpoint | Rows |
|---|---|---|
| NBA | `GET /v1/stats?game_ids[]=…&per_page=100` | Every player on both rosters, including ones who didn't play (`min` blank or `"00"`). |
| NFL | `GET /nfl/v1/stats?game_ids[]=…&per_page=100` | Only players who recorded something; stats a player didn't record are `null`. |

Active players come from `GET /v1/players/active` and
`GET /nfl/v1/players/active`. Each league's list is re-fetched every
`PVPICKS_SPORTS_PLAYERS_INTERVAL` (default 10 minutes), a page per run, and
players seen in a game are added too. Every page is recorded like any other
response. A full refresh is about 25 requests (NBA about 5 pages, NFL about
20).

## Polling

The feed scheduler (`sports/FeedScheduler`) runs a round every 2 seconds on
one instance (the `sports.feed` lease). Per league, each dataset the plan
includes lists its due work (`sports/*Job`):

1. **Scoreboard** (`GamesJob`): one request for yesterday, today and tomorrow,
   at the plan's live cadence while a game is live or starts within 15
   minutes, otherwise every minute.
2. **Player stats** (`StatsJob`): each live game at the plan's live cadence
   (NBA on GOAT: live games come from live box scores instead, item 5),
   and finished games every 15 minutes for three hours after they end, so
   late stat corrections land however long the game ran. When a game was last asked for is
   `games.stats_fetched_at`. Two NBA games share a request (`game_ids[]`
   twice, at most 36 rows each, one 100-row page); NFL games reach about 70
   rows, so they go one at a time. The client follows `next_cursor` either
   way, so no rows are lost.
3. **Active players** (`PlayersJob`): the next page, when a refresh is due
   or in progress. The cursor and the refresh's start are stored, so a
   refresh resumes after a restart.
4. **Season averages** (`SeasonAveragesJob`): checked every minute (below).
5. **Live box scores** (`BoxScoresJob`, NBA, GOAT): one request for every
   live game's lines at the live stats cadence (5 s).
6. **Plays** (`PlaysJob`, GOAT): each live game every 10 seconds, and once
   more an hour after Final for corrections. One request per game; the
   provider returns the whole game, stored by `PlaySync` (a revised play is
   updated in place).
7. **Lines** (`LinesJob`, GOAT): spreads and totals for games live or
   starting within 36 hours, every 60 seconds live and every 5 minutes before,
   ten games a request. `LineSync` keeps the median across sportsbooks.
8. **Props** (`PropsJob`, GOAT): player over/under lines for the same games
   and cadence, one request per game.
9. **Injuries** (`InjuriesJob`, All-Star): the league's list, a page a run,
   every 6 hours, or every 30 minutes while a game starts within the hour.
   Players no longer listed are dropped when a refresh finishes.
10. **Backfill** (`BackfillJob`, All-Star): the season so far, one request a
   round and only from budget the other jobs left: every date's games from
   yesterday back to the season's start (October 1 NBA, September 1 NFL;
   the cursor resumes after a restart), then each finished game's missing
   stats and plays.

Load at GOAT cadences: a 12-game NBA night is about 110 requests a minute
(scoreboard 12, box scores 12, plays 72, props 12, lines 2); a 13-game NFL
Sunday about 260 (stats per game 156, plays 78, the rest about 25), inside
the 300 a minute each league's budget allows. When work exceeds the budget,
the most late units go first.

The scheduler serves the most late work first, lateness being how many of its
intervals a unit is past due, and stops when the league's budget is spent or
the league's round has run 4 seconds (`ROUND_LIMIT`). So live stats come
before a players refresh, and a refresh that has waited a whole interval
competes as an equal. Requests go one at a time, so on a busy slate (one
plays and one props request per live game) a round that ran everything took
2 to 4 minutes on 2026-12-20, holding the scoreboard and stats back that long;
cut short, the next round ranks again and the scoreboard and stats come
first. A failure backs its dataset off
exponentially from its interval (at most 10 minutes; a plan without the
endpoint waits 6 hours) while other datasets go on; a rate-limited response
also pauses the league for a minute. Backoff, cursors and last runs are kept
per league and dataset in `sports_feed_status`; the games row's last success
is the ticker's freshness.

## Season averages

Owner decision, 2026-11-24. Before kickoff every player is on 0, so the
player picker ranks ties by each player's per-game average this season and
shows it beside the player ("avg 24.3"). It never sets a line or target: those
come only from prop lines (owner decision, 2026-12-23; domain rules, "Sports
bet rules"). Every minute, ranked as work that can wait an hour (so
live data comes first), one request fetches up to 100 players on teams
with a game in the next day whose averages are missing or a day old:
`/nfl/v1/season_stats` (All-Star; totals divided by games played) or
`/nba/v1/season_averages/general` (it may need a higher plan: a 401 or 403
backs NBA averages off for 6 hours, and the picker ranks by position
alone). They're stored in `player_season_averages` in the modes' stat
keys and returned as `averages` on `GET /games/{id}/players`. Players the
provider has nothing for are marked checked, so they aren't asked for again
that day. Dev games have no averages. In code: `sports/SeasonAverage`,
`SeasonAveragesJob`.

## Canonical stats

Modes read only these keys, never provider fields. The provider-to-canonical
mapping is in `sports/StatLine.java`, and each new provider maps into the
same keys.

Labels never shorten to "pts" or say plain "Points", so a game stat
doesn't read like the app's own points ("6.00 pts" is always a wager).

| League | Key | Label | From the provider |
|---|---|---|---|
| NBA | `points` | Points Scored | `pts` |
| NBA | `rebounds` | Rebounds | `reb` |
| NBA | `assists` | Assists | `ast` |
| NBA | `threes` | Threes Made | `fg3m` |
| NBA | `stocks` | Steals + Blocks | `stl` + `blk` |
| NFL | `passing_yards` | Passing Yards | `passing_yards` |
| NFL | `rushing_yards` | Rushing Yards | `rushing_yards` |
| NFL | `receiving_yards` | Receiving Yards | `receiving_yards` |
| NFL | `receptions` | Receptions | `receptions` |
| NFL | `field_goals`, `extra_points` | Not offered; Next Score's team totals | `field_goals_made`, `extra_points_made` |
| NBA | `twos`, `free_throws` | Not offered; Next Score's team totals | `fgm` minus `fg3m`, `ftm` |
| NFL | `touchdowns` | Touchdowns | `rushing_touchdowns` + `receiving_touchdowns` + `kick_return_touchdowns` + `punt_return_touchdowns` + `fumbles_touchdowns` + `interception_touchdowns` |

Rules every mode can rely on:

- **Whole numbers.** Missing or `null` counts as 0. Yards can be negative
  (a loss).
- **Played.** An NBA player played if their minutes include any non-zero
  digit. An NFL player played if the provider lists a row for them (it lists
  only players who did something). A player-prop bet on someone who didn't
  play washes.
- **Touchdowns are every touchdown the player scored** (owner decision,
  2026-11-15): rushing, receiving, kick and punt returns, fumble recoveries and
  interceptions. Passing touchdowns count for the receiver, not the passer.
  The feed shows a fumbled kick or punt returned for a score as both a return
  and a fumble touchdown, so a player's return and fumble touchdowns count as
  the larger of the two, not the sum (owner decision, 2026-12-19; seen in 1
  of 15 finals on 2026-12-19).
- **Whole game.** Totals cover the whole game. Whether overtime counts is the
  proposer's choice per bet. The stats endpoint doesn't split overtime out,
  so player-prop bets that exclude overtime need a cutoff snapshot (see
  history below).

## Storage

| Table | What it holds |
|---|---|
| `players` | One row per league player: `id` is `NBA-<provider id>` or `NFL-<provider id>`, plus name, position, team and whether they're on the active list. |
| `player_game_stats` | Each player's current whole-game line per game: canonical `stats` (JSON), `played`, `observed_at`. |
| `player_stat_snapshots` | One row per observed change to a line, never updated or deleted. King Of The Hill reads it to find who crossed a target first; an overtime cutoff reads the last snapshot before overtime began. |
| `sports_feed_status` | Per league and dataset: last run, success and failure, backoff, and the players refresh's cursor and cycle. |
| `game_observations` | Each fetch that saw a game while it could move, kept 7 days; sports bets count from the first one after their start. |
| `plays` | Each game's play-by-play, one row per play in order (NBA play number, NFL play id); a revised play is updated in place with a revision count. Participants are our player ids. |
| `game_lines` | The median sportsbook line per game and market (home spread, total), one row per change, with the number of sources and the newest one's time. No source names, links, odds or prices. |
| `player_prop_lines` | The same median history per game, player and stat (over/under lines). |
| `player_injuries` | Each player's current injury report: Out, Doubtful, Questionable or Probable, a short note, a return date (NBA) and report time (NFL). |

`sports.MarketLines` reads the latest median for a game's spread or total, or a
player's stat, only while it's fresh (newest source within 2 minutes in a live
game, an hour before one); the bets module's draft turns it into the suggested
line (domain rules, "Sports bet rules"). Prop lines exist for every bet stat
except NFL touchdowns, which only have "anytime" markets, so their suggestion
starts with no line (prop types checked against live responses, 2026-12-19).

Raw responses are also saved as files, in development only, under
`recordings/sports/<league>/<date>/`. They're used for replay and test
fixtures, and are never read by the running app.

## Nicknames

The bet box ([Bet box](/reference/domain-rules#bet-box)) reads "Ant over 26.5"
or "Wolves -3". The file `backend/app/src/main/resources/sports/nicknames.json`
lists what people type for players and teams besides their real names:

```json
{
  "players": { "NBA-<provider id>": ["Ant", "Ant-Man"] },
  "teams":   { "NBA:MIN": ["Wolves"], "NFL:SF": ["Niners"] }
}
```

Players are keyed by `players.id`, teams by league and abbreviation (DEN and
LAC are in both leagues). Full names, first names and last names are matched
already, so they don't belong in the file.

**Refreshing it:** the owner does this by hand, about twice a season. Paste the
prompt in `backend/app/src/main/resources/sports/nicknames-prompt.md` into
any chatbot, followed by the roster that `scripts/nickname-roster.sh` prints
(active players who can take a bet as `id, name, team`, then the teams as
`LEAGUE:ABBR, name`; it reads the running dev stack's database, or pass
another stack's Compose and env files), then save the answer over the file
and commit it. There's no code to change; the server reads the file at
start (`betbox.Nicknames`). The answer can be sloppy: when loading
the file, the server skips aliases that only repeat a real name and aliases
that two players share. A player missing from the file is still matched by
name. To fix a single alias, edit the JSON.

## Bet box phrases

What bet words mean, read by code before any model
(`backend/app/src/main/resources/sports/phrases.json`, `betbox.Phrases`).
Each phrase lists what people type (`says`, whole words, any case;
punctuation is dropped, so "o/u" is "ou") and what it fixes: `modes` (best
first; the first whose player or game the message names), a `stat`, a `line`
(a number the message states still wins) and the `note` the Preview shows.

```json
{ "says": ["moneyline", "ml", "to win"], "modes": ["spreads"], "line": 0,
  "note": "Moneyline: a 0-point spread, so a tie washes." }
```

`ignore` lists words that never change a bet ("the", "this", "tonight"): a
message of only names, phrases and these is read by code alone, with no model
call. Don't put meaning words there ("game", "first", "half", "not").

`headline-stats.json` is the stat a player named alone is bet on, by league
and position, best first (`*` is every other position); the first with a
published line wins.

Edit both by hand and commit; the server reads them at start. `PhrasesTest`
fails on a mode or stat that doesn't exist, a phrase listed twice, or a line
without a mode or note. Your marks on the [Bet log](/admin#bet-log) become
eval cases (`backend/app/src/test/resources/betbox/evals`, `beta1` is the
first beta day) that check a change against them.

## Live updates and corrections

- Lines change during the game; each change writes a snapshot.
- Lines can also change **after Final**. The provider corrects stats for a
  while, so finished games are re-read every 15 minutes for three hours after Final. Score
  bets wait 20 minutes after Final before settling, and player modes should do
  the same. A correction after a bet settled doesn't change it; the host can
  override if needed.
- A player missing from a later response keeps their last line. Rows aren't
  deleted.

## Samples

Saved responses live in `dev/sports/samples/` (git-ignored, so on your
machine only). Trimmed fixtures in
`backend/app/src/test/resources/fixtures/balldontlie/`, one per dataset
(games, stats, box scores, plays, odds, player props, injuries), are checked
against the provider's OpenAPI specs and through our parsers by
`ProviderContractTest`.

Two behaviors the settlement rules rely on can't be seen in the trimmed
fixtures, so `scripts/check-feed-recordings.py` checks them against the dev
backend's recordings (written while it polls with a key):

- **End-of-period labels:** for every period change in a live game, the last
  clock label before it (NBA `time`, NFL `status`) and whether
  `GameLookup.Moment.endOfPeriod` recognizes it. The overtime break and
  "result already decided" rules depend on it.
- **Player totals against the scoreboard:** each stats or box-score
  response's per-team player points against the score in the same response.
  Player-judged bets start counting only from a response that matches.

An NBA row, trimmed:

```json
{ "min": "25:52", "pts": 14, "reb": 1, "ast": 5, "fg3m": 3, "stl": 0, "blk": 1,
  "player": { "id": …, "first_name": "…", "last_name": "…" },
  "team": { "abbreviation": "…" }, "game": { "id": 21718092 } }
```

It maps to `{"points": 14, "rebounds": 1, "assists": 5, "threes": 3, "stocks": 1}`,
with `played: true`.

An NFL row, trimmed. The provider sends `null` for anything not recorded:

```json
{ "rushing_yards": null, "receiving_yards": 54, "receptions": 4,
  "rushing_touchdowns": null, "receiving_touchdowns": 1,
  "player": { "id": 13878820, "first_name": "Kain", "last_name": "…" },
  "game": { "id": 1392352 } }
```

It maps to `receiving_yards: 54`, `receptions: 4` and `touchdowns: 1`, with
everything else 0.

## How the modes read it

Every player in a bet comes from the bet's game. The
proposal sheet lists the game's players with their position and current
number, sorted by position, then team and name (`GET /games/{id}/players`:
both teams' active players plus anyone in the game's stats; the order is
`sports/roster-order.ts` in the client). The server builds the question and choices from the stored
players; two players with the same name are told apart by team.

| Mode | Choices | Settles | Washes |
|---|---|---|---|
| Player Props | Over / Under the line | After Final plus the 20-minute grace | The line must start above the player's number, and passing it before lock washes; push on a whole line; didn't play |
| King Of The Hill | The two players, then Neither (each with their target when the targets differ, and their stat too when the stats differ) | As soon as someone reaches their own target in their own stat (mid-game); Neither after Final plus the grace | Each target must start above its player's number; reaching it before lock washes; both reaching theirs in the same update when the plays can't order them (see below); didn't play (for Neither) |
| Next Score | Away big, away small, home big, home small (NFL touchdown and field goal, NBA 3 and 2), No more scores | When the first such score after the bet's start (a moment after lock) shows in the plays, or, without a play to read, in the team totals (and they explain the score); No more scores after Final plus the grace | On team totals only: two different scores first seen together; stats behind the score at the start while the score moves again; totals that still don't explain the score after the grace (see below) |

**Overtime counts** off: values are the last observed before the game was
first seen in overtime, and a target reached in overtime doesn't count.

**King Of The Hill ties** (owner decision, 2026-12-19). When both players
first reach their targets in the same stats update, the play-by-play tells who
got there first, for NBA points and threes only: each player's count from
scoring plays (the scorer is a scoring play's first participant; a play adds
its points, or 1 to threes when it scored 3), and the earlier play reaching the
target wins. Each count must reach what that stats update showed, so no basket
the stats saw is missing from the plays; until then the bet waits up to two
minutes from the update, then washes ("Both reached it in the same update").
Other stats, every NFL stat and plans without play-by-play keep update timing.
With Overtime counts off, overtime plays don't count. Update order alone
decides when the players reach their targets in different updates.

Code: `bets/PlayerPropsMode`, `bets/KingOfTheHillMode` (shared parts in `bets/PlayerMode`),
`bets/NextScoreMode` and `bets/NextScoreOutcome`, `bets/PlayerLockRules`, `sports/GameTimeline`,
`sports/PlayerStatsLookup`.

## Next Score from plays

Implemented (owner decisions, 2026-12-19). Where the league's plan has
play-by-play (GOAT), Next Score reads the order of scores from the plays,
each carrying both teams' scores after it. Team totals (next section) are the
fallback, and the only source on plans without plays.

- **Baseline.** The score the feed showed by the bet's start, on the
  scoreboard or in a play seen by then, whichever is higher for each team. A
  play first seen after the start whose points the scoreboard already showed
  (a lagging play) is part of the baseline, so it doesn't count.
- **Next score.** The first play after the baseline that moves a score decides
  it, by how much that team's score moved: NFL 6 to 8 a touchdown (any kind,
  its extra point or try included or not), 3 a field goal; NBA 3 or 2. Plays
  moving a score by 1 or 2 (free throws, extra points, two-point tries,
  safeties) are skipped and the next one decides. Plays never wash for two
  quick scores: their order is exact.
- **No more scores** after Final plus the grace period, once the plays have
  caught up with the score and none counted.
- **Plays behind the score.** When the scoreboard shows a score the plays don't
  have yet, the bet waits up to two minutes from when the scoreboard showed it
  (`SportsOutcome.PLAY_LAG`), then team totals decide. A play that arrives
  later still decides if team totals haven't.
- **Plays that don't read as one score** fall back to team totals: both teams'
  scores moving in one play, a score going down, a jump no single play makes,
  or a play whose points were partly in the baseline.
- **Revised plays.** A result settles when its play is seen and stands if the
  provider later revises the play (a review, a correction); the host can
  override.

Code: `NextScoreOutcome.fromPlays`, with plays from `GameTimeline.plays()`
(`sports/PlayerStatsLookup.plays`).

## Next Score from team totals

Implemented (owner decisions, 2026-11-15; teams and the NBA added 2026-11-21).
On plans with play-by-play this is the fallback described above.
Score jumps alone can't tell some plays apart. In the NFL, a safety, a
two-point conversion and a defensive two-point return all add 2; in the NBA,
two free throws add 2 like a basket. Two scores between updates are
unreadable either way. So Next Score reads **what** scored, and for which
team, from team totals of player stats, and uses the score to check them.

- **Choices**, away team first:
  - NFL: `<away> touchdown`, `<away> field goal`, `<home> touchdown`,
    `<home> field goal`, No more scores. Safeties and every other 2-point play
    don't count.
  - NBA: `<away> 3`, `<away> 2`, `<home> 3`, `<home> 2`, No more scores. Free
    throws don't count.
- **Team totals.** For each team in the game, sum over its players' lines:
  - NFL: `touchdowns` (every type), `field_goals` (`field_goals_made`) and
    `extra_points` (`extra_points_made`);
  - NBA: `threes` (`fg3m`), `twos` (`fgm` minus `fg3m`) and `free_throws`
    (`ftm`).

  The scoring keys that aren't offered as bet stats are canonical but hidden
  (`StatLine.SCORING`). A player without a line counts as 0.
  `PlayerStatsLookup.scoringTotals` replays `player_stat_snapshots` to give
  the totals after every observation.
- **Explaining the score.**
  - NFL: the totals explain a team's score when the score minus 6 per
    touchdown, 3 per field goal and 1 per extra point is an even number from
    0 to 4. That leaves room for up to two 2-point plays, which the feed
    doesn't report.
  - NBA: 3, 2 and 1 per free throw must add up to the score exactly.
- **Baseline.** Taken at the bet's start, a moment after lock
  ([Live bets start after lock](/reference/domain-rules#live-bets-start-after-lock)),
  so a score the feed first shows just after lock doesn't count. The totals
  then must explain the score then. If the stats were behind, later
  observations may catch up while the score stands still. If the score moves
  again first, the bet washes.
- **Next score.** The first observation after the baseline where any of the
  four counts rises (either team's big or small score) decides it, once the
  latest totals explain the latest score (until then it waits). Everything
  else is skipped: extra points, two-point conversions, defensive returns,
  safeties, free throws, and an NFL try that lands after the start for a
  touchdown before it. Nothing by Final means No more scores, after the grace
  period.
- **Wash.** "Couldn't tell the scoring play" when two different counts first
  rise in the same observation, since their order is unknown. Two of the same
  kind for one team still decide it. It also washes when the totals still
  don't explain the score once the grace period has passed. The host can
  override.
  - NBA teams score about every 15 seconds, so two baskets often land between
    stats updates, and NBA Next Score on team totals washes far more often
    than the NFL's. The owner accepted that (2026-11-21); on plans with
    play-by-play, plays order those baskets instead. Short pick windows on live games
    help.

**Evidence.** In the 2026-11-15 NFL recordings (12 games), each player's
latest row gives team totals that match the score exactly for 20 of 24
teams. Three teams are off by exactly 2: two-point conversions or safeties,
which the feed doesn't report and Next Score skips. One team shows one
touchdown more than its score, likely a stale row after a stat correction.
That case is what the disagreement wash is for.

## Predict Drive from plays

Implemented (owner decisions, 2026-11-15, 2026-12-17, 2026-12-19 and 2026-12-21). **NFL
only**: an NFL drive lasts minutes, long enough to pick on, while NBA
possessions end faster than the feed updates. Read only from the
play-by-play, so only a plan with plays (GOAT) offers it; there's no
team-totals fallback, because team totals can't show a turnover on downs.

- **Question.** "AWY @ HOM: how does the next drive end?"
- **Choices.** Touchdown, Field goal, Punt, Turnover.
- **Which drive.** The first drive whose first play wasn't seen by the bet's
  start, whichever team has the ball: proposed before kickoff, the opening
  drive; at halftime, the second half's first; between drives, the next one to
  start; during a drive, the one after.
- **Start.** The bet counts from the first plays fetch after its start (lock
  plus the window) whose plays show the scoreboard's score then; plays behind
  the score could put a drive already under way after lock. None within two
  minutes washes ("Plays didn't match the score around lock").

**Drives.** Plays are read in game order. The team a play lists is the team
with the ball after it, as BallDontLie sends it: a kickoff or a punt lists the
receiver, an interception or a lost fumble the team that took the ball, a
score the scorer. So a play belongs to the drive of the team that had the ball
before it, and a kickoff starts the drive of the team it lists (after an
onside kick or a muffed return, the team that recovered; after a safety, the
free kick even when it's a punt). Only scrimmage plays and kicks count for
possession (rush, pass, sack, punt, field goal, fumble, interception,
touchdown, safety, kickoff); penalties, timeouts and period ends don't. Tries
after a touchdown (extra point, two-point conversion) are skipped. Checked
against every play of the eleven NFL games of 2026-12-20
(`PredictDriveRealGamesTest`).

**Kickoffs are the only boundary.** A kickoff that comes while a drive is
still open cuts it short: that's how the NFL starts each half and each
overtime, so no rule knows which periods make a half, and playoff overtime
(where a drive goes on from one overtime period into the next) needs no rule
of its own. The feed's "End of Half", "End of Regulation" and "End of Game"
plays clear who has the ball, and a play from scrimmage right after one (the
kickoff missing from the feed) ends the open drive as unreadable, whichever
team has the ball.

| The drive ends with | Outcome |
|---|---|
| The drive's team scoring 6 to 8 in one play (a kickoff returned for a touchdown included) | Touchdown |
| The drive's team scoring 3 | Field goal |
| A punt play (blocked or returned for a score too) | Punt |
| The other team scoring (a pick-six, a fumble return, a safety) | Turnover |
| A play that leaves the other team with the ball (an interception, a lost fumble, a missed or blocked field goal, a turnover on downs), or the other team with the ball without such a play | Turnover |

**Washes.**
- A kickoff or the game's end comes during the drive ("The half or game ended
  mid-drive").
- The game ends before the drive starts ("The game ended before the drive").
- The ending can't be read ("Couldn't tell how the drive ended"): a play that
  moves both scores, or by an amount no ending scores; points on a play that
  doesn't count for possession (a penalty) or for the kicking team on a
  kickoff (the scoring play went missing); the other team's play while the
  drive was open with nothing between showing the change, or a play from
  scrimmage right after a half's end (a missing kickoff).
  Each waits up to two minutes (`SportsOutcome.PLAY_LAG`) for the plays to be
  revised first. A scoreboard ahead of the plays isn't a wash: the bet waits
  for them.

**Live stats.** One line, the same for every viewer, worded by the server
(`PredictDriveMode.state`; Details, the proposal preview, and the proposal
form under the game). Before lock: "Covers the first drive to start after
picks lock. DET has the ball now." After lock: "Next drive after lock (DET has
the ball)", then "KC's drive, Q2, 5 plays", then "Ended: Punt" (or "Cut
short: the half or game ended", "Ended: couldn't tell how"). Nobody has the
ball between a score or a half's end and the kickoff. Once the bet is called,
the line is frozen with its result.

A result settles when its play is seen and stands if the provider later
revises the play; the host can override. The play-type words are checked
against a handful of recorded plays only; a GOAT game night's recordings are
the exit check (PENDING, Phase 3).

Code: `bets/PredictDriveMode` (`read`, `decide`, `state`), the start in
`SportsResolutionService.playsFrom` (`countingFrom` for live stats); tests in
`PredictDriveTest`, `PredictDriveRealGamesTest` and
`SportsBetIntegrationTest`.

## Testing player behavior

Dev scenario files and recorded chunks feed made-up or replayed games through
the same pipeline as live data, so you can check how a mode resolves without
waiting for a real game. The recorded chunks include full NBA and NFL games
with live player stats. See [Dev sports data](/dev-sports-data). The demo's
always-live games also have made-up box scores ([Demo world](/demo-data)).
