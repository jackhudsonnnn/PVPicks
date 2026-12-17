# ADR 0006: Realtime fan-out

- Status: accepted; implemented 2026-12-05
- Date: 2026-12-05

## Context

Realtime messages are invalidations only (ADR 0002, the realtime contract):
an event says "table X's bets changed", and every viewer refetches over HTTP.
That keeps private data out of the socket, but the cost of one event is

> events × viewers × queries each viewer refetches

and nothing bounded any of the three. At the limits the app allows (100
tables per person, 500 members per table), measured on the dev stack with
`scripts/load/seed-cap.sql` and `scripts/load/measure.mjs`:

- **Events weren't bounded.** One member sending 20 chat messages in 0.4
  seconds sent 20 invalidations to every watcher: 2,000 deliveries to 100
  watchers, each followed by a refetch. A 500-member table chatting during a
  game would send 500 refetches per message. The write limits stop a single
  abuser eventually, but 500 honest members chatting at once never hit them.
- **Home subscribed per table.** Each table card subscribed to the table's
  bets and chat feeds: 201 subscriptions per connect at the cap. That is what
  set the 1,020-a-minute subscription limit, and why a reconnect loop locked
  accounts out (VULN-10).
- **Each event refetched several queries.** A bet event invalidated the
  `my-bets` prefix, which refetches Home's tickets, the in-play tables and the
  "any tickets" check together. Watching Home for 60 seconds, 220 events
  produced 211 requests.
- **The server scanned every subscription.** `RealtimeGateway` looked for the
  destination among every subscription on the instance for each event, so
  delivery cost grew with everyone connected, not with the table's members.

## Options

**Where to bound fan-out.**

| Option | For | Against |
|---|---|---|
| A. Leave it to the client (debounce refetches) | No server change | Every socket still receives every event; the server's send work and a hostile client are unbounded |
| B. Coalesce per table feed on the server (chosen) | Bounds both send work and refetches for every client, including ones we don't control; one place | In-memory per instance; up to a window of delay for the trailing change |
| C. Push data instead of invalidations | No refetch at all | Per-viewer payloads (picks hidden while Active, blocks) mean per-viewer rendering on the server; a privacy rule in two places |
| D. Per-viewer server-side rate limit | Precise | State per (viewer, feed); more memory and code than per table, same effect for the common case |

**How Home hears its tables.**

| Option | For | Against |
|---|---|---|
| E. Two subscriptions per table (before) | Simple routing | 201 subscriptions per connect; subscription cost scales with tables; drove the large subscribe limit |
| F. Server routes table changes to members' personal feed (chosen) | One subscription however many tables; the subscribe limit can shrink 3× | The server looks up members per event (one indexed query) |
| G. A wildcard or shared topic per user group | Broker does the work | The simple broker has no per-delivery authorization; a removed member would keep receiving |

**Delivery inside an instance.**

| Option | For | Against |
|---|---|---|
| H. Scan all subscriptions per event (before) | No extra state | Cost grows with every connected user |
| I. Look up the table's members, then their sessions (chosen) | Cost grows with the table's members; membership is already rechecked per delivery | One membership query per event per instance |
| J. Keep a table → sockets index | Fastest | Must track joins, removals and resubscribes; a stale index leaks events to removed members |

## Decision

- **B + F + I**, with a one-second window.
- `RealtimeCoalescer` holds one window per (table, feed). The first
  invalidation goes out at once. Later ones within the window fold into one
  that goes out when the window ends, and that send opens the next window.
  Two changes to the same bet stay `bet.changed` for that bet; changes to
  different bets become `bets.changed` for the table. Delivery to a chosen
  few (hosts and one member for permission changes) is not coalesced.
- `RealtimeGateway.toTable` looks up the table's members and their sockets on
  this instance. It sends to those subscribed to the table feed, and mirrors
  bet and chat changes to every member's `/user/queue/me` with `tableId`. The
  sessions are validated once per send.
- The client throttles Home's realtime refetches (tickets and chat previews)
  per query key, leading and trailing over 5 seconds (`useInvalidateSoon`),
  because Home now hears up to 100 tables on one feed. Your own actions and
  card-game tickets refetch at once. It de-duplicates per destination, because the same
  event can arrive on a table feed and on the personal feed.
- A live card game's ticket listens on the personal feed for its own bet. It
  polls every 4 seconds only while realtime is down; a reconnect refetches
  everything anyway.
- The subscription limit drops from 1,020 to 330 a minute (five times a full
  connect plus 20 table switches).

## Consequences

- Measured, 20 chat messages to 100 watchers: 2,000 deliveries before; 200
  after (2 per watcher: the first message at once, then one for the rest).
  Each watcher holds 1 subscription instead of 2, and Home 3 instead of 203.
- Worst case per viewer: about one refetch per list per second however busy
  their tables are. Freshness: the first change is immediate, and the last is
  at most one window late.
- Windows live in memory per instance. A restart can drop one pending
  invalidation, which the client covers by refetching on reconnect. With
  several instances, each coalesces the events it delivers. Every instance
  hears every event (`NOTIFY`), so each socket still gets one per window.
- The membership lookup runs on every instance for every table event, even
  where no member is connected. It returns early when the instance has no
  users. Next step if it shows up in profiles: check local sessions first.
- Ordering is unchanged. Invalidations carry no data, so a late or merged one
  only causes a refetch of the current state.
