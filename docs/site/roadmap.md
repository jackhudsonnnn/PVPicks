# Project roadmap

Where the project is and what's left, grouped by milestone. See
[Project status](/status) for what's built. Work runs in parallel where
dependencies allow. No milestone has a date.

1. **LAN watch party:** done, then retired.
2. **Beta:** production runs for a few days with invited friends, to see how
   people play. Still pre-MVP: data may be reset once at the end.
3. **MVP: production:** people play from anywhere, over weeks, and their data
   must last. Security hardening and UI cleanup come first.
4. **Traction:** measure how the app is used, improve onboarding and
   retention, and keep it ready for a new operator to take over.
5. **Later:** everything else.

## Milestone 1: LAN watch party (done, retired)

Game nights on one Wi-Fi network, served from the host's Mac. Real parties
ran (owner, 2026-11-21). The LAN mode, its sign-in codes and its party table
were then removed (owner decision, 2026-12-17): a group at a party makes its
own table, and one way to sign in (Google) keeps the code base small.

## Milestone 2: Beta

Production runs on `p2picks.com` (from 2026-12-20, owner decision) for a few
days with invited friends, to watch how people actually play before the MVP
is locked in. It is still pre-MVP:

- the no-backwards-compatibility rule holds: the V1 schema is still edited in
  place, except `V2__suggested_bets.sql` (suggested bets), a forward migration
  so production keeps its beta data;
- players are told up front that points and history may be reset once, when
  the beta ends (an encrypted dump is kept first);
- the Terms and Privacy pages are still drafts (marked as such);
- deploys are manual, from a pre-release tag (`v1.0.0-beta.N`), and the
  backup bucket, release workflow and hosted monitoring can land during the
  beta (Lightsail's daily snapshots cover the data meanwhile).

The beta ends when the owner decides. Then come the clean V1 pass (folding in
V2), a wipe,
and version `1.0.0` (Milestone 3).

## Milestone 3: MVP: production

People play from anywhere, over weeks. Data is kept and backed up. The
richer sports data and the features built on it ship before launch, so the
first production schema already holds them (not yet implemented):

- livelier sports data from BallDontLie's GOAT plan (bought for both
  leagues): about 5-second live stats, play-by-play, and injury tags in the
  player picker;
- a suggested line, prefilled in the propose form for spreads, totals and
  player props, and lines that may be whole numbers (an exact tie washes);
- Next Score and King Of The Hill decided from play-by-play, and Predict
  Drive (NFL) finished on it;
- describing a bet in plain words: a text box in the Propose
  sheet's Type a bet tab turns a message into a draft (it never creates a bet) and opens the
  Preview, or the mode's filled-in setup when something is missing or
  unsure (prototype in `prototypes/nl-mode-config`).

Then three tracks finish the milestone: security hardening, UI cleanup, and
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
- optional, last in security hardening (not yet implemented), from the
  attack test of the production stack (2026-12-19): a whole-app daily cap
  on bet-box calls (today each account has its own, so many accounts could
  drive up the wording model's cost; a credit limit on the provider key does
  the same with no code); refused realtime subscriptions logged as warnings,
  not errors, so nobody can flood the error log; and the app's own
  `{code, message}` errors (not the framework's) for paths the firewall
  rejects (`;`, `%2e`, `%5c`), without Caddy's `Via` header.
- a final clean pass before launch (not yet implemented): dead code and
  old names removed, one fresh V1 schema and version `1.0.0`; from the first
  production deploy on, schema changes are forward-only migrations and
  releases are semantic-version tags.

The working list, with the owner's open decisions, is `PENDING.md` in the
repository root until the MVP ships.

## Milestone 4: Traction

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

- **Quick Picks** (removed from the app 2026-12-19 until it's built whole):
  a host shares their table's bets with a code, and other tables that enter
  it get exact copies of each new bet. Every table still bets only among
  itself. Copies don't chain, the source table's results carry over, and a
  copy's host can wash it or set its result, which stops it following the
  source. Points limits apply to each copy at its own table. Open design:
  who may subscribe, safe code reuse, and backfill of bets already open.
- More mode-specific wash triggers (owner's list; see the domain rules,
  "Wash triggers").
- Host-override options: a table setting for whether the host may override
  sports results they're in, and showing host-changed outcomes in the
  settlement message (domain rules, "Sports outcomes and host overrides").
- Suggested bets, optional: a **nightly replay report** that replays the
  day's logged feeds against an alternative ranking (for example faster
  fading of old preferences) and shows on the admin view whether it would
  have reached a sent bet in fewer scrolls, so a ranking change is tuned on
  evidence before it goes live (not yet implemented).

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

**Maybe (undecided)**

- Rename the stake unit. "Points" collides with game scores ("over 225.5
  points for 2 points"). No name chosen yet. Any new name must follow the
  points-language rule: no currency or casino words (no coin, chip or
  bucks names). Until then, keep "points"; most people already say "for 2.5
  points" and context makes it clear.

**Documentation**

- An interactive API reference, once request execution and access
  safeguards are defined. Finish the API contract review.
