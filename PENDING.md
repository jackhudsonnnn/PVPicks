# Pending (delete this file when everything here is done)

The working plan through the MVP and the Traction milestone. Only open work
is listed: what's built is described in the docs (`docs/site/status.md` says
what's built, `reference/domain-rules.md` the rules, `player-stats.md` the
sports data). Long-term product ideas live in `docs/site/roadmap.md`, "Later".

**Goal (owner, 2026-12-17):** grow traction, then possibly sell the app. That
favors portable parts, transferable accounts, usage metrics and runbooks.

## Handoff (2026-12-19 evening, for the next session)

**Where things stand.** All work is on `prod-prep`; `main` is untouched.
Phases 1 to 3 are built. Phase 4 (the bet box) is **built, tested,
browser-checked and documented**; what's left is the owner's smoke test
(below) and three blind eval misses to decide on.

**Pushing:** earlier commits (from `ec23712` on) may still be local only. The
owner pushes from VS Code (Sync, or `git push origin prod-prep`); a push from
the agent's shell hangs on the credential prompt.

**Built this session (committed):** mode cards show each mode's leagues from
`GET /modes` (no NBA pill on Predict Drive); finished games' stats are re-read
for 3 hours after Final (`StatsJob`); NBA steals-plus-blocks lines come from
the market (`steals_blocks`); fresh provider specs (2026-12-19) and a recorded
NFL player-props fixture; Predict Drive's punt rule confirmed (owner).

**Phase 4 backend (commits "4 Bet box …"):**
- `backend/.../betbox/`: `BetBoxPipeline` (guard + route + game pick in one
  Jev request, then one fill request per mode; close calls fill both in
  parallel), `BetBoxText` (numbers, durations, wager words, custom-question
  parsing), `Names` + `Similarity` (difflib-style matching), `Nicknames`,
  `BetBoxCatalog`, `OpenRouterModels` (Jev Decisions API; DeepSeek V3.2
  wording with one retry, then Mistral Small 3.2 as fallback),
  `BetBoxService` (table standing, modes/leagues the hosts turned off, 6/min
  and 60/day per account, the log), `BetBoxController` (`GET /bet-box`,
  `POST /tables/{id}/bet-box`, `POST …/bet-box/{entryId}/next-step`),
  `BetBoxAdminController` (`GET /admin/bet-box`, `PUT …/{id}/verdict`,
  `GET /admin/bet-box/export`), `BetBoxRetention` (90 days),
  `BetBoxAccountCleanup` (wired into account deletion).
- `bets/ProposalDrafts`: the public facade the bet box checks terms with
  (wager/window limits, U2Pick rules, card settings, sports drafts, table
  standing, last wager). `sports/SportsSlate`: today's proposable games with
  names and ranked rosters (NFL: skill positions only).
- Schema (V1, **wipe needed**): `bet_box_entries`; `admin_audit_log`
  subject now nullable for the new `view_bet_box` / `export_bet_box` actions.
- `backend/app/src/main/resources/sports/nicknames.json` (138 players, all
  teams) and `nicknames-prompt.md`; config `PVPICKS_OPENROUTER_API_KEY`
  (Compose, env examples; the dev `infra/compose/.env` has it).
- API spec and generated client types updated; client audit log handles a
  null subject and the two new actions.
- Tests: `BetBoxTextTest`, `BetBoxPipelineTest` (scripted Jev),
  `NicknamesTest`, and `BetBoxIntegrationTest` (real database, slate, rules
  and limiter with scripted Jev; the served endpoints, admin log and audit)
  pass, and so does the full backend suite (2026-12-19).

**Decisions made in the session (not asked):** each team's top 3 players
(by season average) plus nicknamed and named players go in the routing
prompt, the field step sees the whole game roster; whole-number lines stay
whole; card games always land on their setup (they have no Preview); the
fallback custom question defaults to hosts settling, like the form; tips are
served by `GET /bet-box`, worded from the real defaults.

**Next steps, in order:**
1. Owner: the bet box smoke test (Human smoke tests, item 2). Its findings
   and the three blind misses below decide whether Phase 4 needs another
   round before Phase 5.
2. Blind eval misses (2026-12-19, real models; regression sets 150/151, the
   miss one the prototype also had; blind 44/48 and 38/42). Three critical,
   all in the frozen blind sets, so not tuned on: "Bills ML +150, 2 points"
   read as a spread on the suggested line, "same as last time but double it"
   as a custom question, "Thunder Wolves total 227.5" as a custom question.
   Run them again with `BetBoxEvalTest` (README in
   `backend/app/src/test/resources/betbox/evals/`).
