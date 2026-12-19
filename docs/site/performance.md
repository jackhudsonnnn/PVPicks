# Performance at the limits

The app caps what one person can reach: 100 tables per account, 500 members
per table (`MembershipLimits`), pages of 30 bets. The target is to stay fast
at those caps, with a few thousand people connected across 2–3 backend
instances. This page shows how to measure that, what was measured, and the
work still open. The decisions and the options weighed are in
[ADR 0006](/adr/0006-realtime-fan-out) (realtime) and
[ADR 0007](/adr/0007-home-feed-reads) (bet lists).

## Checked on every test run

Timings vary by machine, so the backend suite checks counts instead, and
fails the same way everywhere:

- **Queries per read** (`ReadCostIntegrationTest`): Home's reads and the
  table page's reads send the same SQL statements for a player at 2 small
  tables as at 12 bigger ones (more members, bets and chat). A read that
  starts querying once per table, member or bet fails it. `StatementLog`
  records the statements a request sends.
- **No scans of bet history** (same test): with bets at the caps (100 tables
  of 300), the generic plan of every statement those reads send finds its
  bets by index, never by scanning the whole table.
- **Realtime bursts** (`RealtimeCoalescerTest`, `RealtimeIntegrationTest`):
  20 chat messages in a burst reach Home as one or two invalidations.
- **Unchanged reads** (`ConditionalReadsIntegrationTest`): a refetch of
  something that hasn't changed comes back `304` with no body.
- **Profile batches** (`UserIntegrationTest`): one `GET /profiles` answers up
  to 50 people.

## Measure it yourself

Dev stack only; nothing here touches prod.

```sh
# A data set at the caps: cap_viewer hosts 100 tables, "Cap 001" seats 500,
# and every table has 300 settled bets plus 5 live ones (about 30,500 bets).
docker compose exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < scripts/load/seed-cap.sql

# p50/p95 of the reads Home makes, as cap_viewer.
node scripts/load/measure.mjs reads

# 100 members of Cap 001 connect; cap_viewer sends 20 chat messages;
# count the invalidations they receive. FEEDS picks what they subscribe to
# (default: the personal feed, as Home does now).
FEEDS=personal MESSAGES=20 node scripts/load/measure.mjs fanout 100
```

