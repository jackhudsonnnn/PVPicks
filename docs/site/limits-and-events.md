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
- **Counters** for the rate limits live in one
  `UNLOGGED` table, `counters` (`common.Counters`). Unlogged tables skip the
  write-ahead log, so a hit costs about what an in-memory store would, and
  PostgreSQL empties the table after a crash, which only resets the windows.
- **Background work** is `@Scheduled` polling: the lock worker (5 s), the
  sports resolution sweep (2 min; game changes resolve at once, item 7), the scores poller (60 s), the stats poller (20 s), the
  realtime session sweep (15 s), counter cleanup (5 min) and, in dev, the
  demo bots and games. The scores and stats pollers, sports resolution and
  U2Pick expiry run on one instance at a time under a PostgreSQL lease
  (item 3); the rest run on every instance.

## Priorities

| # | Change | Tool | Status | Why |
|---|---|---|---|---|
| 1 | Limit Google sign-in round trips | `counters` table | **Built** | Each return from Google costs a call to Google; sign-up creates accounts |
| 2 | Cache the ticker | Server memory | **Built** | Every client refetches the same query on each feed change |
| 3 | One runner per costly scheduled job | PostgreSQL lease | **Built** | Two instances would double BallDontLie calls against the per-league budget |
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
| Proposals, picks, locks, results, ledger, top-ups, Settle table | Request, one PostgreSQL transaction | Free-points checks, results and ledger must commit together (ADR 0001) |
| Bet cards and standings cards posted to chat (`chat.ChatMessageWriter`) | Same transaction | The card must exist exactly when the bet or the session does |
| Account freeze and deletion (`accounts.AccountDeletionService`) | Request | The cleanup across modules must be all or nothing |
| Login, logout, idempotency claims | Request | The caller needs the result; the records stay in PostgreSQL tables |
| Realtime invalidations | Event (built) | Best effort, after commit, fan-out to many sockets |
| Ticker cache invalidation | Event (built) | Every instance must drop its copy when games change |
| Sports bet resolution after a feed change | Event (built), plus a 2-minute sweep | Triggered by data the bet doesn't own; the sweep catches results due with time and missed events |
| Live bet numbers on tickets and Details | Event (built), plus a 1-minute backstop poll | The feed changes a game every few seconds; polling every open ticket would cost more and lag |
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

### 7. Game changes (Built)

Files: `sports/GameChanges.java`, `bets/SportsResolutionTrigger.java`,
`client/src/features/bets/live-stats.ts`.

**Why.** A sports bet's result and its live numbers follow the feed, which
the bet doesn't own. Scanning every Pending bet every 30 seconds settled a
decided bet up to 30 s late, and every open ticket polled its live numbers
every 15 s whether or not anything had changed.

**How.** `GameSync`, `StatsSync` and `PlaySync` append
`sports.game.changed` (keyed by game id, payload `{gameId}`) in the
transaction that changed a game's snapshot, player lines or plays. After
commit:

- `SportsResolutionTrigger` resolves that game's Pending bets (index
  `bets_pending_game_idx`). Every instance hears the event; only the holder
  of the `bets.sports-resolution` lease acts (`JobLeases.holds`), so the work
  runs once. It runs off the listener thread, one game at a time, and a game
  that changes again while queued is resolved once. The lease's sweep now
  runs every 2 minutes, for results that come due with time (the grace
  period after Final, a long suspension) and any missed event.
- `RealtimeConsumer` sends `game.changed` with the game id on the ticker
  feed (public data, like the ticker). It doesn't refetch the ticker: the
  league-wide `sports.games.changed` still drives that. A ticket or Details
  showing a bet's live numbers refetches `GET /bets/{id}/live` when its
  game changes, at most once every 2 s (one poll can change the score, the
  stats and the plays a moment apart), until the bet is called. A 1-minute
  poll while the game is live covers a missed message.

## Limits and caches

