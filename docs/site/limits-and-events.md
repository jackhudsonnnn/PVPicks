# Limits and events

How the backend carries committed events, counts limits and shares work
between instances, and where each should, and should not, take on more work.
Each item is marked **Built** or **Planned**; planned items are not
implemented.

The ground rule: PostgreSQL is the only server-side store. It holds every
record, carries committed events (ADR 0002) and keeps the limit counters
(ADR 0003). There is no Redis or message broker.

## Where things stand

- **Events** ride PostgreSQL `NOTIFY` on one channel, `p2picks_events`.
  `common.Outbox.append` calls `pg_notify` inside the writer's transaction,
  so an event goes out exactly when its change commits, in commit order, and
  never for a rollback. Each instance's `delivery.RealtimeListener` holds one
  connection of its own (outside the pool) that `LISTEN`s, turns each
  notification into a `common.CommittedEvent` for in-process listeners (the
  ticker cache) and hands it to `RealtimeConsumer`, which sends WebSocket
  invalidations. Nothing is stored: an event is heard by the instances
  listening at that moment, or by nobody.
- **Counters** for the sign-in throttle and the rate limits live in one
  `UNLOGGED` table, `counters` (`common.Counters`). Unlogged tables skip the
  write-ahead log, so a hit costs about what an in-memory store would, and
  PostgreSQL empties the table after a crash, which only resets the windows.
- **Background work** is `@Scheduled` polling: the lock worker (5 s), sports
  resolution (30 s), the scores poller (60 s), the stats poller (20 s), the
  realtime session sweep (15 s), counter cleanup (5 min) and, in dev, the
  demo bots and games. The scores and stats pollers, sports resolution and
  U2Pick expiry run on one instance at a time under a PostgreSQL lease
  (item 3); the rest run on every instance.

## Priorities

| # | Change | Tool | Status | Why |
|---|---|---|---|---|
| 1 | Throttle failed sign-ins | `counters` table | **Built** | Each attempt costs a BCrypt-12 hash; nothing else limits password guessing |
| 2 | Cache the ticker | Server memory | **Built** | Every client refetches the same query on each feed change |
| 3 | One runner per costly scheduled job | PostgreSQL lease | **Built** | Two instances would double BallDontLie calls against a 5-a-minute plan |
| 4 | Rate limits on public and chatty endpoints | `counters` table | **Built** | Chat, search, feedback and proposals need a limit |
| 5 | More caches | Server memory | Later, when measured | Not yet a bottleneck |
| 6 | Raw sports ingest, analytics sink | A table, or a broker if needed | Later | Needs stored history, which `NOTIFY` doesn't keep |