`measure.mjs` has no dependencies (Node's own `fetch` and `WebSocket`) and
signs in through the dev-only `POST /dev/demo/sign-in`. Signed-out writes,
sign-ins included, are limited to 120 a minute per address, so wait a minute
between `fanout` runs. `docker compose down -v` removes the seed with the
rest of dev data.

## Results (2026-12-05, dev stack on a laptop)

**Realtime fan-out** (20 chat messages in about half a second, 100 watchers):

| | Subscriptions per watcher | Invalidations delivered | Per watcher |
|---|---|---|---|
| Before: Home subscribed each table's bets and chat | 2 (203 for Home at the cap) | 2,000 | 20 |
| After: coalesced, Home on the personal feed | 1 (3 for Home) | 200 | 2 |

Each invalidation is a refetch, so the reads that follow dropped tenfold too.
In the browser, Home also throttles refetches per query to about one a
second, whatever number of tables report changes. A bet change no longer
refetches the "you have tickets" check once it has found one.

**Revalidation** (`pro` idle on Home for 90 seconds, real demo traffic): of
the refetches realtime set off, these came back `304` with no body because
nothing the viewer sees had changed:

| Read | 304 | 200 |
|---|---|---|
| `/me/bets` | 50 | 43 |
| `/me/chat/latest` | 31 | 8 |
| `/bets/{id}/game` | 11 | 4 |

**Bet list query at the cap** (`EXPLAIN ANALYZE` in Postgres, warm cache):

| Page | Before | After |
|---|---|---|
| Settled, 31 rows | 27.8 ms, seq scan of 30,335 bets, 1,781 buffers | 3.2 ms, 31 index rows per table, 309 buffers |
| Active, generic plan | 57 ms (status as `? IS NULL OR …`) | 11.5 ms |

**HTTP reads as cap_viewer** (`measure.mjs reads`, 20 runs each after a
warm-up run, p50 / p95 in ms; laptop timings vary by a few ms between runs):

| Read | Before | After |
|---|---|---|
| `/me/bets?status=ACTIVE` | 12.3 / 45.2 | 7.5 / 10.3 |
| `/me/bets?status=PENDING` | 17.0 / 57.4 | 8.0 / 10.6 |
| `/me/bets?status=SETTLED` | 35.3 / 50.2 | 10.1 / 16.8 |
| `/tables/{Cap 001}/bets` | 5.5 / 12.4 | 7.2 / 15.0 |
| `/tables` | 8.8 / 23.4 | 8.4 / 12.5 |
| `/me/chat/latest` | 5.0 / 34.8 | 3.8 / 8.0 |

The last three didn't change; their spread is the noise floor. The bet pages
no longer depend on how much history the tables hold.

## Background jobs

Every backend instance schedules the same 16 `@Scheduled` jobs. Most are
safe to run everywhere: the lock worker and the card-game
worker claim rows with `FOR UPDATE SKIP LOCKED` or row locks, so a second
instance shares the work instead of repeating it, the perf flush and
socket sweep only touch their own instance's memory, and the daily cleanups
(retry records, sessions, feed fetch log) delete idempotently.

Three jobs would cost something if they ran on every instance, so they run on
one instance at a time under a lease (`common.JobLeases`, the `job_leases`
table):

| Job | Every | Duplicates would cost |
|---|---|---|
| `sports.feed` (the feed scheduler's round) | 2 s | The provider's request budget, which is per account |
| `bets.sports-resolution` | 2 min | A scan of every Pending sports bet (its holder also resolves each game's bets when that game changes: [Limits and events](/limits-and-events#_7-game-changes-built)) |
| `bets.u2pick-expiry` | 10 min | A scan of Pending U2Picks |

A tick takes the job's lease until `now() + interval` and runs only if it
got it. The lease is held for the whole interval, so instances ticking a
moment apart don't both run. It is sticky: the holder renews it, and another
instance takes over only after the holder has missed a whole interval
(stopped or hung). A feed round can outlast its 2 s interval when the
provider answers slowly, so its lease covers the round for up to 30 s and
is cut back to 2 s from the round's end: rounds never overlap, and a hung
holder is replaced 32 s after its round began. The feed scheduler keeps its backoff, cursors and last
runs in `sports_feed_status`, so a takeover picks up where the holder left
off; only its request budget's token bucket lives in memory and starts full
again. Times come from PostgreSQL, so clock skew
between instances doesn't matter. A lease protects budget and efficiency,
not correctness: if two runs overlapped, row locks still prevent double
effects.

## Profiles in batches

Home and the table page show many people at once, and each avatar and name
needs that person's profile. `getProfile` (`features/people/api.ts`) collects
the lookups made in the same tick and sends them as one
`GET /profiles?ids=…` (up to 50 ids; a single lookup still uses
`GET /users/{id}`). The server checks every id with the same visibility rule
as the single lookup, in one query, and leaves out the people a single
lookup would 404. Every part of that rule starts from the person, by index
(their table memberships, receipts, and for a deleted player the chat
messages, system mentions and settlements that name them), so a batch costs
about 50 small lookups whatever the viewer's tables hold. On Home, `pro`'s
43 people take 4 requests.

## A table's live list

`GET /tables/{id}/bets` returns a table's Active and Pending bets plus the
newest 30 resolved bets whose points aren't settled yet
(`BetReadController.LIVE_RESOLVED`). Unsettled results could otherwise pile
up without bound at a table that never settles. Older ones are read when
opened, like any older bet. The Host panel's "N resolved bets are waiting"
count comes from `GET /tables/{id}/points-settlement`, which counts all of
them from a partial index (`bets_awaiting_points_idx`).

## Known limits

- **No query statistics.** `pg_stat_statements` is off, so slow queries show
  up only as the admin dashboard's per-route timings.
- **Audience queries on every instance.** Each instance looks up a table's
  members for each event, even with none of them connected; see
  [Limits and events](/limits-and-events#realtime-fan-out-stays-a-broadcast).
