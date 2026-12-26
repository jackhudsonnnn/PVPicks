# Backend

A Spring Boot backend for P2Picks. The `dev` profile is for local
development: it binds to `127.0.0.1`, and you must not expose it to a
network. The `prod` profile runs behind Caddy on one server
([Production](/production)) and starts only when its settings pass the
startup check. Any other profile refuses to start.

What is implemented and what is planned:

- [Project status](/status): available features and gaps.
- [API behavior notes](/reference/api-notes):
  per-endpoint behavior, retry protection and known limits.
- [Domain rules](/reference/domain-rules) and
  [architecture](/architecture): invariants, lock order and boundaries.
- `backend/api/openapi.yaml` (<a href="/docs/source/openapi.yaml" download>download</a>) and
  `backend/api/realtime.schema.json`: draft contracts that
  include planned operations, not an implementation inventory.

## Code layout

```text
backend/
  app/                    Spring Boot application: one Modulith module per package
    src/main/java/com/p2picks/app/
      P2PicksApplication.java
      users/              profile, user search and lookup
      social/             follows/blocks, invitations, invite preferences
      tables/             create, profile, settings, members, hosts, permissions,
                          archives, reads
      chat/               message windows, sending, reactions, read state
      bets/               U2Pick proposal/pick/lock/resolution, pot split and settler
                          rules, bet reads (per table and GET /me/bets), table
                          balances, lock worker; sports modes; the card games
                          (CardGames: seats, storage, locking, the move frame
                          and results, shared by Jackblack and Hold'em)
      points/             each member's points (TablePoints), starting points,
                          top-ups, Settle table, standings and Settled ticks
      sports/             sports feed (BallDontLie), game history, players and
                          player stats, GET /ticker, the admin sports explorer
      delivery/           the event listener (PostgreSQL LISTEN) and the STOMP
                          WebSocket gateway (/ws) with its audience checks
      feedback/           feedback submission and the admin inbox
      admin/              player audits and the audit log, request timings
                          (/perf, /admin/perf) and runtime gauges
      moderation/         reports (POST /reports) and the admin moderation queue
      accounts/           freeze/unfreeze and account deletion across modules
      devdata/            dev sports data: scenario files and recorded chunks
      demo/               the dev demo world: users, history, games, bots, reset
      config/             the mode (dev, prod) and GET /config, Flyway, developer docs
      common/  security/  shared infrastructure (open modules): IdempotencyGuard,
                          Outbox/OutboxEvent, Counters, ApiErrors, PostgresText;
                          sessions, filters, MutationAuthentication
    src/main/resources/   application config and Flyway migrations (db/migration)
    src/test/java/        tests mirror the main packages; IntegrationTestSupport
                          holds the shared container, Spring context and helpers
  shared/kernel/          Money: exact integer-cent value type (plain Java library)
  api/                    draft OpenAPI and realtime contracts
```

### Module rules

Each package's `package-info.java` marks it as a Spring Modulith module and
states what it covers. Feature modules also list their `allowedDependencies`;
for example `tables` may use `chat`, `points`, `common` and `security`.

- A module's **public types are its API**. Everything else stays package-private,
  so a class becomes visible to other modules only by being made public.
- Feature modules depend only on the modules they declare. The graph must stay
  acyclic, and `common` and `security` must not depend on feature modules.
- Record events with `common.Outbox` and an `OutboxEvent` constant, and add chat
  messages from other modules with `chat.ChatMessageWriter`. A test fails if any
  other class calls `pg_notify` or writes the `chat_messages` table directly.
- The pot and U2Pick settler calculators are pure Java: no Spring, JDBC or
  other modules.
- `ModuleArchitectureTest` enforces all of this; `MODULES.verify()` names the
  offending class when a rule is broken. When adding a module, create its
  package with a `package-info.java` and add it to the test's module set.
