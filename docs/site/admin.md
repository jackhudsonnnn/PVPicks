# Admin dashboard

An admin account sees only the admin workspace. It can't join tables, bet or chat, and player APIs refuse it. To
play, the owner signs up as a player with a different Google account. Admins sign in with Google like players
(at `/` or `/admin`); a Google account whose verified email is on the server's admin list
(`PVPICKS_GOOGLE_ADMINS`) becomes an admin when it signs up.

The workspace is built for desktop, and still works on a phone. Its layout matches the player app's: a sidebar on
desktop with the five sections (**Users**, **Reports**, **Bet log**, **Perf**, **Sports**) and a **Handbook** link under them,
sign out beside the logo; on a phone, a top bar (handbook, sign out) and a bottom tab bar. The handbook (these docs)
opens in a new tab; in production only an admin session will be able to read it.

The address bar always holds the current view: tab, player, perf window and route, sports league, day, game and
panel. For example, `/?tab=perf&window=24h&route=GET+/tables/{tableId}`. A copied link or a screenshot of the
address bar opens the same view. Opening a player or a game adds a history entry, so Back returns to the
previous view. Changing a filter replaces the entry instead.

Code lives in `client/src/features/admin/` (one file per tab) and the backend modules listed under
[Endpoints](#endpoints).

## Users

The tab has three sideways rows of cards: **Players**, **Sign-up requests** and the **Audit log**. Players are searchable by
username prefix, and each card shows a player's avatar, last sign-in, strikes, open reports and frozen status.
A player's Google email shows only in their audit, which is logged. From here an admin can:

- select a player (tap their name, or pick them in the audit log): the card turns green and their audit opens
  below. Only one player is selected at a time; tapping the name again deselects them;
- **Delete account** (after a warning that it can disrupt their tables): deletes the player outright, even with
  open bets, which wash for everyone ([Admin account deletion](/reference/domain-rules#admin-account-deletion)).
  A toast says how many bets washed, the username becomes free, and the person can ask to join again with
  Google (a new sign-up request);
- in dev with the demo on, **Sign in as** the player (see [Demo world](/demo-data)).

Joining needs the admin's approval (owner decision, 2026-12-23). A new person signs in with Google, picks a
username and accepts the Terms, and `/welcome` says "Request sent". Their card under **Sign-up requests** (oldest
first) shows the username, the email Google verified, when they asked and when the request expires (30 days).
**Let in** creates the account with that username, and they get in by signing in again; tell them yourself, since
P2Picks sends no email. **Decline** deletes the request, email and all; they may ask again. Reading the list (it
shows emails), letting in and declining are in the audit log, a decline with nothing about who it was. Admins (`PVPICKS_GOOGLE_ADMINS`) skip the request.

The audit log is everything any admin saw of a player's private writing or did to their account, newest first. Picking a player (from
either row) opens their **audit** underneath. Both rows load 50 more as you scroll toward the end.

The audit shows:

| Section | What it shows |
|---|---|
| Header | Username, id (click to copy), status, strikes, joined, last sign-in and active sessions. A "This view is logged" line with the time read, for screenshots. |
| Headline | Win rate, net points, top-ups they got, standings not ticked Settled (as the player and as the host), reports against them, tables. |
| Activity | Messages, picks, bets proposed and Settle tables they ran per New York day for the last 30 days. These are four small charts, so each keeps its own scale. |
| Record by mode | Won, lost, washed and locked-but-waiting per mode, with a split bar and win % for each. |
| Points | Settle tables they ran, their standings, standings not ticked Settled as the player and as the host, top-ups they got (count and points) and top-ups they gave. |
| Moderation | Report counts and the 10 most recent reports against them and by them, read-only. Names open that player's audit, and **Open Reports** goes to the queue. |
| People | Friends, following, followers, blocking, blocked by. |
| Tables | Each current table: role, joined, members, and their messages, polls, bets, picks and net points there. Also how many deleted tables they were in. |
| Audited by | Collapsed by default; opening it loads everything any admin saw of or did to this player, newest first, 50 at a time (the audit log filtered to them). Placed above the writing search, which can run long. |
| What they wrote | Keyword search over their chat messages and GIFs, polls (question and options) and the bets they proposed (question and choices). Filter by kind, 30 at a time, matches highlighted. |

**Win rate** is won ÷ (won + lost) on settled bets with points. Washed bets and 4fun bets are shown separately
and left out of the rate.

**Privacy.** Bets still taking picks (Active) are left out of every pick and participation count on the page
until they lock, the same rule players live under (see the [domain rules](/reference/domain-rules)). The bets a
player proposed are public in their table as soon as they're proposed, so those count.

**Logging.** Every read of a player's private writing and every action on their account is written to
`admin_audit_log` (`common.AdminAuditLog`), unthrottled: the admin's power to moderate comes with a complete
trail (owner decision, 2026-12-02). That covers opening an audit, every page of their writing (a search with its
words, otherwise the filter), deleting them, and each report decision, strike-clearing and unfreeze.

## Reports

Two sections:

- **Moderation** is the report queue (a sideways row of cards) and the list of players with strikes or frozen accounts, searchable by username. Admins dismiss a
  report or give a strike; the third strike freezes the account and signs it out. Admins also unfreeze and clear
  strikes.
- **Feedback** is what players sent from How to Play: mode ideas, perks, GIFs, bugs and other, as a sideways
  row of cards. A dropdown picks New, Done or All (with the overall counts) and tabs pick a kind or All. An admin can add a private note, mark an
  item Done (recording who and when) or reopen it.

Every player name, shown with their avatar, opens that player's audit. Lists load 50 at a time, the next page as
you near the end.

## Bet log

The tab opens with **For you**: the suggested bets feed's numbers over the last 14 days
([Suggested bets](/reference/domain-rules#suggested-bets)), overall and by day (each day listing its sends by mode),
then per table, busiest first, 50 tables at a time (`GET /admin/suggestions/metrics`). Columns: **Scrolls to
send** (the median position of each feed session's first send: the headline, lower is better), send rate (sends per
ticket on screen 1 s), sessions with a send, thumbs up share, votes per send, then the counts. A dash means there
was nothing to divide by. To compare another ranking on what was served, use `scripts/suggestions-replay.py`.

Below it, the bet entry log: every bet typed in the Propose sheet's bet box ([Bet box](/reference/domain-rules#bet-box)), newest first, 50 at
a time: the message (email addresses replaced, and no names), the steering dropdowns' hints, where it landed
(Preview, Setup, Custom question or Refused), the mode, and what the player did next (sent as is, edited then
sent, or backed out). **Reading** opens the server's reading with its trace (each model answer and code step).

Admins mark a reading **Good** or **Wrong** (a second tap clears it); a dropdown shows Unmarked (the default),
Good, Wrong or All. **Export** downloads the marked rows, newest 1,000, as eval cases in the format of
`backend/app/src/test/resources/betbox/evals/`: a good row expects what it got, a wrong row has an empty `expect`
to fill in by hand and what it `got`. Rows are deleted after 90 days (`BetBoxRetention`) and when the player
deletes their account. Every page read and every export is written to `admin_audit_log` (`view_bet_box`,
`export_bet_box`, naming no player), like reads of a player's chat.

## Perf

Built for spotting a slow or failing endpoint and handing it to an engineer as a screenshot.

**Live** refreshes every 10 seconds and shows:

- **Feeds:** each league's feed: Up, Stale (no success for 15 minutes) or Down with the last error.
- **Runtime:** uptime, database pool (active of max, idle, waiting), heap, CPU and threads.
- **Build:** host, version and Java version, with the time read.

The top row has **Source** on the left and **Window** (1h, 6h, 24h or 7d) on the right. **Source** is either:

- **Server:** time spent in the backend per request.
- **Browsers:** what players' browsers measured. That is API calls including the network, plus page loads and
  largest contentful paint, under app routes such as `PAGE /tables/$id`.

For the window it shows:

- **Totals:** requests (and per minute), 5xx, 4xx, 429, p50, p95, p99, max and average. The line above them
  names the source, window, exact range and step. **Copy summary** copies a plain-text version, with the five
  slowest routes and the link, to paste beside a screenshot.
- **Charts:** requests per step, latency (p50, p95, p99), and errors stacked by 5xx, 4xx and 429. Hover for the
  values at a point.
- **Routes:** every route, sortable by requests, 5xx %, p50, p95, p99 and max, and filterable. A route is marked
  **slow** over 1 s p95 and **failing** over 1% 5xx. Clicking a route narrows the totals and charts to it.

How the numbers are kept:

- **Server timings.** `admin.PerfFilter` runs outermost, so security refusals and rate limits are counted too.
  It files each request under its handler's route pattern, such as `/tables/{tableId}/bets`, never the raw path.
  Requests that never reached a handler are filed under `(no route)`. WebSocket, health and docs requests aren't
  timed.
- **Browser timings.** `request()` in `client/src/lib/api-client.ts` records every API call in the sample buffer
  `client/src/lib/perf-samples.ts`; `client/src/lib/perf.ts` adds the page load and LCP once per load and sends the
  buffer to `POST /perf` about once a minute and when the tab hides, only while someone is signed in. The server maps each
  path to the server route it matches and drops paths it doesn't know. No response counts as a 5xx.
- **Storage.** `admin.PerfRecorder` adds samples up per minute, source, method and route. It writes finished
  minutes to `perf_minutes` (adding to a row another instance wrote) and deletes rows older than 7 days. The table
  is unlogged: writing it skips the write-ahead log, and a database crash empties it. Each row
  holds a latency histogram (bounds 5 ms to 10 s), so percentiles are estimates accurate to the bucket.
- **Bounds.** Each minute keeps at most 300 routes per source, so junk reports can't grow the table. Browser page
  and LCP routes are free text, so they get their own 60 a minute, and each player can add at most 10 of them a
  minute: one player's junk can't crowd out API timings or fill the page budget alone. A demo reset
  keeps `perf_minutes`.

## Sports

The data the feed stored. A **league dropdown** in the top right (NBA by default) shows each league's game and
live counts; on the left of the same row are the feed's freshness (live count, last update or failure) and, under it, the path (league › day › game). Below are columns: **Day → Game**, then an inspector for the
chosen game.

- **Days** are New York dates (the poller's calendar), newest first, the latest 400. **Today** jumps to the
  current date.
- **Games** show score, status, clock or start time, and how many bets use the game.

The inspector shows a scoreboard and six panels:

- **Score:** the line score by period, when the game starts, first and last change seen, snapshot count, players
  with stats, and bets on the game by mode and status.
- **Timeline:** both teams' scores across every stored snapshot (the latest 5,000), and a slider to step through
  them. Each step shows the state at that moment, what changed from the step before, and the line score then.
- **Players:** current stats for every player, sortable by any stat and filterable by team. Picking a player
  shows the history of one stat across their snapshots, and the snapshots themselves as JSON.
- **Plays:** the stored play-by-play, newest first (the first 2,000 plays): period and clock, team, text, the
  points of a scoring play, the score after it, the players involved and when it was first seen. Filters show
  scoring plays or plays the feed revised after first sending them (each marked with how many times).
- **Lines:** the line history. The spread (for the home team) and the total, one row per change of the consensus
  line with how many sources it came from, newest first; and each player's prop lines with the first and current
  line and the number of changes (pick one for its full history). The latest 5,000 changes.
- **JSON:** the whole game (game, players, bets and snapshots) as a collapsible tree. Click a node to select it;
  the bar shows its path, such as `game.players[3].stats.pts`, with **Copy path** and **Copy value**.

Live games refresh every 5 seconds. Values that changed (score, clock, line score, stats) flash briefly. The
scoreboard shows when it was last read.

On a phone the columns become a drill-down, with the breadcrumb above to step back.

**Historic data.** The explorer shows what the feed has stored. A backfill job walks the current season back to
its start in the scheduler's spare budget (games, then missing stats and plays), so older games fill in over the
first days; earlier seasons aren't fetched. See [Player stats](/player-stats).

## Endpoints

All `/admin/**` endpoints are admin-only (`security.SessionSecurity`). Full shapes are in the OpenAPI contract.

| Endpoint | Module | Purpose |
|---|---|---|
| `GET /admin/players?q=&cursor=` | `accounts` | Players by username prefix, with strikes and open reports |
| `DELETE /admin/players/{id}` | `accounts` | Delete a player |
| `GET /admin/users/{id}/audit` | `admin` | The audit (logged) |
| `GET /admin/users/{id}/activity?kind=&q=&cursor=` | `admin` | What they wrote (a search is logged) |
| `GET /admin/audit-log?cursor=` | `admin` | The admin audit log |
| `GET /admin/signup-requests?cursor=`, `POST /admin/signup-requests/{id}/approve`, `DELETE /admin/signup-requests/{id}` | `security` | Sign-up requests (let in and decline logged) |
| `GET /admin/feedback?status=&kind=&cursor=`, `PUT /admin/feedback/{id}` | `feedback` | The feedback inbox |
| `GET /admin/bet-box?verdict=&cursor=`, `PUT /admin/bet-box/{id}/verdict`, `GET /admin/bet-box/export` | `betbox` | The bet entry log (reads and exports logged) |
| `GET /admin/perf?window=&source=&method=&route=` | `admin` | Stored request performance |
| `GET /admin/perf/live` | `admin` | Runtime gauges and feed health |
| `POST /perf` | `admin` | Browser timings (any signed-in account, 10 calls a minute) |
| `GET /admin/sports/leagues`, `/days`, `/games`, `/games/{id}`, `/games/{id}/snapshots`, `/games/{id}/players/{playerId}/snapshots`, `/games/{id}/plays`, `/games/{id}/lines` | `sports` | The sports explorer |
| `GET /admin/reports`, `GET /admin/users/flagged`, and the moderation actions | `moderation` | The moderation queue |
