# ADR 0007: Bet list reads across tables

- Status: accepted; the per-table page and indexes implemented 2026-12-05.
  HTTP revalidation (ETag) is deferred; see below.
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

## Revalidation (ETag → 304): deferred

The plan was to answer a repeat read that hasn't changed with `304 Not
Modified`. It isn't built, for two reasons:

- **Privacy.** Every per-user read is `Cache-Control: no-store`, so the
  browser never keeps it and never sends `If-None-Match`. A 304 needs `private,
  no-cache`, which puts bet history, balances and chat in the browser's disk
  cache, on borrowed phones at a watch party, for example.
- **Little left to save.** A shallow ETag (hash the response) saves only
  bytes; the server still runs the query. A deep ETag (a per-table version
  bumped on every change) skips the query, but a missed bump shows stale
  data, and the read side is now about tables × page size anyway.

Revisit if profiles show these reads dominating after the coalescing in ADR
0006, using per-table versions in PostgreSQL rather than in Redis.

## Consequences

- At the cap (100 tables, 30,000 bets), raw query time: the Settled page 27.8
  → 3.2 ms and 1,781 → 309 buffer reads; the Active page 5 ms custom and
  11.5 ms generic plan (57 ms before the status fix). HTTP numbers are in
  `docs/site/performance.md`.
- The cost now depends on the number of tables, not history. Tables per person
  is capped at 100 (`MembershipLimits`), which is what keeps it bounded.
- `GET /tables/{id}/bets` (one table's live bets) still returns them all.
  Unsettled points can pile up on a table, so it should page before
  production; see the status page.