- The database is not yet divided along module lines: many queries read or lock
  other modules' tables inside one transaction. The
  [architecture guide](/architecture#modules-and-data-ownership)
  maps which module owns each table.

Every error body is `{code, message}` (`ApiErrors.error`). The server owns the
wording: `message` is one points-language sentence that says what to do next,
and clients show it as is, so no error is worded twice. A 429 is
`Refusal.tooMany(code, reason, seconds)`, whose message ends "Try again in N
seconds/minutes/hours" and which sets `Retry-After`. A request the server
can't read is `ApiErrors.unreadable()`; a card game setting out of range is
400 `invalid_settings` with the range (`RuleInput.BadSetting`). Spring's own request errors (an unreadable
body, an id that isn't a UUID, a missing parameter, an unknown path, the wrong
method) get the same body with their real status from `common.FrameworkErrors`,
and the security chain lets the servlet's error dispatch through, so a
signed-in player's error is never reported as a 401 (which the client reads as
a signed-out session). A field players type into has a `common.TextRule` (or `OptionsRule` for a
list of answers) in its module's `*Forms` class (`ChatForms`, `BetForms`,
`TableForms`, `ReportForms`, `FeedbackForms`, `UserForms`):
the limits and the sentence for each problem. The controller checks with it
and answers 400 `bad_request` with that sentence, and `GET /config` sends every
rule for the app's live hints, so the numbers and wording live in one place.
Lengths are code points after trimming. Filters that answer before any controller (session,
origin, CSRF, body size, rate limits) write the same body with
`ApiErrors.write`. No response is stored by browsers: Spring Security adds
`Cache-Control: no-cache, no-store, max-age=0, must-revalidate` to every
response that doesn't set its own (only `GET /gifs` does), so controllers
don't set it. Mutations that support retries call
`MutationAuthentication` and `IdempotencyGuard` inside their transaction.
`MutationAuthentication.lockActive` checks the session once, holding its row
(`FOR SHARE`, so a revoke waits for the write), and checks the session's and
the token's expiry again just before commit; a lapsed session anywhere in the
write is a 401 from `security.SessionErrors`, so no write checks it again
step by step.

A write service returns `common.WriteOutcome` (done, or replayed for a
retry key that already succeeded) and throws for everything else, beside the
rule: `Refusal.notFound` / `Refusal.forbidden` with the player's message, a
409 from `IdempotencyGuard.claim` when a key is reused with different
details, and a signed-out 401 from `MutationAuthentication.lockActive`. A
refusal with its own code (a closed bet, not enough points, a card game's
"isn't your turn") is a `common.Refusal` too. Throwing rolls the write back,
and `common.ApiErrorHandlers` answers it, so controllers have no per-refusal
catches and no outcome mapping. A write's `Idempotency-Key` header is read by
`@RetryKey` (`common.RetryKeyResolver`), which answers 400
`bad_idempotency_key` before the controller runs. Request bodies are
records read with `common.JsonBodies` (no unknown fields, required fields
present and non-null, an optional field's null the same as leaving it out, no
type coercion): every controller reads its body this way, never field by
field. Anything else throws `JsonBodies.Unreadable`, a 400 the handlers answer,
so controllers don't catch it; a record constructor's own `Refusal` (a mistake
the player can fix) passes through with its message.

## Local setup

Requires Java 21, Docker with Compose, `openssl` and Node.js 22.12+ (for the
docs build). On this machine the approved project-local JDK can be selected
from `backend/`:

```sh
export JAVA_HOME="$PWD/.tools/jdk-21/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
export GRADLE_USER_HOME="$PWD/.tools/gradle"
```

Install the documentation dependencies once from the project root with
`npm ci --prefix docs`. Gradle builds the docs into the application resources;
pass `-PdocsPrebuilt=true` to reuse an existing `docs/site/.vitepress/dist`.

### Run with Compose

The root `README.md` has the quick start. From the project root,
`docker compose up -d --build` starts everything in `compose.yaml` (which
includes `infra/compose/docker-compose.dev.yml`): PostgreSQL, the
backend (serving these docs at `/docs/`) and the client. Run
`./scripts/provision-dev.sh --init` once first.

