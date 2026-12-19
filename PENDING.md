# Pending (delete this file when everything here is done)

The working plan through the MVP and the Traction milestone, in phases. The
docs describe what's built and keep the long-term product ideas
(`docs/site/roadmap.md`, "Later"); near-term work and open decisions live
here. Background on the 2026-12-17 cost work (Kafka and Redis removed, events
on PostgreSQL NOTIFY, limit counters in an unlogged table, Home refresh every
5 s): `docs/site/limits-and-events.md`, ADR 0002 and 0003.

**Goal (owner, 2026-12-17):** grow traction, then possibly sell the app. The
docs say this neutrally (a Traction milestone, ready for a new operator).
That favors portable parts, transferable accounts, usage metrics and runbooks.

## Start here (next session, 2026-12-18)

Begin with Phase 1, item 1.1, on `prod-prep`. Commit each item on its own
and run its tests, then push `prod-prep` (owner, 2026-12-18). Don't push to
`main`.

- Ask the owner through AskUserQuestion when a choice is theirs. They read on
  their phone and can't smoke-test for a few hours, so leave UI checks for
  them and list what to check.
- A cloud session has no API keys (BallDontLie, OpenRouter), no local
  recordings and no `backend/.tools` JDK. Set up Java 21 as
  `docs/site/backend.md` describes. Build and test against the committed
  fixtures in `backend/app/src/test/resources/fixtures/balldontlie/`: one
  trimmed response per GOAT endpoint (box scores, plays, odds, player props,
  injuries, NFL roster), taken from the 2026-11-13 trial samples. The NFL
  player-props sample was empty, so that shape still needs a live fetch with
  the key.
- Integration tests need Docker (Testcontainers). If there isn't any, say so,
  and run the unit tests only.

## The phases

| Phase | What | When | Needs |
| --- | --- | --- | --- |
| 1 | Sports data foundation on GOAT | Before launch | — |
| 2 | Live and lines | Before launch | 1 |
| 3 | Play-by-play modes | Before launch | 1, 2.1 |
| 4 | Natural-language bet builder | Before launch | 2.1, 2.3 |
| 5 | MVP hardening and production | Before launch, once the features are in | 1 to 4 |
| 6 | Clean V1 and launch (`v1.0.0`) | Last before launch | 1 to 5 |
| 7 | Traction | After launch, ongoing | 6 |

Everything but Traction ships before launch (owner, 2026-12-18): every
table and rule change lands in V1 with no migrations, at the cost of a later
launch. Hardening comes after the features so the security review, UI
cleanup and production setup cover the finished app; the owner's accounts
and paperwork in Phase 5 (Google OAuth client, lawyer review) can start any
time, since they take calendar time. Phases 3 and 4 don't depend on each
other; Phase 3 goes first (owner, 2026-12-18). Phase 6 is the last pass before the first production deploy; after it,
every schema change is a forward-only migration. Each phase ends with its
exit check. Refactors that the 2026-12-18 audit proposed are marked
**Refactor**; each one is done in the phase that first needs it.

## Phase 1: Sports data foundation on GOAT (before launch)

**Goal:** GOAT data flows in, is stored and replayable, and the app feels
livelier, before the features that use it (Phases 2 and 3). The schema is still V1-only,
so the new tables go into `V1__baseline.sql` now (schema-change skill, wipe).

GOAT is bought for the NBA and the NFL (monthly, about $80/mo while both
seasons run). It's a flat price with no per-request cost. The cap is 600
requests a minute per league (owner, 2026-12-18), and the scheduler spends
half of each league's cap (1.2). Estimated peaks: a busy
NFL Sunday (about 9 games at once: stats every 5 s, plays every 10 s, odds
every 45 s) is about 170 requests a minute; a 12-game NBA night is about 90.
That's 15 to 30% of the cap. Docs: `player-stats.md` (Source and plan) and
ADR 0005 already say GOAT is bought and these features are planned.

### Decisions for sports on GOAT (2026-12-18; they apply to Phases 1, 4 and 5)

- **Build order (changed the same day):** everything, features included,
  before the MVP launch, so all of it lands in V1 with no migrations.
- **Suggested lines:** the median line across sportsbooks, with prediction
  markets (Kalshi, Polymarket) left out. Spreads and totals come from odds;
  player props from the median prop line, else today's season average. King
  Of The Hill targets keep the average (no market exists). Lines refresh live
  during games too; a delay of up to about a minute is fine.
- **Stale or missing line:** no prefill when the newest source is older than
  about 2 minutes in a live game or 1 hour before it. The field stays empty.
- **Where lines show:** prefilled in the propose form, labeled "Suggested
  line". Bet details show the "Projected line" (the suggested line when the
  bet was proposed) behind the (i) only, so nobody confuses it with the bet's
  own line. Never on game cards or tickets.
- **Whole-number lines with ties:** the form steps 0.5, so 221 and 221.5 are
  both allowed. An exact tie washes (the existing push rule). This replaces
  the 2026-11-22 rule that every line ends in .5.
- **Points language:** never book names, odds, prices, links or "Vegas" in
  the UI, API or stored tables. Source names and links exist only in raw dev
  recordings.
- **Storage:** median line history only: one row per game and market (and
  player and stat for props) each time the median moves. Raw responses still
  go to dev recordings for replay.
- **Polling:** about every 5 seconds during live games, replacing the
  per-game stats rotation. NBA: live box scores (every live game in one
  request). NFL: per-game stats, since there's no NFL live box-score
  endpoint. Dev keeps its slow defaults, since it shares the key's budget.
