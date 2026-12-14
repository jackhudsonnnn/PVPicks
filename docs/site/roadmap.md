# Project roadmap

Where the project is and what's left, grouped by milestone. See
[Project status](/status) for what's built. Work runs in parallel where
dependencies allow. No milestone has a date.

1. **LAN watch party:** done. Real parties have run.
2. **MVP: production:** people play from anywhere, over weeks, and their data
   must last. Security hardening and UI cleanup come first.
3. **Later:** everything else.

## Milestone 1: LAN watch party (done)

A game night for about 5–15 guests on one Wi-Fi network, served from the
host's Mac over trusted HTTPS at `https://lan.p2picks.com`.
[LAN watch party](/lan) has the design, and the root README has the hosting
steps. Real parties have run (owner, 2026-11-21).

What it delivered:

- The `lan` profile and its Compose stack, with Caddy terminating HTTPS in
  front of the backend and a production client build. It has secure cookies,
  an HTTPS-only origin, forwarded headers trusted from Caddy, LAN-only keys,
  and every dev-only feature off.
- DNS on Cloudflare: one fixed name, whose A record is moved to the Mac's
  address at each location. A Let's Encrypt certificate comes from a DNS
  challenge and lasts 90 days.
- Accounts with per-player sign-in codes (a QR code on the admin's cards,
  blurred and rotatable), an admin with an environment-set password at
  `/admin`, admin account deletion, and the party table: the first player
  hosts it, and everyone after is seated as everyone's friend.
- Rate limits and the sign-in throttle; every LAN wash trigger; Jackblack;
  the slur filter.
- BallDontLie All-Star for the NBA and the NFL.

## Milestone 2: MVP: production

People play from anywhere, over weeks. Data is kept and backed up. Three
tracks, in parallel where they can be:

**Security hardening** (owner's list to come; what the docs already name):

- Revoking a single session ("sign out of other devices"). Freezing and
  deleting an account already end every session.
- Picks are stored in plaintext.
- A security review of the production profile before launch: headers,
  cookies, origins, secrets and exposed routes, like the LAN review. The
  December 2026 security audits fixed what they could ahead of prod; two items
  wait for the production setup:
  - Enforce the Content-Security-Policy. Caddy sends it report-only today,
    because the SSR client inlines its hydration scripts; enforcing needs a
    nonce per page.
  - Decide which proxy is trusted for client addresses once the AWS chain is
    chosen (load balancer → Caddy → backend, or load balancer → backend): set
    Caddy's `trusted_proxies` to the VPC range and Tomcat's
    `server.tomcat.remoteip.internal-proxies` to exactly the proxy in front,
    and test that a forged `X-Forwarded-For` doesn't change the address the
    throttles see. Production Redis must run with cluster mode off (the
    sign-in throttle's scripts touch two keys) and must not evict rate keys.

**UI cleanup** (owner's list to come).

**Production setup:**

- Hosting in the AWS project (selected Region), with HTTPS on the project's
  domain. Players sign in with Google; LAN's sign-in codes stay for local
  events.
- Backups, restore drills and retention for audit data, archives and outbox
  markers. Retry records (7 days) and ended sessions (30 days) are already
  cleaned up daily.
- Observability: metrics and logs through OpenTelemetry (not Kafka),
  consumer lag and a Kafka check in the admin Perf tab
  ([Kafka & Redis](/kafka-redis), item 5). The Perf tab's own timings
  (`perf_minutes`, 7 days) stay as the in-app view.
- Historic sports data: a backfill job that pulls past games, snapshots and
  player stats from the provider into the admin sports explorer, season by
  season. It's slow (a season may take a day at the provider's rate limits),
  so it runs in the background and resumes where it stopped.
- Event-driven sports resolution, then the production partition count and
  topics split by domain (items 6–7).
- Make the sports plan a per-league setting that drives poll rate,
  endpoints and offered modes (ADR 0005).

## Later

**Betting**

- Predict Drive (NFL), designed on team totals of player stats; blocked
  until turnovers on downs can be detected
  ([Player stats](/player-stats#predict-drive-from-team-totals-design-blocked)).
- Quick Pick subscriptions and copying results between tables, with
  end-to-end points-limit enforcement across copies.
- Maybe: a table setting for whether the host may override sports results they're in; showing
  host-changed outcomes in the settlement message.
- Every mode reuses the shared pick, privacy, limit, lock, pot-splitting and
  settlement transactions; only the feed supplies sports outcomes.

**Sports data**

- Check the recordings: how fast stats update, corrections after Final,
  and NFL status and quarter handling on a live Sunday.
- Cut finished games into chunks, then remove that day's raw recordings.
- Explore the provider's hosted MCP server
  ([balldontlie-api/mcp](https://github.com/balldontlie-api/mcp), not yet
  added) as a Claude tool beside `pvpicks-dev-db`, never in the backend: to
  check real box scores behind a disputed sports result, build dev scenarios
  from real games and catch provider API changes. Before adding it to
  `.mcp.json`: read the key from an environment variable (never committed),
  pick its key (its own, so lookups can't spend the poller's 5 a minute and
  pause polling; box scores and player stats need All-Star), and deny its
  account tools.

**Social, tables and delivery**

- An archive data cleanup policy.
- Keep reactions on older loaded chat messages current. Today a change
  refreshes the newest window and the message you reacted to.
- Ordering and gap detection beyond refetch-on-reconnect, and durable
  consumers that record processed events.

**Documentation**

- An interactive API reference, once request execution and access
  safeguards are defined. Finish the API contract review.