### 1. Sign-in limits (Built)

There are no passwords or codes to guess: Google checks the person, so
there's no failed-sign-in throttle. What's left to limit is the round trip.
`security.GoogleSignIn` counts starts and returns from Google (60 a minute
per address) as a security filter, before the rate-limit interceptor,
because each return calls Google; over it, `/welcome` says when to retry.
`POST /auth/google/sign-up` (30 an hour), `POST /auth/google/sign-in` (60 an hour) and `GET /auth/google/pending`
(60 a minute) are ordinary `RateLimits` rules. The numbers are in the table
in [item 4](#_4-rate-limits-on-public-and-chatty-endpoints-built).

**Known limits.** The address is `getRemoteAddr()`. Behind the dev Compose
Vite proxy every browser shares one address. Production trusts
`X-Forwarded-For` only from Caddy's fixed address
(`server.forward-headers-strategy: native` and
`server.tomcat.remoteip.internal-proxies` in `application-prod.yml`), and
`config.ProductionSettings` refuses to start without it
([Production](/production)).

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
it is cost: the feed scheduler (`FeedScheduler`) spends a provider plan's
request budget, which is per account, not per instance.

So the feed scheduler's round, the sports resolution sweep and U2Pick expiry each
run under a lease: a row in `job_leases` taken with one
`INSERT … ON CONFLICT DO UPDATE … WHERE` until `now() + interval`. Only the
instance that gets it runs the job. The lease is sticky: the holder renews
it, and another instance takes over only after the holder has missed a whole
interval. One instance therefore spends the budget. The scheduler's backoff,
cursors and last runs live in `sports_feed_status`, so a takeover carries on
where the holder stopped. Details and the job list:
[Performance](/performance#background-jobs).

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
| Sports bet drafts | `GET /modes/*/draft` | 300 a minute (the propose form asks once its setup has stayed still for 0.3 s, and every 15 s on a live game) |
| Typed bets (the bet box) | `POST /tables/*/bet-box` | 6 a minute and 60 a day per account, kept in `BetBoxService` (a message code can't read in full calls outside AI models, which cost the operator per message; every message counts, so the limit stays simple). Over it: 429 "You've typed a lot of bets. Pick a mode below for now. Try again in …" |
| Suggested bets, next page | `POST /tables/*/suggestions` | 30 a minute, and 200 an hour and 500 a day per account, kept in `SuggestionService` (a page is 10 tickets; one loads as the player nears the end of the last; each page stores what it served, so these caps keep one account from filling the database). Over the hour or day cap: 429 "You've loaded a lot of suggested bets this hour" (or "today") ". Type a bet, or write your own in U2Pick, for now. Try again in …" |
| Suggested bets, time on screen | `POST /tables/*/suggestions/seen` | 60 a minute, at most 50 tickets a report (the feed reports every 5 s while open) |
| Thumbs on a bet | `PUT /bets/*/vote` | 60 a minute (one vote per bet you're in) |
| Picks | `PUT`/`DELETE /bets/*/pick` | 30 a minute |
| Card-game seats (Jackblack, Hold'em) | `PUT`/`DELETE /bets/*/game/seat` | 30 a minute |
| Card-game moves | `POST /bets/*/game/actions` | 120 a minute |
| Card-game rematches | `POST /bets/*/rematch` | 10 a minute |
| GIF favorites | `PUT`/`DELETE /me/gif-favorites/*` | 60 a minute |
| User search | `GET /users` | 30 a minute |
| Profiles by id | `GET /profiles` | 120 a minute, up to 50 people each (a screen of people is one or two calls) |
| Follows, blocks | `POST`/`DELETE /follows/*`, `/blocks/*` | 30 a minute each |
| Friend links, table invite links | `POST /me/friend-links`, `POST /tables/*/invite-links` | 60 an hour each (a link is for one person, so inviting a whole group takes one each) |
| Feedback | `POST /feedback` | 5 an hour |
| Reports | `POST /reports` | 10 an hour |
| Browser timings | `POST /perf` | 10 a minute |
| New accounts after Google sign-in | `POST /auth/google/sign-up` | 30 an hour per address (a whole group on one Wi-Fi fits) |
| Sign-up requests waiting for the admin | `POST /auth/google/sign-up` | One per Google account, 200 waiting at once (429, retry when the oldest expires); each deleted after 30 days |
| Finishing a returning Google sign-in | `POST /auth/google/sign-in` | 60 an hour per address (everyone at a party, more than once) |
| What's waiting after Google sign-in | `GET /auth/google/pending` | 60 a minute per address (one or two reads per sign-in) |
| Google sign-in starts and returns | `/auth/oauth2/**` (a security filter, `GoogleSignIn`, before the interceptor; each return calls Google) | 60 a minute per address; over it, `/welcome` says when to retry |
| New tables | `POST /tables` | 10 an hour |
| Adding members or sending requests | `POST /tables/*/members` | 30 an hour (each call up to 100 people) |
| Member search | `GET /tables/*/members` | 60 a minute |
| Past settle tickets | `GET /tables/*/settles/*/tickets` | 60 a minute |
| Settle table | `POST /tables/*/settle-points` | 10 an hour (each posts a card to everyone; a host settles a few times a night at most) |
| Starting points changes | `PUT /tables/*/starting-points` | 20 an hour (each moves everyone's points) |
| Settled ticks | `PUT /standings/*/settled` | 60 a minute (ticking down a list after a settle) |
| WebSocket subscriptions | STOMP `SUBSCRIBE` (`delivery.SubscriptionGuard`) | 325 a minute: five times a full connect (2 personal feeds and the open table's 3) plus 20 table switches. Home hears every table on the personal feed, so the number of tables doesn't count. Refused before the authorization queries, with an `ERROR` that says when to retry; logged as a WARN at most once every 10 s, with a count of the refusals since |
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
(`moderation/ReportService.java`). Signed-out calls, sign-in included, share
the address's backstops and have their own rules too. In dev, every browser
shares the Vite proxy's address.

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
  points events. Keep the session and membership check in PostgreSQL on
  every request.

Do not cache these:

- **Free points for risk checks** (`points/TablePoints.java`, used by the
  pick, proposal and card-game services, top-ups and starting-points
  changes). It runs inside the transaction that enforces the rule. A stale
  value breaks it.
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
| Redis for counters, caches or events | Everything it did (rate limits, the ticker cache, the event stream) now runs on PostgreSQL or in memory. | Keep one store. Bring a second one in only when a measured load outgrows PostgreSQL. |
| CDC (Debezium) or a stored event stream | Events go out with `NOTIFY` on commit, in commit order. The sports feed is an external API, which CDC can't capture. | Keep `NOTIFY` until a reader needs history (#6). A stalled CDC connector holds a replication slot and grows the WAL. |
| Session store outside PostgreSQL | Sessions are signed JWT cookies plus `auth_sessions` rows. The app is stateless across instances (CSRF uses a cookie repository; there is no `HttpSession`). Revocation is checked in the same SQL as each read. | Keep PostgreSQL. Caching validity elsewhere would delay revocation by the cache's lifetime. |
| Distributed locks for critical sections | Points paths lock user rows in UUID order, then table, bet and ledger rows, in PostgreSQL. | Keep the row locks: they are atomic with the writes. Use leases only for job scheduling (#3). |
| Sorted sets for leaderboards | The only ranking is the Peers panel sorting a table's balances in the browser (`client/src/features/tables/components/peers.tsx`), over one table's members. | `ORDER BY` or a client sort is enough. |
| A message broker between modules | The modules share one process and, where needed, one transaction (ADR 0001). | Add events only where the caller doesn't need the result, such as sports resolution after a feed change. Revisit when a module is extracted. |
