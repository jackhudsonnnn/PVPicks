# Pending (delete this file when everything here is done)

The working list through the MVP and the Traction milestone. The docs
describe what's built and keep the long-term product ideas
(`docs/site/roadmap.md`, "Later"); near-term work and open decisions live
here. Background on the 2026-12-17 cost work (Kafka and Redis removed, events
on PostgreSQL NOTIFY, limit counters in an unlogged table, Home refresh every
5 s): `docs/site/limits-and-events.md`, ADR 0002 and 0003.

**Goal (owner, 2026-12-17):** grow traction, then possibly sell the app. The
docs say this neutrally (a Traction milestone, ready for a new operator).
That favors portable parts, transferable accounts, usage metrics and runbooks.

## Decided (2026-12-17)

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
- **Decide:** the periods (for example, remove archive chat after 1 year and
  anonymize deleted accounts at once), then build the cleanup job.

## Sports data on GOAT (decided 2026-12-18)

GOAT is bought for the NBA and the NFL (monthly, about $80/mo while both
seasons run). It's a flat price with no per-request cost: 600 requests a
minute per league. Everything below fits in a few percent of that, and the
current server handles the storage. Docs: `player-stats.md` (Source and
plan) and ADR 0005 say GOAT is bought and these features are planned.

**Decided:**

- **Build order:** the data foundation before the MVP launch (the schema is
  still V1-only, so the new tables are free to add now). The features follow
  after launch.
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
- **Polling:** about every 5 seconds during live games, from live box scores
  (every live game in one request), replacing the per-game stats rotation.
  Dev keeps its slow defaults, since it shares the key's budget.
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

### Before the MVP: data foundation

- [ ] **Per-league plan setting** (`PVPICKS_BALLDONTLIE_PLAN_NBA`, `_NFL`, ADR
  0005): it decides poll rates, which endpoints are called and which modes are
  offered, so dropping the NFL to a lower plan off-season is only a
  config change. Modes that need GOAT hide on a lower plan.
- [ ] **Live polling about every 5 seconds** from live box scores, replacing
  the per-game stats rotation. Retune the lock delay (`PVPICKS_SPORTS_LOCK_
  DELAY_MULTIPLIER`) and the docs' request budget.
- [ ] **Play-by-play ingestion:** a plays table (game, order, period, clock,
  type, scoring flag, score after, team, participants), polled for live games
  and kept after Final for corrections.
- [ ] **Odds and player-prop ingestion:** median per game and market across
  sportsbooks only, stored when it changes, with the newest source time for
  the staleness rule. Before games every few minutes, live about every 30 to
  60 seconds.
- [ ] **Injuries and lineups ingestion** for the picker tags.
- [ ] **Current-season backfill** of games, stats and plays, in the background
  and resumable (minutes at GOAT rates). This replaces the old Sports item.
- [ ] Provider specs and contract tests for the new endpoints (ADR 0005
  pattern), recordings, and dev replay of plays and odds.
- [ ] Docs: `player-stats.md` (sources, polling, storage), `dev-sports-data.md`,
  `limits-and-events.md` if load changes, and ADR 0005 marked implemented.

### After the MVP: features

- [ ] **Suggested line** prefilled in the propose form for spreads, totals
  and player props, with the staleness rule. The bet stores its projected
  line; bet details show it behind the (i).
- [ ] **Whole-number lines:** the form steps 0.5 and the server accepts whole
  lines; a tie washes. Update `reference/domain-rules.md` (the .5 rule and
  the Push row) and the fairness check on ties.
- [ ] **Injury tags** in the player picker.
- [ ] **Bet box:** use the suggested line when none is said, plus the toasts
  (see Natural-language bet builder).
- [ ] **Next Score and King Of The Hill from play-by-play**, with the stat
  totals as the fallback; rewrite their edge-case tables and tests. Run the
  fairness-auditor on the diff.
- [ ] **Predict Drive:** finish it on play-by-play and remove "Coming soon".

## MVP: security hardening

- [ ] Your security list (to come).
- [ ] Self-host the fonts (today every visit loads Google Fonts, which sees
  each visitor's IP address). Then drop the Privacy Policy's Google Fonts line
  and the CSP's `fonts.googleapis.com` and `fonts.gstatic.com` sources.
- [ ] Revoke a single session ("sign out of other devices"). Freezing and
  deleting an account already end every session.
- [ ] Security review of the production profile before launch: headers,
  cookies, origins, secrets and exposed routes.
  - Done on `prod-prep`: the Content-Security-Policy is enforced (the build
    hashes the shell's inline scripts), and Tomcat trusts forwarded addresses
    only from Caddy's fixed address.
  - Still to test: a forged `X-Forwarded-For` doesn't change what the
    throttles see (Caddy ignores incoming forwarded headers by default, since
    no `trusted_proxies` is set).
  - Done: uploads are encrypted with age to a public key; the private key
    stays in the owner's password manager.
  - Done: the bucket is a plain S3 bucket (decided 2026-12-18, not a
    Lightsail bucket, whose keys can always delete), and the server's key can
    only upload. S3's lifecycle rule expires copies after 30 days. Setup
    files: `infra/backup/aws/`.
  - Optional: serve over IPv6 too (an IPv6 subnet on the edge network, with
    Caddy's IPv6 address trusted as well).

## MVP: UI cleanup

- [ ] Your UI list (to come).

## MVP: production setup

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

  Also show listener reconnects on the Perf tab.

## MVP: clean V1 before launch (decided 2026-12-18)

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

## Natural-language bet builder (next: build it from the prototype)

A player types "Curry over 4.5 threes, 2 pts" in a text box at the top of the
Propose sheet and lands on the Preview, filled in. There's no confirm step and
no chat: the Preview is the check, and Back opens the filled-in setup.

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
  A spread, total or prop with no line said takes the suggested line (see
  Sports data on GOAT) and still opens the Preview.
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
  games, rosters and settings. Modes and leagues the host turned off are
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

## Traction (after the MVP)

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

## Sports

- [ ] Drop the NFL to a lower plan in mid-February (the end of its season) and
  back to GOAT in August, once the plan setting is built (Sports data on
  GOAT).
- [ ] Event-driven sports resolution (matters more once polling runs every 5 s:
  the 30-second scan and the 15-second ticket poll then set how live it feels):
  1. `GameSync` and `StatsSync` emit per-game events.
  2. The instance holding the resolution lease resolves only that game's
     pending bets, from a `CommittedEvent` listener.
  3. The 30-second scan becomes a slow sweep, for time-driven cases and
     events missed during a reconnect.
- [ ] Live sports tickets poll `/bets/{id}/live` every 15 s (about 20 requests a
  minute per Home viewer). Refresh them on those per-game events instead.

## Load and code

- [ ] Audience lookups run on every instance even when no member is connected
  there. This only matters with more than one instance.
- [ ] Default React Query `staleTime` (approved 2026-11-23). First give the
  queries without a realtime invalidation `staleTime: 0`.

## Housekeeping

- [ ] Leftovers from the LAN removal (2026-12-17), all minor:
  - `infra/compose/.env.auth` (local, git-ignored) still holds an unused
    `PVPICKS_CODE_SECRET` line. Delete the line; nothing reads it.
  - ADR 0003 still names "the sign-in throttle" as a `counters` user. It's a
    dated record, so leave it or add a one-line note.

- [ ] Delete the dumps taken before the 2026-12-17 wipe once nothing needs
  them: `recordings/lan/2026-12-17-lan-before-postgres-only.sql`,
  `recordings/dev/2026-12-17-dev-before-postgres-only.sql`.