- `--init` creates `infra/compose/.env` from `infra/compose/.env.example`
  (every setting the stack reads, with defaults) with a random database
  password, plus the session signing key (`infra/compose/.env.auth`) and the
  retry-fingerprint key (`infra/compose/.env.idempotency`). It keeps existing
  files. They're git-ignored and owner-only: never share or commit them.
- There are no dev passwords. An empty database gets the demo world on
  startup (250 demo users (200 regulars and the 50-person crowd) plus newbie, intermediate, pro and admin), and
  the sign-in page signs you in as the demo admin, who can Sign in as anyone. **Reset data** on the Dev
  page wipes app data (sports data stays) and reseeds it. See
  [Demo world](/demo-data). The demo exists only in the dev profile (`pvpicks.demo.enabled`
  in `application-dev.yml`; tests turn it off). Demo users are played by bots
  (`demo/DemoBots`) through the real services; `pvpicks.demo.bots.enabled=false`
  turns them off. Nobody has a password: outside the demo, everyone signs in
  with Google.
- Keep the retry key with its database. Replacing a used key makes protected
  mutations fail closed and invalidates chat cursors; rotation and recovery are
  not implemented.
- Compose requires `PVPICKS_DB_PASSWORD` in `infra/compose/.env` or the
  shell. `PVPICKS_PORT` (default 8080) changes the backend's loopback
  host port, and `PVPICKS_CLIENT_PORT` (default 5173) the client's. The backend
  accepts browser calls from `PVPICKS_DEV_ORIGIN` (default the client's
  address).
- PostgreSQL is published on loopback at `PVPICKS_DB_PORT` (default 5433) for a
  local client such as pgAdmin: database and user `p2picks`, password
  `PVPICKS_DB_PASSWORD`.
- `docker compose logs -f backend` follows the backend's log; `down` stops
  everything and `down -v` also deletes the PostgreSQL volume.

### Reset

- **App data:** **Reset data** on the Dev page wipes users, social, tables,
  bets, chat and points, keeps sports data (games, players, stats), and
  reseeds the demo world. Everyone is signed out.
- **Everything:** from the project root, `docker compose down -v`, then
  `docker compose up -d --build --wait`. Startup migrates the empty database and seeds the
  demo world. The next poll restores yesterday's to tomorrow's games, but
  finished games' player stats are gone. The local key files, `infra/compose/.env`,
  `recordings/` and `dev/sports/` are untouched; there's nothing to
  re-provision.

### Run outside Compose

Run `./gradlew :app:bootRun --args='--spring.profiles.active=dev'` with
`PVPICKS_SESSION_SECRET` (from `.env.auth`),
`PVPICKS_IDEMPOTENCY_SECRET` (from `.env.idempotency`), `PVPICKS_DATASOURCE_URL`, `PVPICKS_DB_USER`,
and `PVPICKS_DB_PASSWORD`. Compose does not publish the service ports.
For a browser origin other than `http://127.0.0.1:8080`, set
`PVPICKS_DEV_ORIGIN` to the exact loopback origin (the Vite client uses
`http://127.0.0.1:5173`).

