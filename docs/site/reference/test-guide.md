# Test guide

Run frontend tests with `npm --prefix client test`. They cover backend session,
tables, betting, receipts, chat, the ticker, realtime handling, the demo
picker and Dev page, storage isolation, betting calculations, chat unread
state, settlement warnings and toasts. A test renders with `testQueryClient()`
(`src/test/render.tsx`: the app's query client without retries) and signs
in with `signInForTests(user)` (`src/test/signed-in.ts`); components read that
user through `useUser()` as they do in the app.

Run backend tests from `backend/` with `./gradlew test` (all projects) or
`./gradlew :app:test`. Integration tests use disposable PostgreSQL, Redis and
Kafka containers, started once per run; they do not target the shared
development database. Test classes live in the same package as the code they
cover.

- Feature integration tests extend `IntegrationTestSupport`, which owns the
  containers, the single shared Spring context and common HTTP helpers
  (`loginAs`, `csrf` and request builders). Do not change the context
  configuration in a subclass; that would start a second context.
  - `security.AuthIntegrationTest`: login, CSRF/origin, session expiry,
    role-based route access and the failed sign-in throttle.
    `security.LanSecurityTest`: the lan profile's HTTPS origin and Secure
    cookies. `security.LoginThrottleIntegrationTest` runs the throttle's
    Redis scripts with small limits: 64 simultaneous attempts get exactly
    the limit through, and right attempts are taken back.
    `security.LoginThrottleOutageTest` points the throttle at a Redis port
    nothing listens on, or one that times out: attempts still count and
    block, and the admin can still list and unlock.
    `security.LocalCountersTest` covers those in-memory counters on a
    hand-moved clock, simultaneous attempts included.
    `security.KnownDevicesTest` covers known-device cookies and that only dev
    and LAN take sign-in codes; `AuthIntegrationTest` and
    `accounts.SignInCodeIntegrationTest` show a known device getting in while
    strangers' wrong guesses lock the name. `common.RateLimiterOutageTest`
    keeps request limits counting in memory while Redis times out.
    `common.IdempotencyCleanupIntegrationTest` and
    `security.SessionCleanupIntegrationTest` cover the daily retention jobs.
  - `admin.AdminDashboardIntegrationTest`: player audits (Active bets left
    out of counts, logging, keyword search), player search, the feedback
    inbox, server and browser timings, and the sports explorer.
    `admin.PerfBucketsTest`: latency buckets and percentile estimates.
  - `accounts.SignInCodeIntegrationTest`: admin-created players and their
    sign-in codes (typed with the username in any case, or by player id as
    the QR link does; shown again to the admin; a rename keeps the QR
    working; rotation signs out everywhere, and a stale cookie doesn't block
    the new code; frozen accounts; the per-player lockout and the admin's
    unlock), and that only admins have passwords. `loginAs` signs players in
    with their id and code, and admins with the test password.
  - `common.RateLimitsIntegrationTest`: the Redis limiter, the per-route
    interceptor (including encoded spellings of a route) and the write
    backstop. `common.RequestBodyLimitIntegrationTest` sends real HTTP to
    the test server: bodies over the cap get 413, declared or chunked, and a
    chunked body within it still reaches the endpoint. `EndpointCoverageTest` checks every
    served endpoint against `openapi.yaml` and every write endpoint against
    the rate rules or `RateLimits.EXEMPT`. The shared context turns rate limits off
    (`pvpicks.rate-limits.enabled=false`), so feature tests aren't limited.
  - `users`, `social`, `chat`, `feedback`: profile, search/lookup,
    relationships, invitations, chat windows, sending, reactions and read state.
    `social.MembershipLimitsIntegrationTest` covers the membership limits on
    every path that adds someone (create, add, accept) and request expiry.
  - `tables.TableMembershipIntegrationTest` and
    `tables.TableSettingsIntegrationTest`: creation, members, hosts, archives,
    reads, profile, settings, permissions and Quick Pick controls.
  - `bets`: `BetLifecycleIntegrationTest` (reads, end-to-end U2Pick flow and
    HTTP adapters), `BetProposalIntegrationTest`, `BetPickIntegrationTest`,
    `BetLockIntegrationTest` and `BetResolutionIntegrationTest`.
    Jackblack: `JackblackGameTest` (the pure game, including 400 random games
    checked zero-sum and inside the worst case) and `JackblackIntegrationTest`
    (propose, join, deal, turns in order and who sees what, timeouts, the
    dealer's turn, the points limit, the host setting);
    `demo.JackblackBotTest` covers the bots' strategy.
  - `common.AbusiveLanguageTest` and `AbusiveLanguageIntegrationTest`: the
    slur filter and every endpoint it guards.
  - `settlement`: `PointsSettlementIntegrationTest`, `SettleIntegrationTest`
    (settles, rejection windows, the daily send limit, history and
    balance-change reviews, accepting early), `SettleRulesTest` (who may
    settle what) and `DebtCalculatorTest`.
  - `tables.TablePointsLimitIntegrationTest`: what you're down at a table,
    the lowest of three limits, the floor on changes, who sees what, the
    events and the race with a pick in flight.
  - `SchemaIntegrationTest`: the schema's constraints and triggers. `PlatformIntegrationTest`: health, developer docs and
    infrastructure connectivity.
  - `bets.BettingFrontendIntegrationTest` and
    `settlement.SettlementFrontendIntegrationTest`: opt-in runs of the React
    app over HTTP against the containers. The betting run creates and picks,
    lets the backend lock the bet, then calls the result and settles points.
    Their invocation and prerequisites are in the
    [Frontend](/frontend). These use jsdom, not a browser.
- `demo`: `DemoProfileTest` and `BotMindTest` (roster, archetypes, bot
  choices), `DemoWorldTest` (the seeded world, including Mosh Pit) and
  `DemoBotsIntegrationTest` (bots against a freshly seeded database of their
  own). The last checks the seeded history first (`@Order`), because its other
  test lets the bots act on the shared database at a clock-dependent moment.
- `bets.BetLockWorkerTest` and `bets.BetLockSchedulingTest` cover the lock
  worker and its recovery; integration tests turn the worker off and lock
  bets explicitly. `bets.MyBetsAndBalancesIntegrationTest` covers balances,
  the cross-table bet pages and a table's live list (capped at the newest 30
  results awaiting points, with `GET /tables/{id}/points-settlement` counting
  all of them).
- `common.JobLeasesIntegrationTest`: one run per interval across instances;
  the holder renews its lease, and another instance takes over only after a
  missed interval. `common.FormRuleTest` and `config.FormRulesIntegrationTest`:
  the text and options rules, `GET /config` sending them, and the server
  refusing with the same sentence. `common.ProposeRulesTest`: who may pick and
  propose each mode and league, with the sentences. `security.JwtCookieFilterTest`
  pins the paths that skip the session check. On the client, `lib/form-rules.test.ts`
  checks hints against the fixture rules in `src/test/form-rules.ts`, and
  `tables/can-bet.test.ts` the `betting` lookups. `common.ConditionalReadsIntegrationTest`: an unchanged
  read revalidates to `304` with no body and stays `no-store`; refusals carry
  no `ETag`. `settlement.SettleIntegrationTest` covers sends and
  rejections, Mark as settled, the daily send cap, balance reviews (private to
  the pair) and the settle-groups list.
- `ReadCostIntegrationTest` holds the reads Home and the table page make to
  flat costs (see [Performance](/performance#checked-on-every-test-run)):
  the same SQL statements for a small and a bigger world, and no scan of the
  whole bets table once history is at the caps. `StatementLog`, which every
  integration test's DataSource passes through, records what a request
  sends; it only records inside `StatementLog.record`.
- Plain unit tests cover the pure pot split and U2Pick settler (`bets`) and points-down
  and table-settlement (`settlement`) calculators; `shared/kernel` tests cover
  `Money`.
- `ModuleArchitectureTest` verifies the Modulith modules, their declared
  dependencies and acyclicity, that shared modules and the kernel do not
  depend on features, and that calculators stay pure Java. Negative fixtures
  under `com.p2picks.archfixture` prove violations are detected.
- `sports`: `BallDontLieFeedTest` (provider samples mapped to the canonical
  schema; API key, date and rate-limit handling against a local HTTP server)
  and `SportsIntegrationTest` (scripted-feed polling, one event per changing
  poll, failure recording, ticker scope across a daylight-saving date, 503 when
  stale, `GET /ticker` against the OpenAPI schema, the Redis ticker cache and
  its invalidation).
- `delivery`: `OutboxCleanupIntegrationTest` (only old published rows are
  deleted), `OutboxRelayIntegrationTest` (publish after broker
  acknowledgement, retry after a broker failure), `RealtimeConsumerTest` (which
  events reach which feeds, amount-free envelopes, stable event IDs) and
  `RealtimeIntegrationTest` (a real STOMP client: CSRF on CONNECT, origin,
  member-only and own-feed subscriptions, rejected SEND, delivery rechecks after
  removal, session revocation, private settlement delivery, table changes
  mirrored to members' personal feed with a burst arriving as one or two),
  `RealtimeCoalescerTest` (the one-second leading and trailing window per table
  feed; changes to different bets fold into `bets.changed`) and
  `SubscriptionLimitTest` (the subscription cap). Integration tests
  turn off the scheduled relay and call it directly, and read the topic from the
  earliest offset so the consumer cannot miss an event while joining.
- Contract tests validate draft OpenAPI and realtime shapes; they do not imply
  that every drafted operation is implemented.
- Storage tests cover database invariants.

Keep UI and browser-only behavior in frontend tests. Add backend tests for
server authorization, concurrency, persistence, retry safety and financial
invariants when integrating each workflow. In particular:

- Exercise sports-feed validation, freshness, chronology, overtime and result
  handling independently from shared pot and settlement rules.
- Test Quick Pick subscription authorization, non-chaining, source result
  propagation and host wash when those flows are implemented.
- Cover account deletion, host handoff, tombstoned identities and cleanup when
  account deletion is implemented.
- Extend the realtime tests whenever a new event gains a destination, including
  its audience, privacy and revocation.
