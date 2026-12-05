# Performance at the limits

The app caps what one person can reach: 100 tables per account, 500 members
per table (`MembershipLimits`), pages of 30 bets. The target is to stay fast
at those caps, with a few thousand people connected across 2–3 backend
instances. This page shows how to measure that, what was measured, and the
work still open. The decisions and the options weighed are in
[ADR 0006](/adr/0006-realtime-fan-out) (realtime) and
[ADR 0007](/adr/0007-home-feed-reads) (bet lists).

## Measure it yourself

Dev stack only; nothing here touches LAN or prod.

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
| `/bets/{id}/jackblack` | 11 | 4 |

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
| `/me/balance` | 5.7 / 14.8 | 5.4 / 21.4 |
| `/me/chat/latest` | 5.0 / 34.8 | 3.8 / 8.0 |

The last four didn't change; their spread is the noise floor. The bet pages
no longer depend on how much history the tables hold.

## Not done yet

Found while measuring, in rough order of impact:

- **`GET /tables/{id}/bets` doesn't page.** It returns every live bet,
  including settled bets whose points aren't settled yet, and those pile up
  if a table never settles. Page it like `/me/bets`.
- **Profiles load one request per person.** Home fetches each displayed
  person separately (about 50 requests on first load). A batch read
  (`GET /users?ids=…`, capped) would make it one.
- **Every instance runs every scheduled job.** The 17 `@Scheduled` jobs
  (locks, expiry, cleanup, sports polling) run on each instance. Bet work
  locks its rows, so there it costs duplicated queries, not double effects.
  The sports poll, though, would spend the provider's request budget once per
  instance. Before scaling out, give each job a Postgres advisory lock
  (`pg_try_advisory_lock`) so one instance runs it.
- **No query statistics.** Turn on `pg_stat_statements` in prod so slow
  queries show up by shape, next to the admin dashboard's per-route timings.
- **Audience queries on every instance.** Each instance looks up a table's
  members for each event, even with none of them connected; see
  [Kafka & Redis](/kafka-redis#realtime-fan-out-stays-a-broadcast).