The browser flow is: `GET /auth/csrf`, then sign in with Google (below), or
in dev with `POST /dev/demo/sign-in`; every write carries the token in
`X-CSRF-TOKEN` and a same-origin `Origin`; fetch a new token after sign-in
and sign-out. A refused token
answers 403 `bad_csrf` (a refused origin is `forbidden`), so the browser,
which keeps one token, fetches a new one and resends once. A stale or revoked
session cookie never blocks these ways in (`security.JwtCookieFilter`), so a
player whose session ended can sign straight back in.
Sessions are HttpOnly, SameSite=Strict cookies. Dev-picker sessions last eight
hours. Google sessions (below) last 30 days for players,
renewed once a day while used (`auth_sessions.renewable`; the filter re-issues
the cookie under the same session id, and the database allows one renewal a
day per session whichever token is presented) but never past 90 days from
sign-in (`Sessions.MAX_AGE`), and 12 hours for admins, never renewed.
Each signed-in request checks its session with one query: `JwtCookieFilter`
confirms the session is live (not revoked or expired, the account active) and
loads the account's role, which the authorization rules read as `ROLE_PLAYER`
or `ROLE_ADMIN`. Reads take that as settled and use the viewer's id as given;
they don't check the session again. Writes lock it again
(`MutationAuthentication`), and realtime subscriptions recheck it
(`delivery.RealtimeAccess`), since a socket outlives the request that opened it.
The paths that skip the filter (the ways in, health, `/config`, `/dev/*`, and
Google sign-in's `/auth/oauth2/*` and `/auth/google/*`) are
`JwtCookieFilter.SESSION_FREE` and `SESSION_FREE_PREFIXES`, pinned by a test: nothing private may be served
there.
They are `Secure` in production and not in dev, which uses HTTP. When
secure, every cookie the server sets carries the `__Host-` prefix
(`__Host-session`, `__Host-XSRF-TOKEN`, the Google
cookies; `SessionCookies.name`), so a sibling subdomain can't plant one.
There are no passwords, sign-in codes or refresh tokens. Sign-in's own limits
are in [Limits and events](/limits-and-events#_1-sign-in-limits-built).

#### Google sign-in

Built for production ([ADR 0008](/adr/0008-production-hosting-and-sign-in));
it's on when `PVPICKS_GOOGLE_CLIENT_ID` and `PVPICKS_GOOGLE_CLIENT_SECRET` are
set, and `GET /config` says `googleSignIn: true`. It's the
OAuth 2 code flow with PKCE through Spring Security's client
(`security.GoogleSignIn`):

1. Continue with Google loads `/api/auth/oauth2/google`, which sends the
   browser to Google. The request in progress (state, nonce, PKCE verifier)
   rides in a signed, 10-minute `google_request` cookie, so nothing is kept on
   the server.
2. Google sends the browser back to `/api/auth/oauth2/callback/google`.
   Spring checks the state, swaps the code for an ID token and checks its
   signature, issuer, audience, expiry and nonce. Only the token's `sub`,
   `email` and `email_verified` are used; Google's access token is dropped.
3. `security.GoogleAccounts` looks the account up by Google subject id (never by
   email). Every return lands on `/welcome` with a signed, 10-minute
   `google_pending` cookie. An active account is signed in from there
   (`POST /auth/google/sign-in`): the session is issued on the app's own
   request rather than on the return from Google, because only that request
   carries the browser's SameSite=Strict session cookie, so the earlier session
   (whoever's it was) ends. The cookie signs in once: its id is recorded in
   `counters` for its 10 minutes, so a copy can't mint more sessions. A new person picks
   a username and tick "I'm 18 or older and agree to the Terms and Privacy
   Policy" (`POST /auth/google/sign-up`). Joining needs the admin's approval:
   for anyone but an admin that files a request in `signup_requests`
   (`security.SignupRequests`; 202 with what to do next, nothing signed in),
   with the share link they opened first, if any (`security.SignupLinks`),
   and approving it in the admin portal creates the account with its Google
   id, verified email, username and `terms_accepted_at`. A later sign-in with
   a request still waiting says so on `/welcome`. An admin's call creates the
   account and signs it in. A repeat of that call
   (409 `already_signed_up`) opens nothing. A frozen account, a cancelled
   sign-in or a former admin also land on `/welcome`, with the reason. A return
   that doesn't match the browser's own `google_request` cookie (a forged link)
   never replaces a sign-up in progress.

Admins are the Google accounts whose verified email is in
`PVPICKS_GOOGLE_ADMINS` (comma-separated), checked at every sign-in, so
removing an email stops that admin's next sign-in, and at startup, which ends
the sessions of admins no longer listed. An admin is pinned to the first Google
account that claimed the email: another Google account showing the same email
is refused (409 `admin_taken`). Deleting an account clears
its Google id and email. Google's console needs
`<origin>/api/auth/oauth2/callback/google` as the redirect URI.

To try real Google in dev, create a test OAuth client with
`http://localhost:5173/api/auth/oauth2/callback/google` as its redirect URI,
set `PVPICKS_DEV_ORIGIN=http://localhost:5173` and the two Google variables in
`infra/compose/.env`, rebuild, and open the app at `http://localhost:5173`.
Tests use `FakeGoogle`, a local stand-in that signs real ID tokens.

The handbook is served unauthenticated at `http://127.0.0.1:8080/docs/`.

## Safety

- Startup applies pending Flyway migrations. The dev environment is local and
  disposable (see the root `CLAUDE.md`), so resetting it is fine; any future shared or
  production database needs backups and approval first. Flyway does not
  baseline an existing nonempty schema.
- The schema is `V1__baseline.sql` (V1–V47 squashed 2026-11-23) plus
  `V2__beta8.sql` (beta.8: drops the `bet` chat message kind, adds
  `suggestion_models`, `suggestion_teaching`, `bet_votes` and two
  `suggestions` columns) and `V3__running_totals.sql` (beta.10: each
  member's running points totals, `member_points`, kept by a trigger) and
  `V4__beta11.sql` (beta.11: a second subject on chat notices, for "alex,
  sam and 3 others were added", and an index on ledger entries by table and
  time for past settles), `V5__followers_invites.sql` (beta.12: the
  `followers` invite setting and `table_invite_mode`, the one rule for how a
  host may add someone), `V6__signup_requests.sql` (beta.13: joining
  needs the admin's approval, `signup_requests`), `V7__share_links.sql`
  (beta.13: friend and table invite links, `share_links`) and
  `V8__signup_links.sql` (beta.15: the link a sign-up request came from,
  `signup_requests.link_id`).
  Before the beta, V1 was edited in place and the
  dev database wiped. Production keeps its beta data, so beta changes ship
  as forward migrations the owner approves; a migration is never edited once
  deployed, and the MVP reset folds them into V1. From the MVP on, changes are
  new migrations and applied ones are never edited.
- The database role needs permission to install the `citext` extension.
- The bet lock worker is on by default in the dev profile: it scans at
  startup and then five seconds after each scan, locking every pick bet
  (U2Pick and the sports modes) in the connected database whose deadline and
  10-second exit window have passed. Card games lock on their own clock.
  `PVPICKS_BET_LOCK_WORKER_ENABLED=false` turns it off.
- Realtime events need no worker: each instance's listener holds one extra
  database connection (outside the pool) that `LISTEN`s for them. Expired
  limit counters are deleted every five minutes; daily jobs delete retry records older than 7 days
  (`pvpicks.idempotency.retention`) and sign-in sessions that ended over 30
  days ago (`pvpicks.sessions.retention`), keeping each account's newest for
  the admin audit's "last sign-in".
- The bet box calls its models (Jev and DeepSeek, through OpenRouter) only
  when `PVPICKS_OPENROUTER_API_KEY` is set (`pvpicks.bet-box.api-key`; keep it
  in the ignored `infra/compose/.env`, never in source). Without it the box is
  hidden and the mode list works as always. Tests never call the models
  (the shared context blanks the key); `BetBoxEvalTest` runs the eval sets
  against them on request (`backend/app/src/test/resources/betbox/evals/`).
  Bet entry log rows older than 90 days are deleted daily (`BetBoxRetention`).
- Retention jobs (daily, idempotent, on every instance): an archived table's
  chat, read positions, invites and member snapshot go a year after archiving
  (`tables/ArchiveRetention`; its members, bets and points records stay), and
  finished games from before the previous season are compacted to their final
  score, final stats, last scoreboard snapshot and closing lines
  (`sports/SportsHistoryCompaction`, 500 games a run). Suggested bets served
  and never sent are deleted after 30 days (`suggestions/SuggestionRetention`,
  04:50); a sent one stays with its bet. The Privacy page states
  these periods; `*PrivacyTest` and `PrivacyPromisesTest` fail when code and
  page disagree.
- The sports feed calls BallDontLie only when `PVPICKS_BALLDONTLIE_API_KEY` is
  set (keep it in the ignored `infra/compose/.env` or the shell, never in
  source). Dev passes the key to the backend only when started with
  `PVPICKS_DEV_REAL_SPORTS=1` (see Getting started), so a plain dev stack
  never spends production's requests. Each league's plan (`PVPICKS_BALLDONTLIE_PLAN_NBA` and `_NFL`:
  `FREE`, `ALL_STAR` or `GOAT`) decides which datasets are polled and how
  often, and the feed scheduler spends at most
  `PVPICKS_SPORTS_BUDGET_PER_MINUTE` requests per league and minute (0: half
  the plan's cap; dev defaults to 5, since it shares the key). Live scores
  count as available only while every league has polled successfully within
  `PVPICKS_SPORTS_FRESHNESS` (default `PT3M`); after that the ticker and game
  pickers say scores are unavailable. With
  `PVPICKS_SPORTS_RECORDING_DIR` set (Compose sets it), every raw response is
  saved as its own file in the git-ignored `recordings/sports/`, as
  `<league>/<New York date>/<UTC timestamp>_<endpoint>.json`. Names sort in
  receive order, so replay can read them in name order.
- The scheduler (`FeedScheduler`, every 2 seconds on one instance) runs the
  most overdue work first: the scoreboard, player stats for live games and
  for finished games every 15 minutes for six hours after they start (to
  catch corrections), the next page of a league's active-player list
  (refreshed every `PVPICKS_SPORTS_PLAYERS_INTERVAL`, default `PT10M`), and
  season averages. Backoff, cursors and last runs are kept per league and
  dataset in `sports_feed_status`, so they survive a restart. A rate-limited
  response pauses the league for a minute. Details:
  [Player stats](/player-stats#source-and-plan).
- `GET /ticker` is cached in each instance's memory. A poll that changes a
  game invalidates it when its event arrives; otherwise entries live
  `PVPICKS_TICKER_CACHE_TTL` (default `PT5S`). Code or scripts that write
  `games` without `GameSync` must call `TickerCache.invalidate()`.
- Dev sports data (dev profile): with `PVPICKS_DEV_SPORTS_DIR` set (Compose
  mounts `dev/sports` there), the `devdata` module plays scenario files and
  recorded chunks as `DEV-` games through the same game and stats sync, and the
  app shows a Dev page to control them. `PVPICKS_DEV_SPORTS_TICK` sets how often
  (default `PT2S`). The stats poller skips dev games. See
  [Dev sports data](/dev-sports-data); cut chunks with `scripts/cut-sports-chunk.py`.
- Dated copies of the provider's OpenAPI specs live in `api/providers/`;
  `ProviderContractTest` checks trimmed real responses against them. When it
  fails, re-download the spec and re-check the mapping in the `BallDontLie*`
  dataset class for that endpoint.
- Privileged database operators bypass application rules (including the role
  guard trigger) and can read plaintext picks.

## Database notes for new writers

The schema does not enforce every invariant; transactional writers must:

- acquire affected user rows in UUID order before table, bet or ledger locks
  when reading or changing anyone's points;
- preserve host continuity and invitation eligibility (host, follow, block and
  preference rules) when adding members or invitations;
- normalize usernames or cast parameters to `citext`, because JDBC binds
  strings as `varchar`;
- write ledger entries as append-only, zero-sum rows per bet;
- send events through `common.Outbox` in the same transaction. They go out on
  commit, in commit order, at most once: an instance that was reconnecting
  misses them and makes its clients refetch instead. Never put picks, message content or
  other private data in a payload that a realtime invalidation could expose;
  invalidations are built in `delivery.RealtimeConsumer`.

## Tests

From `backend/`:

```sh
./gradlew test                 # all projects
./gradlew :app:test            # application only
```

Application integration tests share one Spring context and start a PostgreSQL
Testcontainer once per run, so Docker is required. They never
use the dev database. See the [test guide](/reference/test-guide)
for what each suite covers and how to run the opt-in frontend integration tests.
