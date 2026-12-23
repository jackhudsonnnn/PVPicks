# Pending: Claude's worklist (delete this file when everything here is done)

## Handoff (read first)

**The owner does not read this file.** It's for Claude, to pick up and
finish the work. Anything that needs the owner (a decision, a sign-in, a
secret, a manual check) is marked **ASK OWNER**. Ask it in chat with an
AskUserQuestion dialog: the recommendation first, marked "(Recommended)",
and a trade-off for every option. Never assume the owner has seen something
just because it's written here. Only open work is listed; what's built is
in the docs (`docs/site/status.md`, `reference/domain-rules.md`). Long-term
ideas live in `docs/site/roadmap.md`, "Later".

**Goal (owner, 2026-12-17):** grow traction, then possibly sell the app. Favor
portable parts, transferable accounts, usage metrics and runbooks.

**How to work** (the rest is in `CLAUDE.md`): work on `prod-prep` only, never
`main`; commit each item with its tests; no pull request unless asked. The
owner pushes (VS Code Sync or `git push origin prod-prep --tags`): the
agent's shell has no GitHub credentials. Warn the owner before backend test
runs (Testcontainers). Deploy only when the owner asks in the current
conversation, and only while they're on the phone hotspot (`deploy-beta`).

**Cloud session setup.** No API keys (BallDontLie, OpenRouter), no local
recordings and no `backend/.tools` JDK: set up Java 21 as
`docs/site/backend.md` describes. Integration tests need Docker; if
`dockerd` won't start, remove a stale
`/var/run/docker/containerd/containerd.pid` and `/var/run/docker.pid`. Test
against the fixtures in `backend/app/src/test/resources/fixtures/balldontlie/`.

## 1. Next up, in order