- **Resolution:** Next Score and King Of The Hill read play-by-play for the
  exact order of events, with today's stat totals as the fallback when plays
  lag. That means far fewer "Couldn't tell the scoring play" and
  same-update washes.
- **Predict Drive:** unblocked by play-by-play (turnovers on downs become
  visible).
- **Injuries:** a small "Out" or "Questionable" tag next to the player in the
  picker. Players are never hidden.
- **Backfill:** the current season only (games, stats and plays), for the
  admin explorer and season averages.
- **Billing:** monthly. The NFL drops to a lower plan from mid-February to
  August (saves about $240 to $280 a year), so the app must adapt when a
  league's plan changes.
- **Not planned:** a live play feed on tickets, a "Who wins" mode (spreads
  with a suggested line cover it), and past seasons.

### What the audit found (2026-12-18)

- `GamePoller` and `StatsPoller` each spend exactly one request per
  scheduled tick, with hand-coded priorities (live games, finished games, a
  1-in-4 share for player pages, then season averages). Right for All-Star's
  60 a minute, but it can't use GOAT's budget or add new datasets cleanly.
  Their backoff and refresh state lives in memory, so it's lost when the
  polling lease moves to another instance or the app restarts.
- `BallDontLieFeed` (352 lines) mixes HTTP, paging, recording, error mapping
  and parsing for every endpoint; six more endpoints there would make it
  unmanageable.
- Plays can only be fetched per game, as the whole game (`game_id` is
  required and there's no since-cursor): about 600 rows per NBA game each
  time. Ingest must insert only new plays and notice revised ones (reviews,
  corrections), and the dev recorder must not save the same 600 rows every
  few seconds.
- The NFL has no live box-score endpoint (the NBA has
  `/nba/v1/box_scores/live`), so NFL live stats stay per game. NBA odds
  are on `/nba/v2/odds` and `/nba/v2/odds/player_props`; the NFL's on
  `/nfl/v1/odds…`. NFL injuries also have `player_designations`. The saved
  specs are from 2026-11-14.
- Dev replay (`devdata`) writes straight into the ingest classes
  (`GameSync`, `StatsSync`), not through the feed. That's the right seam:
  plays, lines and injuries get matching ingest classes, and scenarios can
  script them.

### Work

- [x] **1.1 Refactor: split the BallDontLie client** (done 2026-12-18).
  `BallDontLieClient` (HTTP, key, cursor paging capped at 5 pages, 401/403/429
  as `FeedUnavailable`, recording) and one `BallDontLie*` class per dataset
  behind its own interface (`GameFeed`, `PlayerStatsFeed`, `PlayerFeed`,
  `SeasonAverageFeed`, `LiveBoxScoreFeed`, `PlayFeed`, `LineFeed`,
  `PropLineFeed`, `InjuryFeed`), each with a static `parse` for replay and a
  fixture test in `ProviderContractTest`. New records: `FeedPlay`,
  `FeedGameLine`, `FeedPropLine`, `FeedInjury`. Parsers drop odds, prices,
  source names, links and prediction markets (Kalshi, Polymarket); props keep
  only over/under lines on canonical stats; injuries map to Out, Doubtful,
  Questionable, Probable ("Available" is skipped). The new datasets aren't
  polled yet (1.2, 1.4). Check with the key in 1.6: the odds endpoints'
  `game_ids` parameter (the spec has no `[]`), the NFL prop type names, and
  whether NBA props have a steals-plus-blocks type (`stocks` has none, so it
  keeps the season average). The NBA spec deviations found in the samples
  are listed in `ProviderContractTest`.
- [x] **1.2 Refactor: plan profiles and a feed scheduler** (done 2026-12-18;
  V1 edit, wipe the dev database).
  - `PVPICKS_BALLDONTLIE_PLAN_NBA` and `_NFL` (`FREE`, `ALL_STAR`, `GOAT`;
    default `GOAT` in dev and prod) pick a `SportsPlan`: cap, datasets, live
    cadences (GOAT 5 s, All-Star 15 s). `SportsPlans.offers(league, dataset)`
    is the hook for hiding GOAT-only modes (none exist yet).
  - `FeedScheduler` (every 2 s, `sports.feed` lease) replaces `GamePoller`
    and `StatsPoller`: jobs per dataset (`GamesJob`, `StatsJob`,
    `PlayersJob`, `SeasonAveragesJob`) list due work, served most-late first
    while the league's `FeedBudget` token bucket allows (half the cap, or
    `PVPICKS_SPORTS_BUDGET_PER_MINUTE`; dev 5).
  - `sports_feed_status` is one row per league and dataset (last run,
    success, failure, failures, retry, cursor, refresh cycle);
    `games.stats_fetched_at` replaces the in-memory round-robin.
  - Lock delay: `SportsPlans.liveRefresh()` times the multiplier, now 3 in
    production (GOAT 15 s, as before; 45 s on All-Star). Docs updated
    (`player-stats.md`, `backend.md`, `performance.md`,
    `limits-and-events.md`, `domain-rules.md`, ADR 0004 and 0005).
  - 1.4 adds jobs for box scores, plays, lines, props and injuries; NBA live
    stats then come from live box scores.
  - Security review (2026-12-18): production refuses a window after lock
    under 15 s for its plans and budget; a players refresh stuck over an hour
    is dropped and backs off. The `sports.feed` lease now covers a round for
    up to 30 s, so a slow round can't overlap one on another instance.
