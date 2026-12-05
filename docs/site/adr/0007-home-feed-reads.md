# ADR 0007: Bet list reads across tables

- Status: accepted; implemented 2026-12-05 (the per-table page, indexes and
  app-level revalidation).
- Date: 2026-12-05

## Context

`GET /me/bets` is Home's Tickets column, the in-play highlight, the "any
tickets" check and the Tickets page. It returns the newest bets across every
table the viewer is at, one page at a time. It ran as one query: join all of
the viewer's tables to all of their bets, sort, and take a page. At the cap
(100 tables of 300 settled bets each) the Settled page read all 30,000 bets to
return 31, so its cost grew with each table's whole history. Realtime made it
hotter, because every bet change at any of your tables refetches it (ADR 0006).

Two smaller costs rode along:

- Each page loaded every member of every table on it (up to 30 × 500 rows) to
  work out "can you call this bet". Only one settler rule needs the full list.
- The status filter was written `(? IS NULL OR status = ?)`. After a few runs
  pgJDBC switches to a server-side prepared statement, and Postgres may then
  cache a generic plan. A generic plan can't use the status index, so the
  Active page read every bet at each table: 57 ms instead of 5 in a test.

## Options

| Option | For | Against |
|---|---|---|
| A. Join, sort and limit (before) | One simple query | Reads every bet at every table; grows with history |
| B. Per-table page, then merge (chosen) | Each table reads at most one page from an index in page order, so the cost is about tables × page size whatever the history; no new state | 100 small index probes at the table cap; the query is more involved |
| C. A per-user feed table (fan-out on write) | One index range per page | A write per member per bet (500 per bet at the cap); has to be rebuilt on join and leave; a second copy of visibility rules |
| D. Cache pages in Redis | Fast repeats | Must be invalidated on every change at 100 tables, and Redis is a disposable cache (ADR 0003); realtime makes nearly every cached page stale at once |
| E. Read replicas | More capacity | Doesn't reduce work per read; adds replication lag right after your own action |

B is how fan-out-on-read timelines usually scale, and the per-table bound
matches the product limits (100 tables, pages of 30). C is the next step only
if tables per person rose by an order of magnitude.

## Decision

- The bet read walks the viewer's tables and, for each, takes at most `limit`
  bets from `(table_id, created_at DESC, id DESC)` or
  `(table_id, status, created_at DESC, id DESC)`, then merges and pages.
  The global top N can hold at most N bets from any one table, so the result
  is the same as before.
- The status condition is in the SQL only when a status is asked for, so a
  cached generic plan still uses the index.
- Capability flags load only the viewer's own membership at each table, plus
  every member only at tables with a Pending bet under "anyone not in the
  pot".
- A partial index, `bets_pending_idx`, covers Pending originals, so sports
  resolution and the U2Pick time limit no longer scan every bet.

## Revalidation (ETag → 304)

Realtime nudges make viewers refetch, and often nothing they see changed: a
reaction doesn't move a table's chat preview, and a bet changing at another
table doesn't change your first page of tickets. A revalidation answers those
refetches with `304 Not Modified` and no body.

| Option | For | Against |
|---|---|---|
| F. Browser HTTP cache (`private, no-cache` plus ETag) | Standard; no client code | Stores bet history, balances and chat on disk, on borrowed phones at a watch party too; every per-user read is `no-store` for that reason |
| G. Deep ETag from per-table versions (Redis or a column bumped on every change) | Skips the query too | A missed bump on any write path serves stale data even after a reconnect; a version row per table serializes writes at a busy table; Redis is disposable (ADR 0003) |
| H. Body-hash ETag, revalidated by the app (chosen) | Exact by construction (304 means identical bytes); keeps `no-store`; one filter and one client function; no write-path changes | The server still runs the query and renders the body; saves transfer, parsing and rendering, not database time |

Chosen: **H**. `common.ConditionalReads` (a `ShallowEtagHeaderFilter` that
allows `no-store` and hashes with SHA-256) tags every successful JSON `GET`.
`request()` in `client/src/lib/api-client.ts` remembers the last body and
ETag of up to 300 recent GETs, in memory only, and sends `If-None-Match`. On a
304 it hands back the remembered body. Sign-out clears it. Because the tag is
the body's own hash, a 304 can't be stale and reveals nothing to someone who
doesn't already hold the same bytes.

G stays the upgrade path if database time per read becomes the bottleneck:
version the few hottest reads in PostgreSQL, bumped in the same transaction
as the outbox event that already marks each change.

## Consequences

- At the cap (100 tables, 30,000 bets), raw query time: the Settled page 27.8
  → 3.2 ms and 1,781 → 309 buffer reads; the Active page 5 ms custom and
  11.5 ms generic plan (57 ms before the status fix). HTTP numbers are in
  `docs/site/performance.md`.
- The cost now depends on the number of tables, not history. Tables per person
  is capped at 100 (`MembershipLimits`), which is what keeps it bounded.
- Measured with `pro` idle on Home for 90 seconds: 50 of 93 `/me/bets`
  refetches, 31 of 39 `/me/chat/latest` and 11 of 15 Jackblack reads were 304s
  with no body.
- `GET /tables/{id}/bets` (one table's live bets) is bounded too: Active and
  Pending bets plus the newest 30 resolved bets awaiting points settlement;
  the Host panel counts all of them with `GET /tables/{id}/points-settlement`
  (see `docs/site/performance.md`).
