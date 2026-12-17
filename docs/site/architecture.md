# Architecture

P2Picks is being built as a modular monolith with one store: PostgreSQL holds
every record, carries committed events (`NOTIFY`) and keeps the limit
counters.

```mermaid
flowchart LR
  Client["React frontend"] -- "HTTP: sessions, tables, U2Pick betting, receipts" --> App["Spring Boot application"]
  Docs["Local developer docs"] --> App
  App --> PG[("PostgreSQL 16")]
  PG -- "NOTIFY on commit" --> Listener["Realtime listener"]
  Listener --> Gateway["STOMP gateway (/ws)"]
  Gateway -- "invalidations" --> Client
```

Writers send each event with `pg_notify` inside their own transaction, so it
goes out exactly when the change commits. Every instance's `delivery`
listener hears every event and turns bet, chat and settlement events into
invalidations that the WebSocket gateway sends to authorized subscribers.
Events are not stored: if the listener loses its connection, it reconnects
and closes its sockets so clients refetch. The
[realtime contract](/reference/realtime-contract) describes destinations,
authorization and recovery. Failed sign-in counters (`security.LoginThrottle`)
and request rate limits (`common.RateLimiter`) share an unlogged `counters`
table (`common.Counters`), and the ticker cache (`sports.TickerCache`) lives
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
  tables --> settlement
  social --> chat
  settlement --> chat
  bets --> settlement
  accounts --> tables & chat & social & feedback & settlement & bets
  moderation --> accounts
  devdata --> sports
  demo --> sports & bets & social & chat & settlement & moderation & feedback
  lan --> accounts & tables & social
  users & social & tables & chat & bets & settlement & sports & delivery & feedback --> shared["common + security (open)"]
