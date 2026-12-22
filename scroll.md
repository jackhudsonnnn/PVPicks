# Feature spec: Suggested bets (a scrollable feed in Propose)

For: Fable, building this in a fresh session on `prod-prep`. Read `CLAUDE.md`,
`.claude/rules/client.md`, `.claude/rules/backend.md`,
`docs/site/reference/domain-rules.md` and `docs/site/architecture.md` first.
The owner's decisions below were made on 2026-12-21 (two Q&A rounds that evening). Don't reopen them; ask
the owner (AskUserQuestion, trade-off per option, recommendation first) only
on real gaps.

## The idea

Players scroll ready-to-send bets in their table's Propose sheet, one ticket
at a time. Each ticket has a send arrow where the status badge usually sits.
One tap proposes the bet into the table. The ranking is learned **per table**
from two signals, and it should get there in as few scrolls as possible:

1. **Sends:** a player sends the suggested bet to the table.
2. **Thumbs:** the bet's players give it a thumbs up or down on its ticket.

Both are judged by how few scrolls it takes to reach a bet the table sends
and likes.

## Owner decisions (fixed)

| Topic | Decision |
| --- | --- |
| Where | Inside the table's **Propose sheet**. No new nav tab. |
| Whose model | **Local to the table.** Not per player, not app-wide. Every proposer at a table sees the same ranking. |
| Send | The arrow sits **on the ticket, in place of the status badge**, and proposes straight into this table. No share sheet, no Preview step. |
| Wager | The table's usual wager, shown as a chip on the ticket. Tap it to edit before sending. The arrow sends exactly what's shown. |
| Time limit | The bet's window (time to pick or join) is configurable on the ticket too: a chip next to the wager, defaulting to the table's usual window. The arrow sends exactly what's shown. |
| Edit | (2026-12-22) A pencil **beside the send arrow** opens the bet's mode on its setup, filled in from the ticket, then the usual Preview and Send. Sent in the same mode, the bet stays **linked to its suggestion, marked edited** when its terms changed (any terms). Another mode isn't linked. |
| Misfires | The arrow animates, then a toast "Sent to {table}. Undo" shows for 5 s. The bet is posted only when the 5 s run out. Closing the app inside the 5 s means nothing is sent. |
| Thumbs | On **every** bet, not only suggested ones: its participants vote on its ticket, while it's open or after it's settled. The sender's thumb counts fully. |
| Signals | Sends, thumbs, **bets proposed by hand** at the table (they count like a send for their features, marked as not from the feed), and **how many players join** a sent bet (a bigger reward when most of the table joins). |
| First ticket | The top slot plays it safe: always the table's best-known bet. Trying new kinds of bets starts from the 2nd ticket. |
| Recency | Old preferences fade with **newer activity**, not the calendar: each new event at the table shrinks older evidence a little, so roughly the last 100 events lead. A table idle for a month keeps its taste. |
| Focus game | Tables usually follow one game at a time. "Same game as the table's open or latest bets" is a learned feature with a strong starting weight, not a hard rule. |
| Filters | Three optional dropdowns, **always shown** above the feed: League, Game, Mode. They reset when the sheet closes. |
| Skips | **Learn from skips live:** quick scroll-pasts of one kind lean the rest of that feed session away from it. |
| Variety | No more than 2 tickets of the same mode or the same game in a row, unless the table's model clearly prefers it. |
| Beta schema | One **V2 migration** for the new tables and columns, shipped during the beta, folded into V1 at the Phase 6 clean pass. This bends the "V1 only" rule until then. |
| Ranking | Server-scored candidates plus a contextual bandit, all in PostgreSQL. No new services (no Redis, no ML service, no model API calls). |
| Cold start | Hand-set starting weights in code, the same for every table. After that, each table learns **only from its own** sends and thumbs. |
| Content | **Sports bets** (every sports mode the table allows) and **card games** (Jackblack, Hold'em). No custom questions, no AI-written questions. |

## Rules that bind this feature

- **The server owns every rule.** The server builds, validates, ranks and
  words every suggestion. The client renders what it's sent. It never filters
  by table settings, recomputes lines or decides who may send.
- **Fairness.** Every suggestion is ordinary public terms. Sides are picked
  by each player as usual, and the payouts stay zero-sum. Suggested lines
  come from the same neutral source as Propose's Suggested line row
  (`SportsDraftService.gameLine` / `propLine`). A suggestion never favors
  the player who sends it. Run the `fairness-auditor` on the diff.
- **Points language** in all new copy: Send, Sent, Undo, wager, points limit.
  Never pay, owe, money, odds-as-sportsbook. Run the `copy-reviewer`.
- **Abuse limits** on every new write, with a clear message and retry time.
- **Lean UI** (owner preference): controls only, fixed-size tickets, any
  explanation behind an (i). Don't put vote counts, scores or "why this"
  text on the ticket.
- Don't use the character "·" in any new UI text (owner preference).
- Schema: the owner's beta exception. Add `V2__suggested_bets.sql`, because
  prod runs Flyway on V1 and a V1 edited in place won't start there. Wipe the
  dev database as the `schema-change` skill says. Phase 6 folds V2 into V1.
  No shims.

## Player experience

### The feed

- The Propose sheet has three tabs: **For you**, **Type a bet** (the bet
  box, in its own tab since 2026-12-22, owner) and **All modes** (the mode
  grid). Use the existing `SegmentedTabs`.
- Above the feed sit three optional dropdowns: **League**, **Game**, **Mode**.
  - The server sends the choices: leagues, games and modes that have
    suggestions right now.
  - The server applies the filter, not the client.
  - "Any" is the empty state of each dropdown.
  - Filters reset when the sheet closes.
  - They're the same League, Game and Mode as the bet box's (Type a bet),
    at the same place on screen: set in one tab, set in the other (owner,
    2026-12-22).
  - Open on For you when the table has suggestions.
  - When it has none, or the sheet was opened for a game (`forGame`) or a
    resend, open on the next tab offered: Type a bet, else All modes (a
    game's sheet has no typing).
- For you is a vertical list that snaps gently (`snap-proximity`): the
  filter row and each ticket are snap points, and the next ticket's top edge
  peeks. (Built:
  proximity, not mandatory snapping, so the tabs above and the note at the
  end stay reachable.)
- Pages of 10 load from the server about 800 px before the end. There is no
  cursor: each opening of the sheet (and each filter change) is a new **feed
  session** id from the client; the server records what it served in that
  session and leaves it out of later pages.
- Players who can't propose here (`hosts_only_bets` for a non-host) don't
  see the tab. The server says so in the response; the client doesn't decide.
- Empty state (no games today, every mode switched off): one line from the
  server ("No bets to suggest right now. Pick a mode in All modes."), and the
  sheet moves to All modes on its own when the first page is empty and the
  player hasn't picked a tab.

### A suggested ticket

Reuse the ticket. Don't fork it.
- `TicketFrame` gets a header slot that replaces the status badge and clock
  with a **send arrow** (lucide `Send`, 44 px touch target, label "Send to
  {table}").
- The fuse is hidden, as on a preview.
- The footer's wager stat becomes an editable **wager chip**:
  - It opens the same wager input the Propose form uses.
  - Limits and hint text come from the server (form-limits decision), not
    from client copies.
  - The chip shows "4fun" for 0.
- Next to it, the window becomes an editable **window chip**:
  - It shows the time to pick or join, for example "2 min".
  - It opens the same window choices the Propose form uses (`GET /modes`).
  - The server sends the default (the table's usual window). Built: every
    choice stays on offer, because a pregame bet already locks by the game's
    start whatever its window, and a live bet locks after its window.
  - For card games, it sets the join window the mode already has.
- Everything else renders as the mode's normal preview ticket: game line,
  players, line, window.
- Card games: the card game ticket already draws a preview (the empty
  table), so the feed uses it as is, with the chips. No separate preview
  ticket was needed.

**Shared pieces to extract**, each with its own tests:
- `TicketFrame` header slot.
- `SendArrow`, with its fly-off animation. It must respect
  `prefers-reduced-motion`.
- `WagerChip` and `WindowChip`. They share one chip shell.
- A `previewBetFrom(terms, table, user)` helper. Lift it out of the
  `previewBet` `useMemo` in `propose-sheet.tsx`, so Propose and the feed draw
  previews the same way.

### Sending

1. Tap the arrow. It flies off and the ticket collapses to a slim "Sent"
   row, so the next ticket snaps up.
2. The toast "Sent to {table}. Undo" shows for 5 s.
3. When the 5 s run out, the bet is posted to `POST /tables/{tableId}/bets`
   with the shown terms (including the chosen wager and window) plus `suggestionId`.
4. Undo inside the 5 s restores the ticket.
5. Leaving the sheet doesn't cancel a pending send. Closing the app does.
6. If the server refuses (line passed, game started, points limit, mode
   switched off), its `{code, message}` shows as the toast and the ticket
   comes back (built: not marked or dropped; sending it again gets the same
   answer). A send whose answer was lost can be sent again safely: the
   server refuses a second send of the same suggestion.
7. The sheet stays open after a send, so the player can keep scrolling.

### Thumbs on the ticket

- On every bet, its participants see thumbs up and thumbs down in the ticket
  footer, small and subdued.
  - Show it in the ticket lists, the table, and Details.
  - Show it from the time they join until 7 days after it settles or washes.
- Tapping sets your vote. Tapping the same thumb again clears it. You see
  only your own vote.
- Totals appear only in the admin view.
- The server decides who may vote and returns `viewerCanVote` and `myVote`
  on the bet. The client renders those and nothing else.

## Server design

### Candidates (`suggestions` package, new)

On each feed read, build candidates for the table:
- **Sports:** take today's slate (the New York date, live games first) that
  still takes bets, in the table's enabled leagues. For each game, make one candidate per enabled
  mode:
  - spread and total at the suggested line;
  - player props for the top players by season averages, on each player's
    headline stats (`headline-stats.json`), at `propLine`;
  - Next Score, King Of The Hill;
  - Predict Drive (NFL, while live).
- **Card games:** Jackblack and Hold'em if the table has them on, with the
  table's last-used rules or the starting rules.
- Every candidate goes through `SportsDraftService.draft` (or the card game's
  validator), so everything in the feed would pass `POST /bets` right now.
- Drop any candidate whose kind (mode, game, players, stat) the table already
  has open, not only exact duplicates, until that bet closes.
- Each candidate has a stable key, e.g. `spread:{gameId}:{team}:{line}`, and
  a `suggestionId` that records what was offered.
- The wager is the table's most common wager over its last 30 proposals of
  the kind (every bet but card games together, U2Pick included; each card
  game on its own), else the starting wager. Not built: clamping it to the
  points limits (the send is refused with the limit's own message instead;
  open question in `PENDING.md`).
- The window is the table's most common window over the same bets, snapped
  to the offered choices, else the starting window.

### Ranking: per-table contextual bandit

Phases 1 to 3 rank with the hand-set weights only (a fixed linear score),
plus the variety rule, the safe top slot and live skips. The bandit replaces
the fixed score in Phase 4 without changing the API.

Use linear Thompson sampling (or LinUCB if you can justify it) over a
feature vector of about 15 to 25 numbers per candidate:
- **Mode and league:** one-hot.
- **Game timing:** minutes to start, live or not, period, and the game's
  closeness (score margin).
- **Table affinity:** the share of the table's past bets on this team, this
  player, this league and this mode, weighted toward recent bets. A table
  that bets many teams across one league shows up as league affinity rather
  than team affinity.
- **Focus game:** whether the candidate's game is the game of the table's
  open bets or its latest bet. Strong starting weight.
- **Mode drift:** this mode's share of the table's last 20 bets compared
  with its share of all of them, so a mode the table has moved toward
  outranks one it loved long ago.
- **Novelty:** a penalty for a similar bet in the table in the last N hours.
- **Line quality:** whether a line exists and its distance from the market.
- **Player standing:** for props, the player's minutes and usage.
- **Time of day.**

Keep the feature code in one class with a test per feature.

- **State:** one row per table (`suggestion_models`):
  - the d×d precision matrix and the d-vector as `jsonb` or `float8[]`;
  - a feature-set version and an update count.
- **Cold start:** start every table at the same hand-set prior mean (weights
  in code, commented with why) and a weak prior precision, so a table's own
  data takes over within its first few dozen events.
- **Fading:** before each update, multiply the stored precision matrix and
  vector by a forgetting factor (about 0.99, so roughly the last 100 events
  lead), then pull them back toward the prior so they never fade below it.
  Fading happens per event, not per day, so an idle table keeps its taste.
- **Rewards:** update in the same transaction as the event.
  - A seen impression with no send counts 0.
  - A send counts 1.
  - Each participant thumb counts +0.5 up or −0.5 down, the sender's
    included. Thumbs land later than the send, so they update against the
    features logged at the send. A thumb on a hand-made bet updates against
    that bet's features.
  - At lock, a sent bet adds +0.5 × the share of the table's members who
    joined.
  - A bet proposed by hand counts as a send for its own features. It has no
    impression, so mark it in the logs and leave it out of the off-policy
    evaluation.
  - Put the reward values in one place. Document them in
    `docs/site/reference/domain-rules.md`.
- **Position bias:** count an impression only when the ticket was on screen
  for at least 1 s (the client reports it). Store the position, so position
  can be a feature in training but held at 0 when scoring.
- **Safe top slot:** slot 1 is the highest mean score (no sampling).
  Sampling picks slots 2 and later.
- **Variety:** while ordering, skip a candidate that would make 3 in a row
  of the same mode or the same game, unless its score beats the next allowed
  one by a set margin.
- **Live skips:** the client reports each ticket's on-screen time as the
  player scrolls. A ticket seen for less than 1.5 s counts as a skip. Two
  skips of one mode, or of one game, in a feed session lower that kind's
  score for the rest of the session (a session-only penalty, never stored in
  the model). The next page reads the session's skips from the stored
  impressions.
- **Stable while scrolling:** seed the sampling per (table, viewer, feed
  session), so the order doesn't shuffle under the player's thumb, and later
  pages continue the same order. A new feed session (the sheet opened again)
  samples again.
- **Same ranking for every proposer:** the model is the table's. Only the
  sampling seed differs per viewer.
- **Off-policy logging:** store each served item's probability or score with
  its impression, so a future ranking can be judged offline by inverse
  propensity scoring before it ships. Build the logging now, and a small
  offline evaluation script under `scripts/` that reads a dump.

### Data (built as `V2__suggested_bets.sql` for the beta, folded into V1 at Phase 6)

- `suggestion_models(table_id pk, version, a float8[], b float8[], updates, updated_at)`
- `suggestions(id, table_id, viewer_id, feed_session, candidate_key, terms jsonb, features float8[], score, position, served_at)`
- Time on screen: built as `seen_ms` and `seen_at` columns on
  `suggestions` (the simpler option).
- `suggestions.edited`: set when the bet sent from it changed its game,
  config or overtime first (the Edit button's setup); the wager and window
  chips don't count. The learner can weigh an edited send below one sent as
  served (Phase 4). Which bets count as sends is the player's choice, so
  treat them as player-set labels: cap how much one account can move a
  table's model.
- `bets.suggestion_id` (nullable fk).
- `bet_votes(bet_id, user_id, vote smallint check (vote in (-1,1)), updated_at, pk(bet_id,user_id))`
  for every bet.
- Retention:
  - unsent suggestions and impressions are deleted after 30 days by a
    scheduled job, like the existing retention jobs;
  - votes and `bets.suggestion_id` stay with the bet.
- Name constraints explicitly (`<table>_<rule>_check`).

### API (in `backend/api/openapi.yaml`, then `npm --prefix client run gen:api`)

- Built: `POST /tables/{tableId}/suggestions` with `{session, league?,
  gameId?, mode?}` (a POST, because it records what it served) returns
  `{canSend, items, more, note, filters: {leagues, games, modes}}`.
  - Each item: `{suggestionId, position, modeId, league, gameId, config,
    rules, includesOvertime, question, choices, wagerCents, windowSec}`.
    `config` is the bet's stored config (what the ticket draws); `rules` is
    a card game's rules in the proposal's shape (null for sports).
  - Wager limits and window choices come from `GET /modes`, as in the form.
- `POST /tables/{tableId}/suggestions/seen`, a batch of
  `{suggestionId, seenMs}`, sent as the player scrolls and on sheet close.
- `POST /tables/{tableId}/bets` accepts an optional `suggestionId`. The
  server checks that it belongs to this table and viewer, is for the same
  mode, and hasn't been used; other terms mark it edited.
- `PUT /bets/{betId}/vote` with `{vote: "up" | "down" | null}`, on any bet
  the viewer joined. Bets gain `viewerCanVote` and `myVote`.
- The filter choices cascade: games within the chosen league, modes within
  the chosen league and game.
- An admin read for the metrics below, paged 50 at a time like other admin
  lists.

### Limits (`RateLimits`, `docs/site/limits-and-events.md`)

Size every limit at 3 to 5 times what a person could do by hand:
- feed pages: built as 30 a minute per account (`suggestions.page`), and
  200 an hour (owner, 2026-12-22: "a good balance") and 500 a day kept in
  `SuggestionService` (security review: each page stores
  rows, and a new session per call would otherwise grow the table without
  bound);
- seen batches: built as 60 a minute (`suggestions.seen`), at most 50
  tickets a call;
- votes, for example 300/hour.

Sends already count against the proposal limit. Each limit answers with
`Refusal.tooMany` and a retry time.

## Measuring it (admin)

A **Suggestions** section on the admin Bet log or Perf tab, whichever fits
better. Show per table and overall, by day:
- **Send rate:** sends per seen impression.
- **Scrolls to send:** the median position of sent tickets per feed session.
  This is the headline number, and lower is better.
- **Sessions with a send:** the share of feed sessions with at least one
  send.
- **Thumbs:** up share, and votes per suggested bet.
- **Mix:** sends by mode.

These numbers are how the owner judges the feature. Make them correct before
making them pretty.

Optional, later (in the roadmap, "Later"): a **nightly replay report** that
replays the day's logged feeds against an alternative ranking (for example
faster fading) and shows on the admin view whether it would have cut
scrolls.

## Build order

Commit each phase on its own, with its tests.

1. **Shared ticket pieces:**
   - the header slot, `SendArrow`, `WagerChip`, `previewBetFrom`, and the
     card game preview ticket, `WindowChip`;
   - Propose's own preview switched to `previewBetFrom`, with no visible
     change.
2. **Candidates and feed read:**
   - schema (V2), candidate builder, hand-set scoring with the safe top
     slot, variety and live skips, `GET suggestions` with filters,
     `POST suggestions/seen`;
   - the For you tab with the three filters, snap scroll and paging.
3. **Send and Undo:** `suggestionId` on proposals, the toast flow, refusal
   handling.
4. **Bandit:** the model rows, impressions, reward updates, seeded sampling,
   propensity logging, the offline evaluation script.
5. **Thumbs:** the vote endpoint and the footer control, on every bet.
6. **Admin metrics and docs.**

## Tests and checks before calling it done

- **Backend (`backend-tests` skill).** Warn the owner first: it uses
  Testcontainers.
  - Candidate validity: every served item passes `POST /bets`.
  - Table settings respected, `hosts_only_bets`, duplicate removal (points
    limit clamping and shorter live windows were not built; see above).
  - Model updates: send, thumb, and an unseen impression that must not count.
  - Seeded order stays stable across pages.
  - `suggestionId` reuse refused.
  - Vote permissions: only participants, and the 7-day window.
  - Skips: two quick skips of a mode push it down on the next page.
  - Variety: never 3 of a kind in a row without the margin.
  - Limits: `EndpointCoverageTest` stays green.
- **Client:**
  - tests for the shared pieces and the send/Undo timing (fake timers);
  - `npm --prefix client test`, lint, `tsc --noEmit`.
- **Browser (`verify-done` skill).** On the dev stack, at 375×667 and on
  desktop, check:
  - the scroll snap and the peek;
  - send, Undo, refusal;
  - the wager and window chips, including a live game's shorter choices;
  - thumbs on a ticket;
  - the card game preview ticket.
- **Reviewers on the diff:** `fairness-auditor`, `copy-reviewer`,
  `security-auditor` (new endpoints, a new table of per-viewer data),
  `docs-sync`.
- **Docs:**
  - `status.md`, `reference/domain-rules.md` (rewards, votes, who sees
    what);
  - `limits-and-events.md`, `admin.md`;
  - the in-app Privacy page (what's logged per viewer and for how long).
- Leave the owner a phone smoke test. Don't deploy: the owner decides
  releases (`deploy-beta` skill, release cadence). Flag the schema change,
  because prod runs the beta on the current V1.

## Calls made without the owner (change them if you disagree)

- For you lives only in Propose, with no shortcut in the table header.
- The sheet stays open after a send.
- Card game suggestions use the table's last rules, else the starting rules.
- The feed refreshes when the sheet opens and as you page. There is no live
  push; a ticket that went stale is refused at send, with the server's
  reason.
- Demo bots don't use the feed yet.
- No host setting to switch For you off yet (open question in `PENDING.md`).
- The feed follows the table's Bet types for hosts too: a mode or league a
  host turned off isn't suggested to anyone, though hosts can still propose
  it by hand.
- Every viewer at a table sees the same order until Phase 4 adds the seeded
  per-viewer sampling; ties go by the candidate key.
- The feed's filters are named "Suggested league", "Suggested game" and
  "Suggested mode" for screen readers, so they aren't confused with the bet
  box's dropdowns above them.
- A send proposes with its own retry key, not through the shared one-action
  queue, so it never waits behind (or blocks) the player's other bet
  actions.

## Progress

Phases 1 to 3 were built overnight on 2026-12-21 (owner's choice), tested
and committed on `prod-prep`, not deployed. Phases 4 to 6 are for a later
session. `PENDING.md` tracks where it stands.
