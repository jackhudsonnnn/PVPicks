# Architecture

P2Picks is being built as a modular monolith with one store: PostgreSQL holds
every record, carries committed events (`NOTIFY`) and keeps the limit
counters.

```mermaid
flowchart LR
  Client["React frontend"] -- "HTTP: sessions, tables, bets, points, chat" --> App["Spring Boot application"]
  Docs["Local developer docs"] --> App
  App --> PG[("PostgreSQL 16")]
  PG -- "NOTIFY on commit" --> Listener["Realtime listener"]
  Listener --> Gateway["STOMP gateway (/ws)"]
  Gateway -- "invalidations" --> Client
```

Writers send each event with `pg_notify` inside their own transaction, so it
goes out exactly when the change commits. Every instance's `delivery`
listener hears every event and turns bet, chat, table and points events into
invalidations that the WebSocket gateway sends to authorized subscribers.
Events are not stored: if the listener loses its connection, it reconnects
and closes its sockets so clients refetch. The
[realtime contract](/reference/realtime-contract) describes destinations,
authorization and recovery. Request rate limits (`common.RateLimiter`) keep
their counts in an unlogged `counters` table (`common.Counters`), and the ticker cache (`sports.TickerCache`) lives
in each instance's memory. [Limits and events](/limits-and-events) lists
where each should and shouldn't be used next, by priority.

## Modules and data ownership

The backend is one Spring Boot application, `backend/app`. Each package under
`com.p2picks.app` is a Spring Modulith module. A module's public types are its
API and everything else is package-private. Each `package-info.java` declares
the module's allowed dependencies, and the architecture tests reject cycles,
undeclared dependencies and calculators that use Spring or JDBC.

```mermaid
flowchart LR
  tables --> chat
  tables --> points
  social --> chat
  points --> chat
  bets --> points
  accounts --> tables & chat & social & feedback & points & bets
  moderation --> accounts
  devdata --> sports
  demo --> sports & bets & social & chat & points & moderation & feedback
  users & social & tables & chat & bets & points & sports & delivery & feedback --> shared["common + security (open)"]
```

