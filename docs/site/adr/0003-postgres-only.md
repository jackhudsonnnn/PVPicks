# ADR 0003: PostgreSQL is the only store

- Status: accepted
- Date: 2026-11-11 (revised 2026-12-17)

## Context

Rate limits, the sign-in throttle, caches and realtime fan-out each want
shared state across backend instances. A second store (Redis was used until
December 2026) costs money and memory, adds an outage mode to design for, and
must never corrupt betting or settlement.

## Decision

PostgreSQL holds every record and all shared state:

- business records, sessions and HTTP idempotency records in ordinary tables;
- limit counters (rate limits, the sign-in throttle) in an `UNLOGGED` table,
  `counters` (`common.Counters`), which skips the write-ahead log and is
  emptied after a crash;
- request timings for the admin Perf tab (`perf_minutes`), also `UNLOGGED`:
  monitoring data a crash may lose;
- committed events through `NOTIFY` (ADR 0002).

Caches of shared data live in each instance's memory and are invalidated by
committed events (`sports.TickerCache`).

## Consequences

There is one dependency to run, back up and watch, and no partial outage
(cache down, database up) to design for. Losing the counters after a crash
only resets the limit windows.

Counter writes add load to PostgreSQL: the read backstop makes every `GET` one
small upsert. Load tests at 100 players keep this well within one small
server ([Performance](/performance)). If a measured load outgrows it, move
counters to a store built for them rather than loosening limits.

The HTTP duplicate-prevention window is at least 24 hours: the idempotency
record stays in PostgreSQL for at least 24 hours after commit, atomically with
the mutation. Retention and deletion must account for personal data and avoid
recording plaintext picks, notes or other request bodies in logs or
fingerprints.