- [ ] **Finish and commit the uncommitted work on `prod-prep`** (built
  2026-12-22, nothing of it committed yet). What's in it:
  - **Starting points** (replaces settle-ups): host-set starting points, Top
    up (gives back only what a player is down, never what's in play; never
    the host), Settle table with standings and a host-ticked Settled box,
    standings on leave and removal, V2 folded into V1. The review fixes are
    in too: a deleting host hands over first (or the table closes with a
    card); profile lookup through a standing only works at tables you can
    still read; covering indexes for the points sums; reworded docs.
  - **Blocking decisions** (owner, 2026-12-22): reactions from people you
    blocked are hidden, and their poll votes count without a name
    (`userId` null); a bet can be reported from its Details on the table
    page (`POST /reports` takes `betId`, column `reports.bet_id`); the block
    confirm (chat, profile, Friends) says "You're both at N tables. Their
    chat is hidden there; bets and points go on." (`GET
    /me/shared-tables/{userId}`). Blocked people's messages stay hidden
    (no placeholder).
  - Checks done: security, fairness, copy and docs reviews, all applied.
    Client: 413 tests pass, tsc clean, lint 0 errors. Docs build clean.
    Browser-checked in dev at iPhone mini and desktop: report a bet, the
    block line, the unnamed vote, Host Settle.
  - Still to do:
    1. Done 2026-12-22: full backend suite 628 passed, 0 failed, 2 skipped;
       Report this bet works at 375×667 (the earlier miss was the check).
    2. The `commit` skill is owner-only: ASK OWNER to run `/commit`.
    3. After the commit, tell the owner that `CLAUDE.md`,
       `.claude/agents/copy-reviewer.md`, `.claude/agents/security-auditor.md`
       and `.claude/rules/client.md` had their points wording updated.
- [ ] **Release `v1.0.0-beta.7` (owner decided 2026-12-22: release as soon as
  item 1 is committed, no warning to players).** It ships starting points with
  a prod reset that keeps only accounts and follows; everything else is wiped
  and everyone is signed out. Steps: `deploy-beta` skill, section 3b
  (rehearsed on a dev copy). The deploy still needs the owner's go in the
  current conversation and the hotspot: confirm both in one short dialog.
  After it's live, delete section 3b from the skill.
- [ ] **Beta.7 extras, built 2026-12-22, uncommitted** (owner's list): leavers
  on the Settle table card (marked Left/Removed; read by time since the
  previous session, no schema change); Run it back on the felt's strip for a
  finished card game; spread choices away then home (matches the cover
  widget; bets made before it would settle backwards, and the beta.7 reset
  wipes them, so wipe dev too); "Proposed by" and
  Details under the tear line on pick and sports tickets; For you choices
  greyed out and the arrow (paper plane, no fly-off) opens Preview, with the
  one-tap send, Undo and Sent row removed; paper plane on Type a bet too; rail
  search 16px on phones (iOS zoom); outcome menu non-modal (possible U2Pick /
  host override freeze: not reproduced in dev, so the fix is unconfirmed:
  ASK OWNER to retry on their phone after beta.7). Checks done: targeted
  backend 69/69, client 407 pass, lint and types clean, browser at mini and
  desk. Still to do before the release: full backend suite, run the
  fairness-auditor on the leavers card and docs-sync on the diff, then ASK
  OWNER to run `/commit`.
- [ ] **Next drive "needs more details": owner deferred 2026-12-22** ("we may
  have already done this"). ASK OWNER later what's missing, with a
  screenshot of a live Next drive ticket.
- [ ] **ASK OWNER later (owner deferred 2026-12-22, optional):** an ADR for
  starting points; more detail on the Privacy page about standings and
  top-ups; a test pinning that account deletion keeps standings and top-ups.
  Recommend: the test (cheap), the ADR in the Phase 6 docs pass, Privacy only
  if the lawyer asks.
- [ ] **Owner's own task (they keep it, 2026-12-22):** move
  `~/p2picks-backup-age-key.txt` (the backups' private key) into their
  password manager, then delete the file. Without it no backup can be
  restored. Claude never prints or reads it. Remind once after beta.7.
- [ ] **ASK OWNER:** phone smoke test on prod after beta.7: Google sign-in,
  create a table with starting points, propose and settle one bet, Settle
  table, tick Settled. Also the suggested bets flow: open Propose at a table
  with a live game (For you first), scroll, change a wager and window, send
  and tap Undo, send another and let 5 s run out, edit a third (pencil,
  change the line, Preview, Send), League to Card games, All modes; a
  host-only table hides For you for a member.
- [ ] Remove the dead `bet` chat kind: nothing writes `chat_messages.kind =
  'bet'` anymore, but chat reads, reactions, the user lookup, the demo
  and the docs still handle it. A suggested session holds the full brief;
  do it with Phase 6 at the latest.

## 2. Beta (live since 2026-12-20; still pre-MVP)

Production runs `v1.0.0-beta.6` on https://p2picks.com (Lightsail
"Ubuntu-1", us-east-2, static IP 3.130.189.19; daily encrypted backups to S3;
AWS Budgets alert `p2picks-monthly` at $20). Phase 6 waits until the beta ends.

- **V2 rule:** never edit `V2__suggested_bets.sql` while it's on prod (Flyway
  checks its checksum and prod would refuse to start). beta.7 folds it into V1
  with the reset; after that, V1 is again the only migration until the MVP.
- [ ] Watch: the admin Bet log, Perf and Sports tabs; note what players do and
  where they get stuck.
- [ ] **ASK OWNER at the end of the beta:** encrypted dump, Phase 6, wipe,
  `v1.0.0`.

## 3. Phase 3 leftover (needs recordings)

- [ ] **Phase 3 exit check:** record a GOAT game night locally (dev backend
  with `PVPICKS_DEV_REAL_SPORTS=1`, while prod isn't polling) and cut chunks
  (`scripts/cut-sports-chunk.py`). Replayed, they should resolve every Next
  Score and King Of The Hill bet that washed under the old snapshot logic,
  except true ties.

## 4. Bet box (built; closing)

- [ ] **ASK OWNER every few beta days:** keep marking typed bets Good or Wrong
  in the admin Bet log, then Export. Claude builds a new eval set with that
  day's slate (`bet-box-evals` skill), runs it blind once, then proposes
  fixes with the score before and after. Still open: "same as last time but
  double it" sometimes becomes a custom question (model variance); "Bulls
  game, 3 points, 5 minutes" is unchecked since the rebuild.

## 5. Suggested bets, later phases (spec: `scroll.md`)

- [ ] Phase 4 (per-table bandit), Phase 5 (thumbs on every bet), Phase 6
  (admin metrics, docs): a later session. Delete `scroll.md` when they ship.

## 6. MVP hardening and production (before launch)

### Security

- [ ] **ASK OWNER:** their security list.
- [ ] Write an operator-access policy (who can reach the server and the
  database, and that open picks aren't read). Owner, 2026-12-22: picks stay
  unencrypted at rest for the MVP.
- [ ] Scalability: points reads sum a member's whole table history (ledger
  minus standings, and top-ups), some under the table lock. Covering indexes
  are in; before the MVP, keep running per-member totals that the writers
  update under the lock they already hold.
- [ ] Optional: pin the CI workflow's actions to commit SHAs and add
  `gradle/actions/wrapper-validation` before Gradle runs.
- [ ] Optional: serve over IPv6 too (an IPv6 subnet on the edge network, with
  Caddy's IPv6 address trusted as well).
- [ ] Optional, last: a whole-app daily bet-box cap (or a credit limit on the
  OpenRouter key); refused realtime subscriptions logged at WARN, not ERROR
  (`StompSubProtocolHandler` "Failed to send message"); `{code, message}`
  errors for firewall-rejected paths (`;`, `%2e`, `%5c`) and no `Via` header.

### UI

- [ ] **ASK OWNER:** their UI list.

### Production setup

- [ ] **ASK OWNER:** GitHub push access for Claude. They create a
  fine-grained token (only this repository, Contents read and write,
  Administration read and write, 90-day expiry) and run `gh auth login
  --with-token` in this Mac's terminal (never in chat). Then Claude protects
  `main` (no direct or force pushes, no deletion) and pushes itself.
- [ ] A standard release process that enforces the release cadence
  (Production, "Release cadence"). Today it's a written rule only.
- [ ] GitHub Actions: check the test workflow's first run after the push. Add
  a release workflow on version tags (build for the server's CPU, push to
  GitHub's container registry, deploy; the web image needs
  `--build-context caddy=infra/caddy`); prune old images.
- [ ] **ASK OWNER (with a lawyer):** review the Terms and Privacy drafts
  (`client/src/features/legal/`), fill in the three bracketed placeholders
  (where P2Picks may be used, governing law, breach notice), then set `DRAFT`
  to false in `legal/operator.ts`.
- [ ] Before any email beyond account notices: an unsubscribe setting and a
  Privacy Policy line about it.
- [ ] Retry-key rotation and recovery (today, replacing the key makes
  protected writes fail closed and invalidates chat cursors).
- [ ] **ASK OWNER (their account):** an uptime check of `https://p2picks.com`
  and the health endpoint every 5 minutes, emailing them when it's down.