The [last section](#not-recommended) lists options that don't fit this
codebase, with the better option for each.

## Events versus requests

Use an **event** when the producer doesn't need the result and the work can
happen after commit. Keep a **request** (or one transaction) when the caller
needs the answer, or the effect must commit atomically with the change.

| Flow | Treat as | Reason |
|---|---|---|
| Proposals, picks, locks, results, ledger, points settlement, receipts | Request, one PostgreSQL transaction | Points limits, results and ledger must commit together (ADR 0001) |
| Bet and settlement cards posted to chat (`chat.ChatMessageWriter`) | Same transaction | The card must exist exactly when the bet or settlement does |
| Account freeze and deletion (`accounts.AccountDeletionService`) | Request | The cleanup across modules must be all or nothing |
| Login, logout, idempotency claims | Request | The caller needs the result; the records stay in PostgreSQL tables |
| Realtime invalidations | Event (built) | Best effort, after commit, fan-out to many sockets |
| Ticker cache invalidation | Event (built) | Every instance must drop its copy when games change |
| Sports bet resolution after a feed change | Scan every 30 s today; an event would suit it | Triggered by data the bet doesn't own, and can lag by seconds |
| Raw provider responses, analytics, audit | Later (#6) | Needs storage and replay, which `NOTIFY` doesn't give |

## Events

### Delivery

`Outbox.append` builds one JSON envelope (`id`, `aggregateType`,
`aggregateId`, `eventType`, `createdAt`, `payload`) and sends it with
`pg_notify`. It must run inside a transaction
(`@Transactional(MANDATORY)`). An envelope over 7,900 bytes is refused
(PostgreSQL's limit is 8,000), and events carry ids only, so real ones are a
few hundred bytes.

`RealtimeListener` opens its connection with the datasource's URL and
credentials, `LISTEN`s, and waits for notifications a second at a time. It
sends `SELECT 1` every 30 seconds so a silent network drop surfaces. When
the connection fails it reconnects with backoff (500 ms doubling to 10 s),
then closes every WebSocket on that instance with "Reconnect". Clients
reconnect and refetch what they show, which covers anything sent while the
listener was away.

**Why not a stored stream.** Every reader so far wants events from now on:
sockets refetch on connect, and the ticker cache only needs to know that
something changed. A table, relay and stream (the earlier design) cost a
write, a poll and a delete per event to give history nobody read.
`NOTIFY` also gives commit order and no polling delay for free.

**Limits.** PostgreSQL holds notifications for slow listeners in an 8 GB
queue, so a listener that stops reading blocks nothing for a long time, but
the listener reads in its own thread and does little per event. With many
instances, each one hears every event (the right shape for socket fan-out).
`NOTIFY` doesn't pass through PgBouncer in transaction mode; the listener
connects directly.

### Realtime fan-out stays a broadcast

Every instance hears every event and serves its own sockets. Table messages
are coalesced per (table, feed) for one second and routed through the
table's members to their sockets on the instance, with a copy on each
member's personal feed for Home (ADR 0006).

One inefficiency left (plain code): audience queries
(`RealtimeAccess.tableMembers`, `profileAudience`, …) run on every instance,
even when no audience member is connected there. An instance with no users
skips them. Next, check local sessions first and query only for the users
present. With N instances this removes most of the N-fold duplicated
queries.

### 6. Later event uses (Later)

- **Raw sports ingest.** `sports/FeedRecorder.java` writes every provider
  response to local files on the poller's thread. Replay from any instance
  needs stored history, which `NOTIFY` doesn't keep: a table, or a broker
  with durable storage, once a takeover must not lose the pollers' state or
  recordings are needed outside a laptop.
- **Analytics and audit.** Same: they need history. Write the rows they need
  in the same transaction instead of inventing a stream. Events carry ids,
  not names or amounts; keep it that way (see the realtime contract).

## Limits and caches

### 1. Login throttle (Built)

`security.LoginThrottle`, called from `AuthenticationController.login` (admin
passwords) and `.code` (player sign-in codes).

Only wrong guesses stay counted, so legitimate users are never slowed down.
By default, 10 failures for one account name or 50 from one client address,
within 15 minutes, block further attempts for that name or address until the
window ends. Blocked attempts get 429 `rate_limited` ("… Try again in N
minutes.") with `Retry-After`, even with the right password, and don't add
to the count. Each attempt is counted before its password or code is
checked, in one short transaction that locks both counters (in key order),
checks both limits and increments both, so simultaneous guesses can't all
slip past the check. A refused attempt writes nothing: a counter already at
its limit is refused by a plain read before any lock, so a flood of made-up
names from a locked-out address neither adds rows nor queues behind real
sign-ins (and a sign-in waits at most 2 seconds for the lock). A right one is then taken back: the account's or
player's count is cleared and the address's refunded. So is one that wasn't
a guess (a frozen account's right password, or an admin password change
refused for a weak new password). Keys hold a SHA-256 of the name or
address. Configure with `PVPICKS_LOGIN_THROTTLE_PER_ACCOUNT`,
`PVPICKS_LOGIN_THROTTLE_PER_ADDRESS` and `PVPICKS_LOGIN_THROTTLE_WINDOW`.
Wrong sign-in codes count per player, keyed by the player's id (or a hash of
the typed name when it matches nobody), 10 per window
(`PVPICKS_LOGIN_THROTTLE_CODES_PER_PLAYER`); a right code clears the
player's count. A per-address backstop of 100
(`PVPICKS_LOGIN_THROTTLE_CODES_PER_ADDRESS`) refuses only usernames that
match nobody, so a guest who spends it can't stop real players signing in.
Admins list the counters and clear one player or all with
`GET`/`DELETE /admin/sign-in-lockout` and `DELETE
/admin/sign-in-lockout/players/{playerId}`.

**Why PostgreSQL.** Counters with expiry, shared by every instance, written
once per sign-in attempt (twice for a right one). The unlogged table makes
that cheap, and there is no second store to fail: if PostgreSQL is down, so
is sign-in. Admin password changes count against the same username key as
sign-in.

**Known devices.** A right password or code also sets a signed, HttpOnly
`known_device` cookie (90 days) naming the account and a random device id
(`security.KnownDevices`, OWASP's device cookies). Attempts carrying a valid
one for the same account count on that device's own budget (the same
limits), not the account name's and address's. So strangers' wrong guesses,
which lock the name for everyone else, can't lock out a browser that signed
in before. The cookie is no credential: it only picks the counter, and a
stolen one buys a guesser only its own small budget. It fingerprints the
account's current code rotation or password, so rotating a code or changing
a password voids every cookie issued before (the admin's own browser gets a
fresh one after a password change). A player's device counters are filed
under them: the admin's lockout list shows them and **Unlock** clears them.

**Known limits.**
- The per-account limit lets someone lock a known username out for 15
  minutes on any browser that hasn't signed in to it before.
- The address is `getRemoteAddr()`. Behind the dev Compose Vite proxy every
  browser shares one address. The `lan` profile trusts Caddy's forwarded
  headers (`server.forward-headers-strategy: native`), so there it sees each
  phone. Admin password changes share the password throttle.

### 2. Ticker cache (Built)

`sports.TickerCache`, in front of `TickerService`, used by `TickerController`.

**Why.** `sports.games.changed` sends `ticker.changed` to every signed-in
player, and each client then calls `GET /ticker`. That is the same query run
once per connected client, every time a live game changes. The demo's
looping games change every few seconds.

**How.** Each instance keeps one entry in memory under a generation number.
The instance's listener hears `sports.games.changed` (as a
`CommittedEvent`) and moves the generation on before it tells that
instance's clients to refetch. A reader that raced the commit can only store
under the old generation, which is never served, so a refetch after an
invalidation always sees the new data. A 5-second TTL
(`PVPICKS_TICKER_CACHE_TTL`) covers what changes with time alone: feed
freshness (the 503) and the New York date. Writes to `games` that bypass
`GameSync` (only tests do this) must call `TickerCache.invalidate()`.

### 3. One runner per costly scheduled job (Built)

Files: `common/JobLeases.java`, `sports/SportsConfiguration.java`,
`bets/BetLockScheduling.java`; table `job_leases`.

Every instance schedules every `@Scheduled` job. Database correctness
survives this: locking and resolution take row locks. What doesn't survive
it is cost: `GamePoller` and `StatsPoller` spend a provider plan that allows
5 requests a minute per account, and keep state between runs in memory
(backoff, `lastFetched`, `pausedUntil`, the active-player cursor).

So the scores poll, the stats poll, sports resolution and U2Pick expiry each
run under a lease: a row in `job_leases` taken with one
`INSERT … ON CONFLICT DO UPDATE … WHERE` until `now() + interval`. Only the
instance that gets it runs the job. The lease is sticky: the holder renews
it, and another instance takes over only after the holder has missed a whole
interval. One instance therefore runs each poller, and its in-memory state
stays whole; a takeover starts fresh, as a restart does. Details and the job
list: [Performance](/performance#background-jobs).

The lock worker and card-game worker share work row by row and run every few
seconds, so they stay on every instance (a lease would add a write per
tick). `RealtimeSessions.sweep` and the perf flush stay per instance; they
act on that instance's own sockets and memory. In dev, the demo bots and
games are dev-only and run on the one dev instance.

### 4. Rate limits on public and chatty endpoints (Built)

`common.RateLimiter` (fixed windows, one upsert per check on `counters`) and
`common.RateLimits`, a `HandlerInterceptor` with per-route budgets per
account (per address before sign-in), plus one backstop: every write
(`POST`, `PUT`, `PATCH`, `DELETE`) counts toward 120 a minute per account,
whatever its own rule. Over a limit: 429 `rate_limited` ("You're doing that
too often. Try again in N seconds.") with `Retry-After`.
Rules match the route Spring routed the request to (path variables as `*`),
not the raw URI, so spelling a path differently (`/%75sers` for `/users`)
can't dodge a rule. `HEAD` runs the `GET` handler, so it spends the `GET`
budget. Every read (`GET`, and `HEAD`) also counts toward 1,200 a minute per
account (`READ_BACKSTOP`); the busiest honest use measured was about 320.
`pvpicks.rate-limits.enabled=false` turns it off; the shared
integration-test context does, and `RateLimitsIntegrationTest` tests the
limits directly.

| Operation | Route | Budget |
|---|---|---|
| Chat messages | `POST /tables/*/messages` | 30 a minute |
| Polls | `POST /tables/*/polls` | 5 a minute |
| Poll votes | `PUT`/`DELETE /messages/*/vote` | 30 a minute |
| Reactions | `PUT`/`DELETE /messages/*/reaction` | 60 a minute |
| Bet proposals | `POST /tables/*/bets` | 10 a minute |
| Picks | `PUT`/`DELETE /bets/*/pick` | 30 a minute |
| Card-game seats (Jackblack, Hold'em) | `PUT`/`DELETE /bets/*/game/seat` | 30 a minute |
| Card-game moves | `POST /bets/*/game/actions` | 120 a minute |
| Card-game rematches | `POST /bets/*/rematch` | 10 a minute |
| GIF favorites | `PUT`/`DELETE /me/gif-favorites/*` | 60 a minute |
| User search | `GET /users` | 30 a minute |
| Profiles by id | `GET /profiles` | 120 a minute, up to 50 people each (a screen of people is one or two calls) |
| Follows, blocks | `POST`/`DELETE /follows/*`, `/blocks/*` | 30 a minute each |
| Feedback | `POST /feedback` | 5 an hour |
| Reports | `POST /reports` | 10 an hour |
| Browser timings | `POST /perf` | 10 a minute |
| New accounts after Google sign-in | `POST /auth/google/sign-up` | 30 an hour per address (a whole party on one Wi-Fi fits) |
| What's waiting after Google sign-in | `GET /auth/google/pending` | 60 a minute per address (one or two reads per sign-in) |
| Google sign-in starts and returns | `/auth/oauth2/**` (a security filter, `GoogleSignIn`, before the interceptor; each return calls Google) | 60 a minute per address; over it, `/welcome` says when to retry |
| New tables | `POST /tables` | 10 an hour |
| Adding members or sending requests | `POST /tables/*/members` | 30 an hour (each call up to 100 people) |
| Member search | `GET /tables/*/members` | 60 a minute |
| WebSocket subscriptions | STOMP `SUBSCRIBE` (`delivery.SubscriptionGuard`) | 330 a minute: five times a full connect (3 personal feeds and the open table's 3) plus 20 table switches. Home hears every table on the personal feed, so the number of tables doesn't count. Refused before the authorization queries, with an `ERROR` that says when to retry |
| Every write (backstop) | `POST`/`PUT`/`PATCH`/`DELETE /**` | 120 a minute |
| Every read (backstop) | `GET`/`HEAD /**` | 1,200 a minute |

Write endpoints without a rule of their own are listed in
`RateLimits.EXEMPT`, each with the reason the backstop is enough (host- or
admin-only, once per item, your own setting, or a limit kept elsewhere).
`EndpointCoverageTest` fails when a write endpoint has neither a rule nor an
exemption, so a new endpoint has to choose. The chat writes your read
position at most every 3 seconds, so a busy table can't spend the backstop
on its own.

One limit stays in ordinary tables because its rows are business records:
reports allow 20 new a day and one open report per person
(`moderation/ReportService.java`). Changing the admin password shares the
sign-in throttle. In the `lan` profile Caddy forwards the address it sees,
but behind Docker Desktop on a Mac that is one address (`192.168.65.1`) for
every phone, so per-address limits are party-wide there. That's why sign-in
codes count per player, and why signed-out sign-in calls (`GET /auth/csrf`,
`GET /config`, `POST /auth/login`, `POST /auth/code`) skip the backstops: the
sign-in throttle limits them instead. Google's sign-in calls don't skip them;
they have their own rules too, and Google sign-in is off on the LAN ([LAN watch party](/lan#the-lan-profile)).
In dev, every browser shares the Vite proxy's address.

**Cost.** The read backstop makes every `GET` one upsert on `counters`. At
100 players that is a few hundred small writes a minute on an unlogged
table; see [Performance](/performance) for the load-test numbers.

### 5. Further caches (Later, when measured)

Cache only shared, read-heavy data, in memory, invalidated by a
`CommittedEvent` like the ticker's:

- **Game players and stats** (`sports/PlayerStatsLookup.java`,
  `GamePlayersController`). The same for every viewer, and changed only by
  `StatsSync`. A good second candidate.
- **Table balances** (`bets/TableBalanceController.java`). Sums over
  `ledger_entries` and pending picks for every member, on each table view.
  Cache the computed rows per table and invalidate from the ledger and
  settlement events. Keep the session and membership check in PostgreSQL on
  every request.

Do not cache these:

- **Points down for limit checks** (`settlement/PointsLimits.java`, used by
  the pick, proposal and card-game services and the limit changes). It runs
  inside the transaction that enforces the limit. A stale value breaks the
  rule.
- **Chat windows and Home previews** (`chat/ChatWindowService.java`,
  `ChatPreviewService.java`). They are filtered per viewer by blocks, so hit
  rates are low and a mistake leaks a blocked user's message. The existing
  `(table_id, message_order)` index is the right tool.
- **Session validity.** See [Not recommended](#not-recommended).

## Logs and metrics

**Don't route logs or metrics through events.** At this size a hosted log
service and plain metrics cost less and come with dashboards and alarms. The
backend logs almost nothing at INFO under load (one line in two minutes with
100 players in the last load test), so log ingestion is not a cost worth
tuning. Today the admin Perf tab shows feed health, the database pool and
per-route latency and errors, including 429s (see
[Admin dashboard](/admin#perf)); the realtime listener's reconnects show only
in the logs.

## Not recommended

| Option | Here | Better option |
|---|---|---|
| Redis for counters, caches or events | Everything it did (rate limits, the sign-in throttle, the ticker cache, the event stream) now runs on PostgreSQL or in memory. | Keep one store. Bring a second one in only when a measured load outgrows PostgreSQL. |
| CDC (Debezium) or a stored event stream | Events go out with `NOTIFY` on commit, in commit order. The sports feed is an external API, which CDC can't capture. | Keep `NOTIFY` until a reader needs history (#6). A stalled CDC connector holds a replication slot and grows the WAL. |
| Session store outside PostgreSQL | Sessions are signed JWT cookies plus `auth_sessions` rows. The app is stateless across instances (CSRF uses a cookie repository; there is no `HttpSession`). Revocation is checked in the same SQL as each read. | Keep PostgreSQL. Caching validity elsewhere would delay revocation by the cache's lifetime. |
| Distributed locks for critical sections | Points paths lock user rows in UUID order, then table, bet, ledger and receipt rows, in PostgreSQL. | Keep the row locks: they are atomic with the writes. Use leases only for job scheduling (#3). |
| Sorted sets for leaderboards | The only ranking is the Peers panel sorting a table's balances in the browser (`client/src/features/tables/components/peers.tsx`), over one table's members. | `ORDER BY` or a client sort is enough. |
| A message broker between modules | The modules share one process and, where needed, one transaction (ADR 0001). | Add events only where the caller doesn't need the result, such as sports resolution after a feed change. Revisit when a module is extracted. |