3. UI notes from the browser check, for the owner: the app-wide toasts
   (bottom right, 7 s) can cover the Propose sheet's Send button on a phone
   while a reading's notes show (a newer reading clears them); "Bulls game,
   3 points, 5 minutes" read "Bulls game" as part of a custom question.
4. Then Phase 5.

**How to work (owner's standing rules):**
- Work on `prod-prep` only; never push to `main`. Commit each item on its
  own, run its tests. No pull request unless asked.
- Ask the owner through AskUserQuestion dialogs when a choice is theirs:
  recommendation first, marked "(Recommended)", every option with its
  trade-off. They often read on a phone.
- Check UI changes in the browser at desktop and phone (375×667) sizes, and
  leave a human smoke test for the owner listing what to check.
- Mode or rule changes update `docs/site/reference/domain-rules.md`; docs
  describe the current state. Schema changes edit `V1__baseline.sql` in place
  (pre-MVP), then wipe the databases.

**Cloud session setup.** No API keys (BallDontLie, OpenRouter), no local
recordings and no `backend/.tools` JDK: set up Java 21 as
`docs/site/backend.md` describes. Integration tests need Docker
(Testcontainers); if `dockerd` won't start, remove a stale
`/var/run/docker/containerd/containerd.pid` and `/var/run/docker.pid` first.
Build and test against the fixtures in
`backend/app/src/test/resources/fixtures/balldontlie/`. Test runs use the
`dev` profile, so both leagues are on GOAT there.

## Human smoke tests (owner)

Do these before the next feature work lands on top:

1. The dev database was wiped on 2026-12-19 for the bet entry log (a dump
   of the old data is in `recordings/dev/`); nothing to do unless the schema
   changes again.
2. On your phone and a desktop browser:
   - **Predict Drive:** start the `nfl-drives` scenario (Dev data, the
     flask icon beside the logo), propose Predict Drive on its game with a 30 s window, pick, and
     watch it settle "Touchdown" about two minutes in. Check the mode's (i)
     page reads well.
   - **Propose sheet:** an NFL-only mode (Predict Drive) opens on an NFL game.
     Totals and Spreads show "Suggested" lines where a fresh line exists, and
     "Set a line" otherwise; Player Props shows "Suggested" or "Season avg".
   - **Injury tags** in the player picker; **whole-number lines** (a total of
     exactly the line washes as a push).
   - **Live tickets** move within seconds of a score in a dev scenario.
   - **Next Score and King Of The Hill** on `nba-total-on-the-line` and
     `nfl-late-touchdown`.
   - **Sign out of other devices** (Preferences, Account): signed in on two
     browsers, the other one is signed out and this one stays.
   - **Fonts** look as before (they now come from our own server).
3. **Bet box** (dev stack with the OpenRouter key; any table, "+ New Bet"):
   - On the phone, type a dozen real-sounding bets: a prop, a spread, a
     total, a nickname ("Ant over 26.5"), a custom question, one in slang,
     one with a pick window ("5 minutes"), and one vague one. Each should
     land on the Preview when everything is clear, or on the setup with the
     fields to check marked, never on a wrong Preview.
   - Try the three dropdowns (league, mode, window) and the (i) tips.
   - A close call shows the switch row on the setup; switching keeps both
     filled in.
   - Admin workspace, **Bet log** tab: each message is there with what you
     did next (sent, edited, backed out); mark a few Good or Wrong, filter,
     and Export.
4. Tell the next session anything that looks off.

## Phase 1 to 3 leftovers (need the owner's key or recordings)

These close the exit checks of the built phases:

- **Phase 1 exit check:** with the prod config, a full NBA night and an NFL
  Sunday are stored (plays, lines, injuries, 5 s stats) within the budget,
  and the admin sports explorer shows them.
- **With the key, on a live NBA night and NFL Sunday (dev backend recording;
  the owner left the stack recording on the night of 2026-12-19):**
  - Run `scripts/check-feed-recordings.py`. Fix
    `GameLookup.Moment.endOfPeriod` if a label shows `?`, or the stats match
    if player totals routinely disagree with the scoreboard mid-game.
  - Check that NBA live box-score team totals match the scoreboard (Player
    Props and King Of The Hill wait for that at their start).
- **Phase 2 exit check:** a proposal on a live game opens with a fresh
  suggested line, whole lines push, and tickets move within seconds of the
  feed (covered by the smoke tests above, then once on a real game).
- **Phase 3 exit check:** record a GOAT game night locally and cut chunks
  (`scripts/cut-sports-chunk.py`). Replayed, they should resolve every Next
  Score and King Of The Hill bet that washed under the old snapshot logic,
  except true ties. Use the same recordings to confirm Predict Drive's NFL
  play-type words (rush, pass, sack, punt, field goal, kickoff, fumble,
  interception, touchdown, safety; tries: extra point, two-point,
  conversion), which are checked against five fixture plays only.

## Phase 4: Natural-language bet builder (before launch)

A player types "Curry over 4.5 threes, 2 pts" in a text box at the top of the
Propose sheet and lands on the Preview, filled in. There's no confirm step and
no chat: the Preview is the check, and Back opens the filled-in setup.

**Prototype:** `prototypes/nl-mode-config` (Flask, not production code). The
owner will hand it to a fresh session to reimplement in the app, with the
server owning every rule as always. Its README is the spec and its evals are
the acceptance tests. Keep the pipeline split: code finds the candidate
values, the models only choose among them, and code checks every result. The
real draft endpoint uses the backend's own checks (`SportsDraftService`), not
the prototype's copy. Needs an OpenRouter key.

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
  bucks") reads as points, and replies only say points. A spoken window snaps
  to the nearest offered tab; with none, the window is 1 minute. Messages over
  1,000 characters are refused.
- **Lines:** a whole-number line stays whole ("over 225" is 225, a tie
  washes). A spread, total or prop with no line said takes the suggested line
  and still opens the Preview.
- **Toasts for the bet box's notes:** "Using the suggested line", "Add the
  game", "Check the options" and the like show as toasts, not text on the
  page. The setup also marks the field to fill.
- **Routing leans toward real modes** over U2Pick for near fits (one team's
  total, two-part bets); revisit when modes are added (Predict Drive is new).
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
  mode and pick window. A chosen mode wins over routing (the input guard
  still runs). A league leaves only its games and hides card games (picking a
  card game sets the league back to "any"). A chosen window wins over the
  message, with a note.
- **An (i) button** beside the box opens five tips (wording in the
  prototype's `templates/index.html`). They must match the server's real
  defaults.
- **Nickname table** (Ant, Joker, SGA, Wolves), made by pasting a prompt and
  the roster into any chatbot. The owner refreshes it by hand about twice a
  season. Aliases that repeat a real name or that two players share are
  skipped when loading.

### To build

Server:

- [x] A draft endpoint (never creates a bet) that uses the table's real
  games, rosters and settings, built on `SportsDraftService` so the typed
  bet, the form and the final proposal share one set of rules. Modes and
  leagues the host turned off are never routed to, and the mode dropdown
  lists only what the table offers.
- [x] The nickname file next to the roster:
  `backend/app/src/main/resources/sports/nicknames.json` and
  `nicknames-prompt.md`, keyed by `players.id` and `LEAGUE:ABBR`. Then mark
  the Nicknames section of `docs/site/player-stats.md` as built.
- [x] Ask the game pick in the same Jev request as routing (one round trip
  fewer on every sports bet).
- [x] Retry, then a fallback model, when the custom-question wording comes
  back empty.
- [x] Rate limits per account (6 a minute, 60 a day), with the retry time in
  the message.
- [x] The live-game fairness rule for fallback custom questions: hosts
  settle them, like a hand-typed U2Pick (2026-12-19, in the domain rules).

Client:

- [x] The text box at the top of the Propose sheet, the three dropdowns, the
  (i) tips, the two-mode switch on the setup, and a visible "thinking" state
  (custom questions take 3 to 5 seconds).

Data and privacy:

- [x] **Bet entry log, a new admin tab:** every message with its result
  (landing, mode, filled fields, the switch) and what the player did next
  (sent as is, edited then sent, backed out). Mark rows good or wrong and
  export them to the eval format. Needs a retention limit (say 90 days), no
  emails in the log, and log reads recorded like admin chat reads.
- [ ] Turn real, anonymized messages from the log into a blind eval set that
  nobody tunes on (after launch, once the log has real messages; Export
  gives the format).
- [x] Privacy policy lines: player text goes to Jev (TypeSafe) and DeepSeek
  through OpenRouter, and the bet entry log keeps it for the retention period.
- [ ] **Human smoke test:** type a dozen real-sounding bets on the phone
  (props, spreads, totals, a nickname, a custom question, one in slang) and
  check each lands where expected.

### Accepted drawbacks (not bugs to chase)

- **Not deterministic.** About 1 case in 10 changed outcome over 3 tries in
  the final blind runs. A misread only costs a tap: nothing goes out until the
  player checks the Preview or setup and sends it.
- **It leans toward making a bet**, so players must read the Preview.
- **Off-slate bets become custom questions** that the hosts settle.
- **Accuracy on real messages is unknown** until the bet entry log has
  real messages. In the app (2026-12-19): blind 44/48 and 38/42, regression
  sets 150/151 (the prototype had blind 48/50 and 38/43).
- **Custom questions are slow** (3 to 5 seconds for DeepSeek's wording; sports
  bets take about half a second).
- **Two outside models** through OpenRouter, so the player's text leaves our
  server. If either is down, the box shows an error and the mode list works.
- **The guard can over-refuse** a message that quotes an instruction. It
  fails safe: the player rephrases or uses the mode list.
- **Nicknames go stale** between the owner's refreshes.

### Still open

- **Premium:** if the builder is ever paid, it may only be the faster way to
  create a bet, from the same suggested lines as the free form, so payers get
  no information advantage. Charging money in a points app is a legal and
  positioning question to settle first.
- Jev is early access: rate limits, SLA and data retention are undocumented.
  Keep it behind one interface so the model can be swapped.

**Exit check:** the prototype's evals pass against the real endpoint, and the
human smoke test above.

## Phase 5: MVP hardening and production (before launch)

### 5.1 Security hardening

- [ ] The owner's security list (to come: ask for it).
- [ ] Finish the security review of the production profile: headers,
  cookies, origins, secrets and exposed routes. Already done: the enforced
  CSP (the build hashes the shell's inline scripts), forwarded addresses
  trusted only from Caddy (a forged `X-Forwarded-For` checked against
  `caddy:2.10.2-alpine`; re-check if Caddy ever gets `trusted_proxies`),
  age-encrypted backups to an upload-only S3 bucket.
- [ ] Optional: serve over IPv6 too (an IPv6 subnet on the edge network, with
  Caddy's IPv6 address trusted as well).

### 5.2 UI cleanup

- [ ] The owner's UI list (to come: ask for it).

### 5.3 Production setup

- [ ] GitHub Actions: a test workflow on pushes and pull requests (backend
  suite with Docker, client tests, lint, types, docs build), and a release
  workflow on version tags (build for the server's CPU, push to GitHub's
  container registry, deploy). The web image needs
  `--build-context caddy=infra/caddy` (the Compose file passes it). Prune old
  images (private storage is limited on the free plan).
- [ ] The server (ADR 0008): one Lightsail 2 GB instance running the Compose
  stack, HTTPS on `p2picks.com` (`www` redirects), DNS on Cloudflare (DNS
  only). Runbook: docs, "Production".
- [ ] **Owner:** create the Google OAuth client in a Google Cloud project that
  can be transferred (not tied to a personal account). Set the consent
  screen's app name, the Terms and Privacy URLs, and the redirect URI
  `https://<domain>/api/auth/oauth2/callback/google`. Add a separate test
  client for `http://localhost:5173` to try it in dev.
- [ ] **Owner and a lawyer:** review the Terms and Privacy drafts
  (`client/src/features/legal/`). Fill in governing law and the retention
  periods, then set `DRAFT` to false in `legal/operator.ts`.
- [ ] Google sign-in, known limitation: signing in with Google doesn't end the
  browser's earlier session (the return from Google can't see the
  SameSite=Strict cookie). It still expires or ends at sign-out. Fix if it
  matters: revoke it from the welcome or home page's first request.
- [ ] Before any email beyond account notices (for example re-engagement): an
  unsubscribe setting, and a Privacy Policy line about it.
- [ ] If production uses TLS to PostgreSQL, set it in the JDBC URL or Hikari's
  `data-source-properties`. The realtime listener copies those.
- [ ] Retry-key rotation and recovery. Today, replacing the key makes protected
  writes fail closed and invalidates chat cursors.
- [ ] Observability: metrics, logs and alarms on a hosted service. Watch:
  - realtime listener reconnects (`RealtimeListener`), also shown on the
    admin Perf tab
  - the feed scheduler's budget use, backoffs and stale datasets per league
    (`FeedScheduler`, `sports_feed_status`)
  - lock and resolution failures (`BetLockWorker`, `SportsResolutionWorker`)
  - connected sockets (`RealtimeSessions`)
  - limit rejections (`RateLimits`)
- [ ] **Human smoke test** on the production server before launch: sign up
  with Google on a phone, join a table, propose and settle one bet of each
  kind, sign out of other devices, and check the Terms and Privacy pages.

## Phase 6: Clean V1 and launch (last before the MVP)

The last pre-MVP pass, right before production goes live. Afterwards the code,
schema and docs read as one fresh version 1 with no leftovers from earlier
designs. Git history stays.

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
  explain choices still in force; ADR 0003 still mentions the removed sign-in
  throttle), remove history notes and LAN-era wording, check every page
  describes the current state.
- [ ] Set the version to `1.0.0` (backend and client), wipe the databases, and
  tag `v1.0.0` for the first production deploy.

**From that deploy on, the no-backwards-compatibility rule ends.** The
versioning process replaces it:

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
  from existing tables plus a daily rollup table.
- [ ] Onboarding and retention work, guided by the metrics.
- [ ] Ready for a new operator: the domain, Google OAuth client, BallDontLie
  key and AWS project held in accounts that can be transferred (a business
  account rather than a personal one; ask a lawyer about the entity and the
  points-only terms before any sale or paid feature).
- [ ] Optional: serve the static client from S3 and CloudFront.

## Backlog (no phase yet)

- [ ] Audience lookups run on every instance even when no member is connected
  there. This only matters with more than one instance.
- [ ] Default React Query `staleTime` (approved 2026-11-23). First give the
  queries without a realtime invalidation `staleTime: 0`.

## Decisions for the owner

### 1. Encrypt picks at rest

Picks are stored in plaintext, so anyone with infrastructure access can read
open picks.

- **For:** protects pick secrecy before lock from whoever runs the server.
- **Against:** it complicates every pick query (counts, lock-time reveal,
  resolution), and the key would live on the same server, so it protects
  little against the operator.
- **Recommendation:** not for the MVP. Write the operator-access policy down
  instead.

### 2. Data retention

How long to keep archived tables' data and a deleted account's data.
Archives are hidden after 90 days but never deleted, and deleted accounts
keep their tombstone and history.

- **For a policy now:** a production privacy baseline, decided once.
- **Against:** the points ledger must stay zero-sum, so history can be
  anonymized but not removed.
- **Sports history:** `game_snapshots`, `player_stat_snapshots`, plays and
  line history only ever grow, faster at 5-second polling. Recommendation:
  keep the current and previous season, then delete (or compact to final
  lines) in the same cleanup job.
- **Decide:** the periods (for example, remove archive chat after 1 year and
  anonymize deleted accounts at once), then build the cleanup job.

## Standing decisions (still guide open work)

- **Hosting:** one Lightsail 2 GB server running the Compose stack, about
  $12.50/mo (about $35/mo in all with both BallDontLie plans and the domain).
  Move the database to RDS later only if data or downtime demands it. ADR
  0008.
- **Sign-in:** Google directly from Spring Security; anyone with a Google
  account can join; admins are allowlisted Google accounts; no passwords in
  production. Player sessions 30 days, sliding (90-day cap); admin sessions
  12 hours.
- **Cloudflare:** DNS only (grey cloud). Caddy gets the Let's Encrypt
  certificate itself. Switch to the proxy later only if attacked.
- **Backups:** a nightly `pg_dump`, encrypted with age, to an S3 bucket the
  server can only upload to (30 days kept), plus Lightsail's daily snapshots.
- **Deploys:** GitHub Actions, no Jenkins. Version tags build both images,
  push them to GitHub's container registry, and the server pulls and
  restarts. The nightly backup-restore check runs on the server.
- **Usage metrics:** our own, in PostgreSQL, on an admin tab. No third-party
  tracker.
- **Premium:** if it ever exists, it's only easier bet creation. Market lines
  are for every player.
- **BallDontLie:** GOAT for both leagues, billed monthly. The NFL drops to
  Free the day after the Super Bowl and back to GOAT the week before the
  regular season, by hand with the runbook in Production.
- **Points language:** never book names, odds, prices, links or "Vegas" in
  the UI, API or stored tables.
- **Not planned:** a live play feed on tickets, a "Who wins" mode (a 0 spread
  covers it), past seasons of sports data.
