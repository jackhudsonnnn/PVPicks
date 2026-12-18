# Project roadmap

Where the project is and what's left, grouped by milestone. See
[Project status](/status) for what's built. Work runs in parallel where
dependencies allow. No milestone has a date.

1. **LAN watch party:** done, then retired.
2. **MVP: production:** people play from anywhere, over weeks, and their data
   must last. Security hardening and UI cleanup come first.
3. **Traction:** measure how the app is used, improve onboarding and
   retention, and keep it ready for a new operator to take over.
4. **Later:** everything else.

## Milestone 1: LAN watch party (done, retired)

Game nights on one Wi-Fi network, served from the host's Mac. Real parties
ran (owner, 2026-11-21). The LAN mode, its sign-in codes and its party table
were then removed (owner decision, 2026-12-17): a group at a party makes its
own table, and one way to sign in (Google) keeps the code base small.

## Milestone 2: MVP: production

People play from anywhere, over weeks. Data is kept and backed up. Three
tracks, in parallel where they can be: security hardening, UI cleanup, and
production setup. The production design is
[ADR 0008](/adr/0008-production-hosting-and-sign-in). The stack is built and
tested locally ([Production](/production)); the server, DNS, Google client and
bucket aren't set up yet:

- one Lightsail server in the AWS project running the Compose stack, with
  nightly backups;
- players sign in with Google directly (no Cognito); the first sign-in
  creates the account, so anyone can join, and table invite links bring
  friends in;
- sessions last 30 days and renew while used.

The working list, with the owner's open decisions, is `PENDING.md` in the
repository root until the MVP ships.

## Milestone 3: Traction

Not started. Learn how the app is used and make it easy to grow and to
hand over.

- **Usage metrics** on a new admin tab: weekly active players, retention by
  sign-up week, tables and bets per week, and modes played. Counted on the
  server from existing data plus a small daily rollup table in PostgreSQL,
  with no third-party tracker.
- **Onboarding and retention** from what the metrics show: first-table
  setup, invites, and bringing back idle tables.
- **Ready for a new operator:** runbooks for deploy, backup, restore and key
  rotation; the domain, Google OAuth client, provider keys and hosting held
  in accounts that can be transferred; standard, portable parts
  ([ADR 0008](/adr/0008-production-hosting-and-sign-in)).

## Later

**Betting**

- Predict Drive (NFL only, never the NBA), designed on team totals of player stats; blocked
  until turnovers on downs can be detected
  ([Player stats](/player-stats#predict-drive-from-team-totals-design-blocked)).
- Quick Pick subscriptions and copying results between tables, with
  end-to-end points-limit enforcement across copies.
- More mode-specific wash triggers (owner's list; see the domain rules,
  "Wash triggers").
- Host-override options: a table setting for whether the host may override
  sports results they're in, and showing host-changed outcomes in the
  settlement message (domain rules, "Sports outcomes and host overrides").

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
  pause polling; player stats need All-Star, box scores GOAT), and deny its
  account tools.

**Social, tables and delivery**

- Keep reactions on older loaded chat messages current. Today a change
  refreshes the newest window and the message you reacted to.

**Documentation**

- An interactive API reference, once request execution and access
  safeguards are defined. Finish the API contract review.
