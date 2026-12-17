# ADR 0002: Publish committed events with PostgreSQL NOTIFY

- Status: accepted
- Date: 2026-11-11 (revised 2026-12-17)

## Context

Realtime clients and in-process caches must hear about changes, and an event
must never describe a change that didn't commit. Bet settlement and its ledger
entries must not diverge from what clients are told.

## Decision

Send each event with `pg_notify` on the channel `p2picks_events` inside the
transaction that makes the change (`common.Outbox.append`, which requires a
transaction). PostgreSQL delivers it to every listening connection when the
transaction commits, in commit order, and drops it on rollback. Each backend
instance listens on one connection of its own (`delivery.RealtimeListener`).
Events are not stored.

## Consequences

Delivery is at most once per listener: an instance whose connection drops
misses what was sent meanwhile. On reconnect it closes all its sockets, so
clients reconnect and refetch, which is the recovery path the realtime
contract already requires. No consumer may rely on events for state it can't
refetch.

Every event type and aggregate type is catalogued in `common.OutboxEvent`, and
`common.Outbox` is the only code that calls `pg_notify` (a test enforces it).
An envelope carries a stable event ID, aggregate identity, event type,
creation time and a JSON payload of ids, and must stay under 7,900 bytes
(PostgreSQL's limit is 8,000).

There is no history to replay. A consumer that needs replay (raw sports
ingest, analytics, audit) needs stored rows written in the same transaction,
or a durable broker ([Limits and events](/limits-and-events), item 6).

Until December 2026 events were stored in an `outbox` table and a relay
published them, first to Kafka and then to a Redis stream. Every reader
wanted only live events, so the table, the relay, the cleanup job and the
second store were replaced by `NOTIFY`, which also gives commit order and no
polling delay.

A future consumer with non-idempotent effects must record a processed-event
marker (by stable logical consumer and event ID) in the same transaction as
its effects. Event identifiers may be linkable to personal data and need
appropriate access and retention controls.