```

| Module | Owns (writes) these tables |
|---|---|
| `security` | `auth_sessions`, `sign_in_codes` (players' codes), `users.password_hash` (admins only) |
| `users` | `users` (profile fields) |
| `social` | `follows`, `blocks`, `invite_preferences`, `table_invites` (responses) |
| `tables` | `tables`, `table_members`, `table_archive_members`, `quickpick_subscriptions`, `table_invites` (creation) |
| `chat` | `chat_messages` (other modules use `ChatMessageWriter`), `reactions`, `chat_read_positions`; the GIF library (`chat/gifs.json`, served at `GET /gifs`). Chat windows read each bet card's question, mode and status from `bets` in the same query. |
| `bets` | `bets`, `bet_participants`, `picks`, `ledger_entries`, `card_games`, `card_players` (reads games through `sports.GameLookup`; posts override notices through `chat.ChatMessageWriter`) |
| `settlement` | `settlements`, `settlement_lines`, `settlement_bets`, `settlement_pair_reviews` (points limits live on `tables` and `table_members`) |
| `feedback` | `feedback` (submissions and the admin inbox) |
| `admin` | `admin_audit_log`, `perf_minutes`: player audits (read-only across modules), request timings and runtime gauges |
| `moderation` | `reports`, `admin_user_flags` (strikes): the admin queue, strikes and unfreezing |
| `accounts` | `users.status` (freezing, unfreezing and the deletion tombstone), and admin-created player accounts and the bootstrapped first admin. Coordinates the other modules' account cleanup through their APIs, so each module still writes only its own tables. |
| `common` | `http_idempotency`, `http_idempotency_key_guard`, `counters` (rate limits and the sign-in throttle, `Counters`), `job_leases` (one runner per costly background job, `JobLeases`); sends events (modules call `Outbox.append`) |
| `sports` | `games`, `game_snapshots`, `players`, `player_game_stats`, `player_stat_snapshots`, `sports_feed_status`; the admin sports explorer |
| `lan` | `lan_party`: LAN only (`pvpicks.lan.party.enabled`). Seats each new player at the party table on `accounts.PlayerCreated`, through `tables.TableProvisioning` and `social.Friendships` ([LAN watch party](/lan#the-party-table)) |
| `config` | Nothing: `GET /config` (the app mode), the mode check before Flyway, and the dev docs endpoint |
| `demo` | Nothing of its own: dev profile only (`pvpicks.demo.enabled`). Seeds the demo world and its history, resets app data (keeping sports data and request timings), serves the passwordless dev sign-in (the demo admin, or any account from the admin portal) through `security.PasswordlessSignIn`, runs the looping demo games through `sports.GameSync` and plays the demo users through the bets, social, chat, settlement and moderation services |
| `devdata` | Nothing of its own: dev profile only, it writes `DEV-` games and stats through `sports.GameSync` and `StatsSync` from scenario files and recorded chunks |
| `delivery` | Nothing of its own: listens for events and reads sessions, memberships, invitations, blocks and receipt parties to choose realtime audiences |

Every event type is listed in `common.OutboxEvent`; `common.Outbox` is the only
code that sends events (`pg_notify`), and `chat.ChatMessageWriter` is the only way other modules
add chat messages. A source-scan test enforces both.

Reads are not yet divided: many queries read or lock other modules' tables
inside one transaction (for example, `users` joins settlements and chat, and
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

## Three modes: dev, LAN, prod

The app has three settings, and the backend runs as exactly one,
`common.AppMode` (shared, so security can use it), read from its single Spring profile:

| Mode | Profile | What's different |
|---|---|---|
| **dev** | `dev` | The demo world and bots, passwordless sign-in (Continue with Google stand-in, Sign in as), the Dev page, DEV games and the handbook without sign-in. HTTP on loopback. |
| **lan** | `lan` | The one-night [LAN watch party](/lan): HTTPS behind Caddy, sign-in codes only, the party table, real feeds. |
| **prod** | (none yet) | Not configured: the backend refuses to start without exactly one of `dev` and `lan`. |

How code is split (owner decision, 2026-11-18: reuse as much as possible):

- **Shared code never asks which mode it's in.** Almost everything (bets,
  tables, chat, settlement, accounts, admin) is the same everywhere. Admin
  account deletion, for example, is in `accounts` and works in every mode.
- **Mode-only features live in their own modules**: `demo` and `devdata`
  (dev), `lan` (LAN). Each is switched on by a property only that mode's
  `application-<mode>.yml` sets (`pvpicks.demo.enabled`,
  `pvpicks.lan.party.enabled`), not by the profile name, so integration
  tests (which all run under `dev`) can turn one on. Shared modules don't
  depend on them; they hook in through events (`accounts.PlayerCreated`) or
  small server-side APIs (`tables.TableProvisioning`, `social.Friendships`).
- **Where shared code must differ**, it asks for the `AppMode` bean:
  `security.SessionSecurity` (dev opens `/dev/**` and the handbook; LAN and prod keep the handbook for admins;
  only dev and LAN take sign-in codes, so the internet-facing production host never serves `/auth/code`) and
  `security.OriginFilter` (dev wants an HTTP loopback origin, LAN an HTTPS
  one).
- **Settings** that only tune behavior (intervals, throttles, cookie
  security) stay plain properties in each mode's YAML.
- **The client** asks `GET /config` (`lib/app-mode.ts`) and branches only at
  the edges: the sign-in screen (the Google button in dev, codes otherwise) and the
  admin's Users tab (the party table on LAN). The admin password form is at
  `/admin` in every mode.

## Shared betting and mode boundaries

U2Pick and sports bets share table authorization, pick privacy, points-limit
checks, locking, pot splitting, ledger and points settlement.
The pot (`PayoutCalculator`) and table-settlement calculators are exposed through their modules'
named APIs so both paths can use the same cent-safe rules. They do not perform
authorization, database writes or event delivery.

Keep mode-specific proposal validation and result authority separate: U2Pick
uses a custom question and choices and an eligible member calls its outcome;
sports modes require validated game data and resolve only from the feed.
Feed freshness, baselines, overtime and chronology must not be inferred from a
U2Pick result, and a member-called result must never authorize a sports bet.
The only manual path for a sports bet is the host override, which records
the host and announces the change (see the domain rules).
U2Pick transactions and shared points settlement are exposed over HTTP. The
`sports` module polls the feed into game snapshots with change history, keeps players and per-game player stats (also with history), and serves the ticker;
sports bets do not read it yet.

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
bet, ledger, or receipt locks. See the [domain rules](/reference/domain-rules)
for operation-specific invariants.

## Runtime and trust boundaries

Two profiles are accepted, `dev` and `lan`; production refuses to start until
it's built. Its design is one server running the same Compose stack, with
Google sign-in ([ADR 0008](/adr/0008-production-hosting-and-sign-in), not yet
implemented). In dev the backend defaults to
loopback and the Compose services publish on loopback. The `lan` profile runs
behind Caddy, which alone listens on the network: HTTPS only, Secure cookies,
an HTTPS origin, forwarded headers trusted from Caddy, and every dev-only
feature off (see [LAN watch party](/lan)). The docs are unauthenticated whenever dev is active. The default binding and
Compose port are local, but exposing a dev server to a network also exposes
its documentation. This is not a production documentation-access policy.

The [accepted ADRs](/reference) describe intended boundaries and unresolved
event and feed decisions.