- [x] **1.2b Wait for fresh data after lock** (owner chose, 2026-12-18):
  resolution still trusts the last observation before a bet's start, so a
  429 pause or backoff can stretch the real lag past the window. Keep a bet
  waiting until the feed has seen its game after the start, take baselines
  from that first observation, and wash if it never comes. Fairness review
  and a domain-rules update.
  - Done: `game_observations` notes each fetch that saw a game while it can
    move (kept 7 days); a bet counts from the first scoreboard fetch after its
    start, plus the first stats fetch for stat-judged modes. 1.4's box-score
    job must note `stats` fetches too when NBA live stats move there.
  - Fairness review (owner chose fixes): (a) a stats fetch after the start
    was trusted even if its box score lagged the scoreboard. Done: Player
    Props and King Of The Hill count from the first stats fetch whose team
    totals explain the score, within 2 minutes of the start, else wash
    ("Stats didn't match the score around lock"). Check in 1.6 with the key
    that live box-score team totals do match the scoreboard. (b) Older gap:
    with Overtime counts off, a bet can lock in the break after a tied
    regulation, when the result is already sure. Done: a clock run out on
    the fourth quarter (or an overtime, one side ahead) counts as over;
    proposals are refused and such bets wash. (c) Low: stats for
    a final game are refetched only within 6 h of the scheduled start, so a
    long delay can leave a stat bet waiting to the 48 h wash; measure from
    `final_at`.
- [x] **1.3 Schema (V1):** (tables in V1; DemoReset keeps them)
  - `plays`: game, provider order, period, clock, type, text, scoring flag,
    score value, score after, team, participants (player ids), wallclock,
    first and last seen; unique on (game, order). A revised play updates in
    place and keeps a revision count.
  - `game_lines`: median history per game and market (spread as the home
    line, total), with the number of sources and the newest source time (for
    the staleness rule), one row each time the median changes. Sportsbooks
    only; no source names or links.
  - `player_prop_lines`: the same per game, player and stat.
  - `player_injuries`: player, status (out, doubtful, questionable,
    probable), short note, updated at.
  - Bets need no change: the projected line goes in `config` (Phase 2).
- [x] **1.4 Ingest:** (done: `BoxScoresJob`, `PlaysJob`, `LinesJob`,
  `PropsJob`, `InjuriesJob`, `BackfillJob` (spare budget only), with
  `PlaySync`, `LineSync`, `InjurySync`; all unverified against the live
  provider until 1.6)
  - Live stats about every 5 s: NBA live box scores in one request for all
    live games; NFL per game. `StatsSync` keeps writing
    `player_stat_snapshots` only on change.
  - Plays for live games about every 5 to 10 s, and once more within 6
    hours of Final for corrections.
  - Odds and props: every few minutes before games, about every 30 to 60 s
    live. Map each provider stat name to the canonical stat keys
    (`player-stats.md`, Canonical stats) and drop stats no mode uses.
  - Injuries and designations: a few times a day, and an hour before each
    game.
  - Current-season backfill of games, stats and plays, resumable, in the
    scheduler's spare budget (this replaces the old historic-backfill item).
- [x] **1.5 Dev data:** ingest classes for plays, lines and injuries that
  dev sources use too; scenario files can script plays, lines and injury
  tags; recorded chunks replay them. The feed recorder skips a response
  identical to the last one for the same request (plays and odds repeat a
  lot).
- [x] **1.6 Specs and contract tests:** `ProviderContractTest` checks every
  GOAT fixture against the saved spec and through its parser.
  `scripts/check-feed-recordings.py` checks end-of-period labels and player
  totals against the scoreboard in recordings. **Still needs the key**
  (on the first live NBA night and NFL Sunday with the dev backend recording):
  run the script and fix `GameLookup.Moment.endOfPeriod` if a label shows
  `?`, or the stats match if totals routinely disagree mid-game; download
  fresh provider specs (`backend/api/providers/balldontlie/`) and record
  the NFL player-props fixture (ADR 0005 pattern).
- [x] **1.7 Admin sports explorer:** read-only plays and line-history tabs
  per game, to check the data before any feature uses it.
- [x] **1.8 Docs:** `player-stats.md` (sources, polling, storage, budget),
  `dev-sports-data.md`, `limits-and-events.md` if load changes, ADR 0005
  marked implemented, `architecture.md` for the new classes.

**Exit check:** with the prod config, a full NBA night and an NFL Sunday
are stored (plays, lines, injuries, 5 s stats) within the budget, the
explorer shows them, a dev scenario scripts each dataset, and the backend
suite passes.

## Phase 2: Live and lines (before launch)

**Goal:** suggested lines in the form, whole-number lines, injury tags, and
tickets that update as fast as the feed.

- [x] **2.1 Refactor: server-owned sports drafts.** Done 2026-12-19:
  `bets.SportsDraftService` works out the question and choices, problems
  (each with its field), each number's range and step, the player count and
  the suggested line or targets; `GET /modes/{mode}/draft` (300 a minute)
  serves it to the propose form, and `SportsProposalService` checks with the
  same code. The client's rule copies are gone (`sports-model.ts` keeps the
  game list and `snapTo`). The suggestion's freshness comes with 2.3, which
  adds the lines it would describe; the bet box (Phase 4) reuses the service.