- [ ] Later, observability on a hosted service. Watch realtime listener
  reconnects (`RealtimeListener`), the feed scheduler's budget, backoffs and
  stale datasets (`FeedScheduler`, `sports_feed_status`), lock and
  resolution failures (`BetLockWorker`, `SportsResolutionWorker`), connected
  sockets (`RealtimeSessions`) and limit rejections (`RateLimits`).

## 7. Phase 6: Clean V1 and launch (last before the MVP)

Afterwards the code, schema and docs read as one fresh version 1.

- [ ] Remove dead code and leftovers: unused classes, endpoints, flags,
  fixtures, config keys, the stray `prototype-ui` tag and the `prototypes/`
  folder (**ASK OWNER** to keep its unused Gemini key in a password manager or
  revoke it).
- [ ] Rename every identifier that still uses old money words, internal ones
  included (`debt_cap_exceeded`, `DebtCalculator`, `*_cents`, `wagerCents`,
  the `settlement` chat kind and report reason). **ASK OWNER** first for the
  new unit name (the roadmap's undecided rename of "points").
- [ ] Re-read `V1__baseline.sql` against the code: no unused columns,
  constraints or indexes, consistent names, comments that describe now.
- [ ] Add an index on `table_invites (table_id, from_id, created_at)` for the
  host's Requested list and the decline check.
- [ ] Docs: fold superseded ADRs into the current pages (ADR 0003 still
  mentions the removed sign-in throttle), remove history notes and LAN-era
  wording.
- [ ] Set the version to `1.0.0`, wipe the databases, tag `v1.0.0`.

**From that deploy on, the no-backwards-compatibility rule ends:** forward-only
Flyway migrations (expand, then contract), semantic version tags driving
deploys, a `CHANGELOG.md` entry per release. Update `CLAUDE.md`,
`.claude/rules/backend.md` and the `schema-change` skill in the same pass.

## 8. Phase 7: Traction (after launch)

- [ ] Usage metrics on a new admin tab: weekly active players, retention by
  sign-up week, tables and bets per week, modes played (server-side, plus a
  daily rollup table).
- [ ] Onboarding and retention work, guided by the metrics.
- [ ] **ASK OWNER:** move the domain, Google OAuth client, BallDontLie key and
  AWS project into transferable (business) accounts; a lawyer on the entity
  and the points-only terms before any sale or paid feature.
- [ ] Optional: serve the static client from S3 and CloudFront.

## 9. Backlog

- [ ] Audience lookups run on every instance even when no member is connected
  there (matters only with more than one instance).
- [ ] Default React Query `staleTime` (approved 2026-11-23): first give the
  queries without a realtime invalidation `staleTime: 0`.

## Standing decisions (not in the docs)

Hosting, sign-in, Cloudflare, backups and deploys are in
`docs/site/production.md` and ADR 0008.

- **Premium:** if it ever exists, only easier bet creation; market lines are
  for every player. Charging money in a points app is a legal question first.
- **Points language:** never book names, odds, prices, links or "Vegas" in
  the UI, API or stored tables.
- **Not planned:** a live play feed on tickets, past seasons of sports data.
- **Cost alert, not a spend limit:** AWS Settings' spend limit would pause the
  project (and the site) when hit.