| Module | Owns (writes) these tables |
|---|---|
| `security` | `auth_sessions`, `users.google_sub` and `users.email` (Google sign-in links accounts; emails in `PVPICKS_GOOGLE_ADMINS` sign up as admins), `signup_requests` (joining needs the admin's approval; the admin's Sign-up requests) |
| `users` | `users` (profile fields) |
| `social` | `follows`, `blocks`, `invite_preferences`, `table_invites` (responses), `share_links` |
| `tables` | `tables`, `table_members`, `table_archive_members`, `table_invites` (creation) |
| `chat` | `chat_messages` (other modules use `ChatMessageWriter`; a "members added" notice names up to two people by id, `system_subject_id` and `system_second_subject_id`), `reactions`, `chat_read_positions`; the GIF library (`chat/gifs.json`, served at `GET /gifs`). |
| `bets` | `bets` (with `suggestion_id` when a proposal came from a suggested bet), `bet_participants`, `picks`, `bet_votes` (thumbs), `ledger_entries`, `card_games`, `card_players` (reads games through `sports.GameLookup`; posts override notices through `chat.ChatMessageWriter`) |
| `suggestions` | `suggestions` (each ticket served in a table's For you feed: its terms, features, sampled and mean scores, position and time on screen; unsent ones deleted after 30 days, all of a player's with their account), `suggestion_models` (each table's learned ranking). Serves `POST /tables/{tableId}/suggestions`, `/suggestions/seen` and the admin's `GET /admin/suggestions/metrics`; builds candidates through `bets.ProposalDrafts` and `sports` reads. `bets` checks a proposal's `suggestionId` through `common.SuggestionLinks` and reports locks and thumbs through `common.SuggestionRewards`. |
| `points` | `top_ups`, `standings`, `table_sessions`, `member_points` (each member's running top-up and result totals, kept by a database trigger on `ledger_entries`, which `bets` writes, and on `top_ups` and `standings`) and `tables.starting_points_cents` (written by `tables` at creation): each member's points (`TablePoints`, which bets ask before any new risk), top-ups, Settle table (refused when nothing has moved since the last one), Settled ticks, the standings reads and past settles (`SettlesController`: each settle and the tickets whose points it recorded, read by `ledger_entries` table and time). Posts top-up lines and the standings card through `chat.ChatMessageWriter`. |
| `feedback` | `feedback` (submissions and the admin inbox) |
| `admin` | `admin_audit_log`, `perf_minutes`: player audits (read-only across modules), request timings and runtime gauges |
| `moderation` | `reports`, `admin_user_flags` (strikes): the admin queue, strikes and unfreezing |
| `accounts` | `users.status` (freezing, unfreezing and the deletion tombstone) and the admin's player list. Coordinates the other modules' account cleanup through their APIs, so each module still writes only its own tables. |
| `common` | `http_idempotency`, `http_idempotency_key_guard`, `counters` (rate limits, `Counters`), `job_leases` (one runner per costly background job, `JobLeases`); sends events (modules call `Outbox.append`) |
| `sports` | `games`, `game_snapshots`, `game_observations`, `players`, `player_game_stats`, `player_stat_snapshots`, `plays`, `game_lines`, `player_prop_lines`, `player_injuries`, `sports_feed_status`; the admin sports explorer |
| `config` | Nothing: `GET /config` (the app mode), the mode check before Flyway, and the dev docs endpoint |
| `demo` | Nothing of its own: dev profile only (`pvpicks.demo.enabled`). Seeds the demo world and its history, resets app data (keeping sports data and request timings), serves the passwordless dev sign-in (the demo admin, or any account from the admin portal) through `security.PasswordlessSignIn`, runs the looping demo games through `sports.GameSync` and plays the demo users through the bets, social, chat, points and moderation services |
| `devdata` | Nothing of its own: dev profile only, it writes `DEV-` games, stats, plays, lines and injury tags through `sports.GameSync`, `StatsSync`, `PlaySync`, `LineSync` and `InjurySync` from scenario files and recorded chunks |
| `delivery` | Nothing of its own: listens for events and reads sessions, memberships, invitations and blocks to choose realtime audiences |

Every event type is listed in `common.OutboxEvent`; `common.Outbox` is the only
code that sends events (`pg_notify`), and `chat.ChatMessageWriter` is the only way other modules
add chat messages. A source-scan test enforces both.

Reads are not yet divided: many queries read or lock other modules' tables
inside one transaction (for example, `users` joins standings and chat, and
`tables` and `social` both write `table_invites`). This keeps lock order and
checks atomic. Before a module is extracted, replace those joins with calls to
the owning module and revisit the transaction boundaries.

The shared kernel is a plain Java library containing exact integer-cent amounts (`Money`).

The dev HTTP filter checks the current account role: admin accounts cannot call
player APIs, and players cannot call admin APIs. Both can use session endpoints;
public dev docs and health remain available. No account-role change API exists.
A schema trigger (`users_role_immutable`) rejects ordinary role updates; privileged database operators can
bypass the guard. The request-level boundary alone does not stop an in-flight
request after an out-of-band role change.

## Two modes: dev and prod

The backend runs as exactly one mode, `common.AppMode` (shared, so security
can use it), read from its single Spring profile:

| Mode | Profile | What's different |
|---|---|---|
| **dev** | `dev` | The demo world and bots, passwordless sign-in (Continue with Google stand-in, Sign in as), the Dev page, DEV games and the handbook without sign-in. HTTP on loopback. |
| **prod** | `prod` | One server at p2picks.com behind Caddy: HTTPS, Google sign-in only, real feeds ([Production](/production); the server itself isn't set up yet). It starts only when its settings pass `config.ProductionSettings`. |

How code is split (owner decision, 2026-11-18: reuse as much as possible):

- **Shared code never asks which mode it's in.** Almost everything (bets,
  tables, chat, points, accounts, admin) is the same everywhere. Admin
  account deletion, for example, is in `accounts` and works in every mode.
- **Dev-only features live in their own modules**, `demo` and `devdata`.
  Each is switched on by a property only `application-dev.yml` sets
  (`pvpicks.demo.enabled`), not by the profile name, so integration tests
  (which all run under `dev`) can turn one on. Shared modules don't depend
  on them.
- **Where shared code must differ**, it asks for the `AppMode` bean:
  `security.SessionSecurity` (dev opens `/dev/**` and the handbook; prod
  keeps the handbook for admins) and `security.OriginFilter` (dev wants an
  HTTP loopback origin, prod an HTTPS one).
- **Settings** that only tune behavior (intervals, cookie security) stay
  plain properties in each mode's YAML.
- **The client** asks `GET /config` (`lib/app-mode.ts`) and branches only at
  the edges: the sign-in screen (Google when it's configured, the dev
  stand-in otherwise). Admins sign in with Google like players, at `/admin`.

## Shared betting and mode boundaries

U2Pick and sports bets share table authorization, pick privacy, free-points
checks (`points.TablePoints`), locking, pot splitting and the ledger.
The pot calculator (`PayoutCalculator`) is exposed through the bets module's
named API so both paths use the same cent-safe rules. It does not perform
authorization, database writes or event delivery.

Keep mode-specific proposal validation and result authority separate: U2Pick
uses a custom question and choices and an eligible member calls its outcome;
sports modes require validated game data and resolve only from the feed.
Feed freshness, baselines, overtime and chronology must not be inferred from a
U2Pick result, and a member-called result must never authorize a sports bet.
The only manual path for a sports bet is the host override, which records
the host and announces the change (see the domain rules).
U2Pick transactions and the table's points (top-ups, Settle table,
standings) are exposed over HTTP. The
`sports` module polls the feed (`FeedScheduler` running one `FeedJob` per dataset: games, stats, box scores,
plays, lines, props, injuries, players, season averages, backfill) into game snapshots with change history and a
fetch log, players and per-game player stats (also with history), play-by-play, line history and injury reports,
and serves the ticker. Sports bets read it through `sports.GameLookup` (the score at a moment, the first fetch
after lock) and `sports.GameTimeline` (one game's score updates, scoring totals and player stats over time). Each
sports mode is one `bets.SportsMode` class listed in `bets.SportsModes`: its proposal fields, wording and number
rules, live stats and outcome. The shared services (draft, proposal, lock, the window after lock, resolution, live
stats) handle the rest and ask the mode for only what's its own.

## Transaction pattern

```mermaid
sequenceDiagram
  participant C as Client
  participant A as Dev API
  participant D as PostgreSQL
  C->>A: Authenticated mutation + idempotency key
  A->>D: Lock users, session and domain rows
  A->>D: Recheck access and claim retry key
  A->>D: Write state and send events (pg_notify)
  D-->>A: Commit atomically
  A-->>C: Response
```

Selected mutations implement this pattern; it is not universal. Retry records
are deleted after 7 days (`common.IdempotencyCleanup`, `pvpicks.idempotency.retention`);
key rotation/recovery are unresolved. Future balance-affecting
writers must acquire affected user rows in PostgreSQL UUID order before table,
bet or ledger locks. See the [domain rules](/reference/domain-rules)
for operation-specific invariants.

## Runtime and trust boundaries

The backend accepts exactly one profile, `dev` or `prod`. Production is one
server running its own Compose stack behind Caddy, with Google sign-in
([Production](/production); the server isn't set up yet): HTTPS only,
`__Host-` Secure cookies, an HTTPS origin, forwarded headers trusted only from
Caddy's fixed address, the database on a network with no route out, and every
dev-only feature off (checked at startup). In dev
the backend defaults to loopback and the Compose services publish on
loopback. The docs are unauthenticated whenever dev is active. The default binding and
Compose port are local, but exposing a dev server to a network also exposes
its documentation. This is not a production documentation-access policy.

The [accepted ADRs](/reference) describe intended boundaries and unresolved
event and feed decisions.