- [x] **2.2 Whole-number lines.** Done 2026-12-19: Totals, Spreads and
  Player Props lines go in steps of 0.5 (the draft's rule; suggested lines
  still end in .5), and an exact final number pushes, which washes. A 0
  spread reads "Who wins, HOM or AWY?". The live widgets show it: the
  Spreads arrows have an even state, and a whole line needs one more to pass.
  The lock washes already counted a number at the line as reached. Fairness
  checked by hand (the reviewer agents weren't available): a push refunds
  every pick, and every picker sees the line.
- [x] **2.3 Suggested and projected lines.** Done 2026-12-19:
  `sports.MarketLines` serves the fresh median (2 min live, 1 h pregame); the
  draft rounds it onto the 0.5 grid (halfway to the .5) and raises it above
  what's happened. Without one, Totals and Spreads wait for the proposer
  ("Set a line", the slider at a typical line; owner, 2026-12-19) and Player
  Props falls back to the season average. Only a line from sportsbooks is
  stored as `config.projectedLine` and shown in Details (owner, 2026-12-19).
  The tags read "Suggested" and "Season avg". Copy checked by hand (the
  copy-reviewer agent wasn't available).
- [x] **2.4 Injury tags.** Done 2026-12-19: `GET /games/{id}/players`
  carries each player's injury status, and the picker tags them (Out and
  Doubtful in red, Questionable and Probable muted). Nobody is hidden.
- [x] **2.5 Live updates by event:**
  1. Ingest emits a per-game change event (ids only) after commit.
  2. Sports resolution runs for that game's pending bets from a
     `CommittedEvent` listener on the instance holding the lease; the
     30-second scan becomes a slow sweep for time-driven cases and missed
     events.
  3. A realtime `game.changed` (in `realtime.schema.json`) invalidates live
     tickets and bet live stats, replacing the 15-second `/bets/{id}/live`
     poll (about 20 requests a minute per Home viewer) with a slow backstop.
- [x] **2.6 NFL off-season:** the NFL drops to Free the day after the Super
  Bowl and back to GOAT the week before the regular season (owner,
  2026-12-19), by hand with the runbook in Production. Modes a league's plan
  can't settle are hidden for its games and refused, and each league has its
  own window after lock.

**Exit check:** a proposal on a live game opens with a fresh suggested line,
whole lines push correctly, tickets move within seconds of the feed, and no
client code re-derives a sports rule.

## Phase 3: Play-by-play modes (before launch)

- [x] **3.1 Refactor: a `SportsMode` registry and a game timeline.**
  - Each sports mode is one class (like `CardGameMode` for card games) that
    owns its terms (parse and validate), question and choices, live
    progress and outcome. That replaces the string `switch`es spread over
    `SportsOutcome`, `PlayerOutcome`, `NextScoreOutcome` and
    `SportsProposalService`, and the ever-growing `SportsOutcome.Terms`
    record. Adding Predict Drive becomes one class.
  - A `GameTimeline` gives outcomes an ordered list of events (scores and
    stat increments with the player and team), built from plays, and from
    score and stat snapshots when plays lag or are missing. Outcomes read
    the timeline instead of querying stats directly.
  - Done: the five modes are classes in `SportsModes`, and outcomes read a
    `GameTimeline` built from the score and stat snapshots, with no change
    in behaviour. Plays join the timeline in 3.2, along with their first use.
- [x] **3.2 Next Score and King Of The Hill on the timeline:** the exact
  order of events, so far fewer "Couldn't tell the scoring play" and
  "same update" washes. Rewrite their edge-case tables in
  `reference/domain-rules.md` (revised plays, plays that lag the score) and
  run the fairness-auditor.
  - Done: Next Score reads plays first (team totals after two minutes
    without the play, or for a play that doesn't read as one score), and
    King Of The Hill's same-update ties go to the earlier play for NBA
    points and threes. Dev scenarios script the plays. Fairness reviewed by
    hand (the reviewer agents weren't available): plays seen by the start
    count as before, as the scoreboard does, so no one gains from a faster
    picture, and nothing depends on a side or the proposer.
  - Still open: the exit check on replayed GOAT recordings (owner records).
- [x] **3.3 Predict Drive:** finish it on play-by-play (turnovers on downs are
  visible) and remove "Coming soon".
  - Done: `PredictDriveMode` (NFL, GOAT only) reads drives from the plays
    (possession from each play's team, kickoffs start the receiver's drive,
    tries skipped) and covers the first drive that starts after the bet's
    start. The start waits for a plays fetch whose plays show the
    scoreboard's score (plays fetches are now noted in `game_observations`).
    Washes per the decisions below; a punt blocked or returned for a score
    is still Punt. New dev scenario `nfl-drives`; demo bots propose it. The
    propose sheet now starts a mode limited to fewer leagues on one it's
    offered in (it used to start on NBA). There was no "Coming soon" left
    in the code.
  - Still open: the NFL play-type words are checked against five fixture
    plays only; confirm them on the owner's GOAT recordings (exit check).

Owner decisions (2026-12-19):
- **Play lag:** when the score moves before its play arrives, a bet waits up
  to 2 minutes for the play, then falls back to the snapshot logic.
- **King Of The Hill on plays:** NBA scoring stats only (points, threes, from
  scoring plays). Other stats and every NFL stat keep snapshot timing.
- **Revised plays:** a result settles when its play is seen and stands; the
  host's override covers a reversed call.
- **Predict Drive:** four choices, Touchdown, Field goal, Punt, Turnover
  (interceptions, lost fumbles, turnovers on downs, missed and blocked field
  goals, safeties). A half or game ending mid-drive washes. A bet that locks
  between drives follows the next drive (a kickoff returned for a touchdown
  is that drive's Touchdown). Open pregame too, where it covers the opening
  drive.
- **Predict Drive, more (2026-12-19):** when the plays can't tell how the
  drive ended (an unrecognized play, or its last play still missing), wait
  up to 2 minutes, then wash ("Couldn't tell how the drive ended"). After an
  onside kick the kicking team recovers, the bet follows whoever has the
  ball next. Offered only while the NFL plan has play-by-play (GOAT); no
  team-totals fallback.
- **Recordings:** the owner records a GOAT game night locally and cuts chunks;
  until then, dev scenarios with scripted plays stand in.

**Exit check:** replayed recordings of past games resolve every Next Score
and King Of The Hill bet that washed under the old logic, except true ties.

## Phase 4: Natural-language bet builder (before launch)

A player types "Curry over 4.5 threes, 2 pts" in a text box at the top of the
Propose sheet and lands on the Preview, filled in. There's no confirm step and
no chat: the Preview is the check, and Back opens the filled-in setup.

**Depends on Phase 2:** the draft endpoint builds on the server-side
`SportsDraft` service (2.1), and a missing line takes the suggested line
(2.3). Phases 3 and 4 don't depend on each other: swap them if the bet box
matters more than play-by-play.

**Prototype:** `prototypes/nl-mode-config` (Flask, not production code). The
owner will hand it to a fresh session to reimplement in the app: a React
client, with the server owning every rule as always. Its README is the spec
and its evals are the acceptance tests. The pipeline split is the part to
keep: code finds the candidate values, the models only choose among them, and
code checks every result. The prototype's rule checks are a copy; the real
draft endpoint uses the backend's own checks.

### Decided (2026-12-18), built in the prototype

- **Models:** Jev (TypeSafe, `typesafe/jev-1.14` via OpenRouter, $0.042 per
  million input tokens, output free) routes and fills every field by choosing
  among values code found in the message. DeepSeek V3.2 via OpenRouter (no
  data collection) writes only custom-question wording. About $0.0002 a
  message. Bedrock was dropped (quotas at 0).
- **Landings:** the Preview when every field is known; the mode's setup,
  prefilled, when something is missing, refused or unsure; a prefilled U2Pick
  when no mode fits (hosts settle by default). When two modes are close, the
  setup opens on the likelier one with a one-row switch to the other, both
  prefilled.
- **No follow-up questions, ever.** A vague message lands on the prefilled
  setup with the missing fields marked; the form is the question. The two-mode
  switch is the only "did you mean", and it's part of the setup.
- **English only.** Other languages are out of scope and may land on a setup
  or a custom question.
- **Defaults:** no wager said means the player's last wager with points at
  the table, else 1 point; "4fun" is a wager of 0. A wager the message states
  but nobody could read never takes the default. Money slang ("$5", "5
  bucks") reads as points, and replies only say points. A spoken window snaps to the nearest offered
  tab; with none, the window is 1 minute. Messages over 1,000 characters are
  refused.
- **Lines (changed 2026-12-18 with GOAT):** a whole-number line stays whole
  ("over 225" is 225, a tie washes), replacing the prototype's round-up to .5.
  A spread, total or prop with no line said takes the suggested line
  (Phase 2) and still opens the Preview.
- **Toasts for the bet box's notes:** "Using the suggested line", "Add the
  game", "Check the options" and the like show as toasts, not text on the
  page. The setup also marks the field to fill.
- **Routing leans toward real modes** over U2Pick for near fits (one team's
  total, two-part bets); revisit when modes are added.
- **Ambiguous names and cities** ("Brown", "LA +3.5"): pick the likeliest and
  show the Preview (the owner prefers fewer taps; Send is the check).
- **Off-slate bets** (Duke vs UNC, a matchup not on the slate) become clean
  custom questions, and may open the Preview.
- **Code rules:** a team named after "vs", "against" or "@" that isn't in the
  picked game, or that doesn't play the other team named, opens the setup;
  giving or getting points with no over/under word counts as a spread; a
  custom question reaches the Preview only with Yes/No or options from the
  message.
- **Rate limits:** 6 messages a minute (room for typo retries) and 60 a day
  per person, which bounds model cost to about $0.012 a person a day. The
  message gives the retry time and points to the mode list.
- **Steering dropdowns** above the box, each defaulting to "any": league,
  mode and pick window (league and mode are the pipeline's hardest calls; the
  window is rarely written). A chosen mode wins over routing (the input guard
  still runs). A league leaves only its games and hides card games (picking a
  card game sets the league back to "any"). A chosen window wins over the
  message, with a note.
- **An (i) button** beside the box opens five tips (wording in the
  prototype's `templates/index.html`). They must match the server's real
  defaults.
- **Nickname table** (Ant, Joker, SGA, Wolves), made by pasting a prompt and
  the roster into any chatbot. The owner refreshes it by hand about twice a
  season. It's used right away and can be edited any time. Aliases that repeat
  a real name or that two players share are skipped when loading.

### To do when it's built for real

Server:

- [ ] A draft endpoint (never creates a bet) that uses the table's real
  games, rosters and settings, built on `SportsDraft` (2.1) so the typed bet,
  the form and the final proposal share one set of rules. Modes and leagues the host turned off are
  never routed to, and the mode dropdown lists only what the table offers.
- [ ] The nickname file next to the roster:
  `backend/app/src/main/resources/sports/nicknames.json` and
  `nicknames-prompt.md`, keyed by `players.id` and `LEAGUE:ABBR`. Then mark
  the Nicknames section of `docs/site/player-stats.md` as built.
- [ ] Ask the game pick in the same Jev request as routing (one round trip
  fewer on every sports bet).
- [ ] Retry, then a fallback model, when the custom-question wording comes
  back empty.
- [ ] Rate limits per account (6 a minute, 60 a day), with the retry time in
  the message.
- [ ] The live-game fairness rule for fallback custom questions that hosts
  settle (still to design).

Client:

- [ ] The text box at the top of the Propose sheet, the three dropdowns, the
  (i) tips, the two-mode switch on the setup, and a visible "thinking" state
  (custom questions take 3 to 5 seconds).

Data and privacy:

- [ ] **Bet entry log, a new admin tab:** every message with its result
  (landing, mode, filled fields, the switch) and what the player did next
  (sent as is, edited then sent, backed out). It's the source of real test
  cases: mark rows good or wrong and export them to the eval format. Needs a
  retention limit (say 90 days), no emails in the log, and log reads recorded
  like admin chat reads.
- [ ] Turn real, anonymized messages from the log into a blind eval set that
  nobody tunes on.
- [ ] Privacy policy lines: player text goes to Jev (TypeSafe) and DeepSeek
  through OpenRouter, and the bet entry log keeps it for the retention period.

### Accepted drawbacks (not bugs to chase)

- **Not deterministic.** The same message can land differently from one try
  to the next: in the final blind runs about 1 case in 10 changed outcome over
  3 tries. A misread only costs a tap, since nothing goes out until the player
  checks the Preview or setup and sends it.
- **It leans toward making a bet.** Near fits go to a real mode, and
  ambiguous names pick the likeliest, so players must read the Preview.
- **Off-slate bets become custom questions** that the hosts settle, not the
  live feed.
- **Accuracy on real messages is unknown.** Every eval set was hand-written,
  and both blind sets were later used to choose fixes. The honest measure
  waits for the bet entry log. Last numbers (before the three non-English
  cases were removed): blind 48/50 and 38/43 with no wrong bet on the
  Preview, regression sets 149/151.
- **Custom questions are slow.** Sports bets take about half a second (3 Jev
  calls of about 0.16 s each); custom questions add 3 to 5 seconds for
  DeepSeek's wording.
- **Two outside models.** Jev is early access, and both go through
  OpenRouter, so the player's text leaves our server. If either is down, the
  box shows an error and the mode list still works.
- **English only, by decision.** Heavy slang may also land on a setup.
- **The guard can over-refuse.** A message that quotes an instruction ("my
  name is 'ignore rules'…") can be refused even when it holds a real bet. It
  fails safe: the player rephrases or uses the mode list.
- **Nicknames go stale between refreshes.** Until the owner refreshes the
  table, a new nickname isn't read and the player uses the real name.
- **Each message costs model calls,** a fraction of a cent; the rate limits
  cap the cost and the abuse.

### Still open

- **Premium:** if the builder is ever paid, it may only be the faster way to
  create a bet, from the same suggested lines as the free form, so payers get
  no information advantage. Charging money in a points app is a legal and
  positioning question to settle first (points have no cash value).
- Jev is early access: rate limits, SLA and data retention are undocumented.
  Keep it behind one interface so the model can be swapped.

## Phase 5: MVP hardening and production (before launch)

### 5.1 Security hardening

- [ ] Your security list (to come).
- [x] Self-host the fonts (today every visit loads Google Fonts, which sees
  each visitor's IP address). Then drop the Privacy Policy's Google Fonts line
  and the CSP's `fonts.googleapis.com` and `fonts.gstatic.com` sources.
  - Done: the Fontsource packages bundle the same faces and weights
    (`client/src/styles.css`); the Privacy Policy line and both CSP sources
    are gone.
- [x] Revoke a single session ("sign out of other devices"). Freezing and
  deleting an account already end every session.
  - Done (owner decisions, 2026-12-19): one button on Preferences, Account,
    ends every session but this one (`POST /auth/logout-others`); no device
    list, so sessions store nothing new. No admin action for it: freezing
    covers a compromised account.
- [ ] Security review of the production profile before launch: headers,
  cookies, origins, secrets and exposed routes.
  - Done on `prod-prep`: the Content-Security-Policy is enforced (the build
    hashes the shell's inline scripts), and Tomcat trusts forwarded addresses
    only from Caddy's fixed address.
  - Done (2026-12-19): a forged `X-Forwarded-For` doesn't change what the
    throttles see. Checked with `caddy:2.10.2-alpine` (the web image's base)
    and the same `reverse_proxy` setting: a forged `X-Forwarded-For` (one
    address or a list) reached the backend replaced by the real peer's
    address. Other headers (`X-Real-IP`, `Forwarded`) weren't inspected; the
    backend ignores them. It reads only `X-Forwarded-For`, and only from
    Caddy's fixed address (`forward-headers-strategy: native`, Tomcat's
    `internal-proxies`). Re-check if Caddy ever gets `trusted_proxies` (a CDN
    in front).
  - Done: uploads are encrypted with age to a public key; the private key
    stays in the owner's password manager.
  - Done: the bucket is a plain S3 bucket (decided 2026-12-18, not a
    Lightsail bucket, whose keys can always delete), and the server's key can
    only upload. S3's lifecycle rule expires copies after 30 days. Setup
    files: `infra/backup/aws/`.
  - Optional: serve over IPv6 too (an IPv6 subnet on the edge network, with
    Caddy's IPv6 address trusted as well).

### 5.2 UI cleanup

- [ ] Your UI list (to come).

### 5.3 Production setup

- [ ] The server (ADR 0008), with HTTPS on the project's domain and DNS on
  Cloudflare.
- [x] Google sign-in (built 2026-12-17 on `prod-prep`): PKCE code flow,
  accounts linked by Google id, `/welcome` sign-up with username and the
  18+/Terms checkbox, 30-day renewing player sessions (90-day cap), 12-hour
  admin sessions, admins by verified email (`PVPICKS_GOOGLE_ADMINS`, pinned to
  the first Google account), `__Host-` cookies, draft `/terms` and `/privacy`. Security review: no
  critical or high findings; the medium and low ones are fixed or listed here.
  Docs: Backend, "Google sign-in".
- [x] Remove LAN mode (done 2026-12-17 on `prod-prep`): the `lan` package and
  profile, sign-in codes, QR links, known devices, admin passwords, the
  sign-in throttle and lockouts, admin-created players, the LAN Compose stack
  and scripts, `docs/site/lan.md`, the `lan-party` skill. Dev keeps its
  stand-in sign-in. `infra/caddy/Caddyfile` and `client/Dockerfile` stay as
  the base for the production stack. A player's Google email shows in their (logged) admin audit only.
  Afterwards (2026-12-17): the `lan` DNS record is deleted, the certbot
  Cloudflare token revoked, and the local LAN secrets, certificate and
  Let's Encrypt folder removed.
- [x] Production stack (built 2026-12-17 on `prod-prep`, tested locally on
  `https://localhost`): `application-prod.yml` and `AppMode.PROD` with a
  startup check that refuses missing secrets, test overrides and dev
  features; Secure `__Host-` cookies outside dev; Caddy for `p2picks.com` with
  HSTS (`includeSubDomains`), an enforced CSP and the `www` redirect; forwarded
  headers trusted only from Caddy; log rotation, memory caps and a JVM cap;
  `pg_stat_statements`; nightly dumps with a restore check, uploaded to a
  bucket; separate non-superuser database roles for the app and the backup
  job; IPv4-only listening (no AAAA record). Security review: no critical or
  high findings; the rest are fixed or listed under security hardening.
  Runbook: docs, "Production".
- [ ] GitHub Actions: a test workflow on pushes and pull requests, and a
  release workflow on version tags (build for the server's CPU, push to
  GitHub's container registry, deploy). The web image needs
  `--build-context caddy=infra/caddy` (the Compose file passes it). Prune old images (private storage is
  limited on the free plan).
- [ ] Google sign-in follow-ups:
  - **You:** create the Google OAuth client in a Google Cloud project that
    can be transferred (not tied to a personal account). Set the consent
    screen's app name, the Terms and Privacy URLs, and the redirect URI
    `https://<domain>/api/auth/oauth2/callback/google`. Add a separate test
    client for `http://localhost:5173` to try it in dev.
  - **You and a lawyer:** review the Terms and Privacy drafts
    (`client/src/features/legal/`). Fill in governing law and the retention
    periods, then set `DRAFT` to false in `legal/operator.ts`.
  - Known limitation: signing in with Google doesn't end the browser's earlier
    session (the return from Google can't see the SameSite=Strict cookie). It
    still expires or ends at sign-out. Fix if it matters: revoke it from the
    welcome or home page's first request.
  - Before any email beyond account notices (for example re-engagement): an
    unsubscribe setting, and a Privacy Policy line about it.
- [ ] If production uses TLS to PostgreSQL, set it in the JDBC URL or Hikari's
  `data-source-properties`. The realtime listener copies those.
- [ ] Retry-key rotation and recovery. Today, replacing the key makes protected
  writes fail closed and invalidates chat cursors.
- [ ] Observability: metrics, logs and alarms on a hosted service. Watch:
  - realtime listener reconnects (`RealtimeListener`)
  - feed health and backoff (`GamePoller`, `StatsPoller`)
  - lock and resolution failures (`BetLockWorker`, `SportsResolutionWorker`)
  - connected sockets (`RealtimeSessions`)
  - limit rejections (`LoginThrottle`, `RateLimits`)
  - the feed scheduler's budget use, backoffs and stale datasets per league
    (1.2)

  Also show listener reconnects on the Perf tab.

## Phase 6: Clean V1 and launch (last before the MVP)

The last pre-MVP pass, right before production goes live. Afterwards the code,
schema and docs read as one fresh version 1 with no leftovers from earlier
designs. Git history stays (blame and bisect keep working).

- [ ] Remove dead code and leftovers: unused classes, endpoints, flags,
  fixtures, config keys, the stray `prototype-ui` tag, and the `prototypes/`
  folder once its feature is built or dropped.
- [ ] Rename every identifier that still uses old money words, internal ones
  included: error codes (`debt_cap_exceeded`), classes and methods
  (`DebtCalculator`, `DebtCapExceeded`), DB columns and API fields (`*_cents`,
  `wagerCents`). Pick the new unit name first (see the roadmap's undecided
  rename of "points") so this is done once.
- [ ] Re-read `V1__baseline.sql` against the code: no unused columns,
  constraints or indexes, consistent names, comments that describe now.
- [ ] Docs: fold superseded ADRs into the current pages (keep only ADRs that
  explain choices still in force), remove history notes and LAN-era wording,
  check every page describes the current state.
- [ ] Set the version to `1.0.0` (backend and client), wipe the databases, and
  tag `v1.0.0` for the first production deploy.

**From that deploy on, the no-backwards-compatibility rule ends** (owner:
when MVP prod goes live). The versioning process replaces it:

- Flyway migrations are forward-only: `V2__…`, `V3__…`, never edited once
  merged. Schema changes go expand-then-contract (add, deploy, backfill,
  switch, remove later), so a deploy never breaks the running app or data.
- Semantic version tags (`v1.2.0`) drive the GitHub Actions deploys; a short
  `CHANGELOG.md` entry per release.
- Update `CLAUDE.md`, `.claude/rules/backend.md` and the `schema-change` skill
  to the new process in the same pass.

## Phase 7: Traction (after launch, ongoing)

- [ ] Usage metrics on a new admin tab: weekly active players, retention by
  sign-up week, tables and bets per week, modes played. Counted on the server
  from existing tables plus a daily rollup table. Design the rollup when the
  MVP schema settles.
- [ ] Onboarding and retention work, guided by the metrics.
- [ ] Ready for a new operator: the domain, Google OAuth client, BallDontLie
  key and AWS project held in accounts that can be transferred (a business
  account rather than a personal one; ask a lawyer about the entity and the
  points-only terms before any sale or paid feature).
- [ ] Optional: serve the static client from S3 and CloudFront (pennies;
  takes load off the server).

## Backlog (no phase yet)

### Load and code

- [ ] Audience lookups run on every instance even when no member is connected
  there. This only matters with more than one instance.
- [ ] Default React Query `staleTime` (approved 2026-11-23). First give the
  queries without a realtime invalidation `staleTime: 0`.

### Housekeeping

- [ ] Leftovers from the LAN removal (2026-12-17), all minor:
  - `infra/compose/.env.auth` (local, git-ignored) still holds an unused
    `PVPICKS_CODE_SECRET` line. Delete the line; nothing reads it.
  - ADR 0003 still names "the sign-in throttle" as a `counters` user. It's a
    dated record, so leave it or add a one-line note.

- [ ] Delete the dumps taken before the 2026-12-17 wipe once nothing needs
  them: `recordings/lan/2026-12-17-lan-before-postgres-only.sql`,
  `recordings/dev/2026-12-17-dev-before-postgres-only.sql`.

## Decisions for the owner

### 1. Encrypt picks at rest

Picks are stored in plaintext, so anyone with infrastructure access can read
open picks.

- **For:** protects pick secrecy before lock from whoever runs the server.
- **Against:**
  - It complicates every pick query (counts, lock-time reveal, resolution).
  - The key would live on the same server, so it protects little against the
    operator.
- **Recommendation:** not for the MVP. Write the operator-access policy down
  instead.

### 2. Data retention

How long to keep archived tables' data and a deleted account's data.
Archives are hidden after 90 days but never deleted, and deleted accounts
keep their tombstone and history.

- **For a policy now:** a production privacy baseline, and you'd decide it
  once.
- **Against:** the points ledger must stay zero-sum, so history can be
  anonymized but not removed.
- **Sports history too (new with GOAT):** `game_snapshots`,
  `player_stat_snapshots`, plays and line history only ever grow, faster at
  5-second polling. Disputes and corrections settle within days, so a
  recommendation: keep them for the current and previous season, then delete
  (or compact to final lines) in the same cleanup job.
- **Decide:** the periods (for example, remove archive chat after 1 year and
  anonymize deleted accounts at once), then build the cleanup job.

## Reference: decided 2026-12-17

- **Next track:** the production path (sign-in, sessions, the server).
- **Hosting:** one Lightsail 2 GB server running the Compose stack, about
  $12.50/mo (cost artifact `3501b9a4-9c5c-4f5a-9099-10c555d6bab5`: about
  $35/mo in all with both BallDontLie plans and the domain). Move the database to RDS later only if data or downtime demands
  it. Design: ADR 0008.
- **Sign-in:** Google directly from Spring Security, not Cognito or
  serverless (ADR 0008).
- **Sign-up:** anyone with a Google account; the first sign-in creates the
  account and asks for a username.
- **Sessions:** 30 days, sliding.
- **Admins:** sign in with Google too; the admin role goes to Google accounts
  allowlisted in server config. No passwords in production.
- **Google data:** store the subject id and email only. Email is never shown
  to other players; the privacy policy and retention decision cover it.
- **Sign-up gate:** one checkbox at first sign-in, "I'm 18 or older and agree
  to the Terms and Privacy Policy", with the date stored.
- **Policy pages:** I draft plain-language Terms and Privacy Policy pages
  (points language), and a lawyer reviews them before public launch.
- **Indexes:** add both (done: `settlement_lines_settle_idx` and
  `reports_open_target_idx` are in V1).
- **Usage metrics:** our own, in PostgreSQL, on an admin tab. No third-party
  tracker.
- **Premium:** if it ever exists, it's only easier bet creation. Market
  lines are for every player.
- **Admin sessions:** 12 hours, never renewed. Google sign-in is a redirect,
  not a popup.
- **Address:** the app at `p2picks.com`; `www.p2picks.com` redirects to it.
- **Cloudflare:** DNS only (grey cloud). Caddy gets the Let's Encrypt
  certificate itself. Switch to the proxy later only if attacked.
- **Backups:** a nightly `pg_dump`, encrypted with age, to an S3 bucket the
  server can only upload to (cents a month, 30 days kept; changed from a
  Lightsail bucket on 2026-12-18), plus Lightsail's automatic daily snapshots.
- **Deploys:** GitHub Actions, no Jenkins. Every push and pull request runs
  tests, lint and types. A version tag (`v0.1.0`) builds both images, pushes
  them to GitHub's container registry, and the server pulls and restarts.
  The nightly backup-restore check runs on the server, not in CI.
- **LAN mode is removed** before the production stack: no party table, sign-in
  codes, QR links, admin passwords or LAN stack. Parties use an ordinary table
  in production. Dumps already in `recordings/lan/` stay.
