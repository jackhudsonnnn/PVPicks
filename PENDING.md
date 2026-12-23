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
`main`; commit each item with its tests; no pull request unless asked. Until
GitHub access is set up (section 1), the owner pushes (`git push origin
prod-prep --tags`). Warn the owner before backend test
runs (Testcontainers). Deploy only when the owner asks in the current
conversation (`deploy-beta`; the hotspot only when they're away from home).

**Cloud session setup.** No API keys (BallDontLie, OpenRouter), no local
recordings and no `backend/.tools` JDK: set up Java 21 as
`docs/site/backend.md` describes. Integration tests need Docker; if
`dockerd` won't start, remove a stale
`/var/run/docker/containerd/containerd.pid` and `/var/run/docker.pid`. Test
against the fixtures in `backend/app/src/test/resources/fixtures/balldontlie/`.

## 1. Next release: beta.8 (owner, 2026-12-23; building now)

Build in this order, each committed with its tests. **Schema:** one forward
migration, `V2__beta8.sql` (owner, 2026-12-23: keep players' points and
history; no reset). Never edit V2 once it's on prod; fold it into V1 at the
MVP reset.

- [ ] **Built 2026-12-23, uncommitted (ASK OWNER to run `/commit`):** on
  pick and sports tickets, choices other than your pick and the winner are
  dashed and greyed once a bet is Pending, Resolved or Washed (like For
  you); plus the docs cleanup of this session.
- [x] **Built 2026-12-23, uncommitted, tests green:** mode level pills
  (`GET /modes` level, pill in All modes and the (i)); Change result only
  when a result could move points (409 `result_cannot_change_points`,
  `viewerCanOverride` false; washing an open bet stays allowed; lock already
  washes nobody picked / one option); the `bet` chat kind removed
  (`V2__beta8.sql` drops it and `chat_messages.bet_id`; a deleted proposer
  now resolves through their bets); CI actions pinned to SHAs plus wrapper
  validation (Spring already skips ERROR logs for refused SUBSCRIBEs; a
  throttled WARN on subscription-limit hits instead); deletion keeps
  standings and top-ups test (the `table_invites` index was already in V1);
  personal-feed queries (tables list, my-bets, invites, chat previews) keep
  60 s staleTime via `setQueryDefaults` in `PersonalUpdates`, the rest
  stay at 0 because table feeds only run while the page is open.
  Reviewed: the fairness and security reviews found the open-bet refusal
  leaked the hidden split. Fixed: a result on a bet still taking picks locks
  first and a washing lock stands (test in `SportsBetIntegrationTest`).
- [x] **For you learner, thumbs and metrics (built 2026-12-23, uncommitted):**
  `Learner` (per-table Bayesian linear model, prior = hand weights × 0.05,
  precision 10, fade 0.99, noise 0.1; rewards seen 0 / send 1 / edited
  0.75 / thumb ±0.5 / lock 0.5 × share joined; 30 a day per account per
  table), Thompson sampling seeded per (table, viewer, session), safe top
  slot by mean, `mean_score` stored; thumbs `PUT /bets/{id}/vote` + footer
  control; admin For you section on the Bet log tab
  (`/admin/suggestions/metrics`); `scripts/suggestions-replay.py` (a replay
  of served sessions, not IPS: Thompson propensities aren't computable).
  Choices made: hand-made bets don't train the model directly (would need
  the candidate pool on every proposal; they already shape the features);
  no position feature (impressions only count after 1 s on screen); card
  games get no lock reward (pick bets only). `scroll.md` deleted.
  Security review fix: the cap counts teaching events in
  `suggestion_teaching` (30 sends+thumbs, 300 skipped tickets per account
  per table per day); `bet_votes.taught` keeps what a vote taught, so flips
  and re-votes can't teach past it; account deletion removes thumbs.
  Dev wiped and rebuilt 2026-12-23 on the final V2.
- [x] Reviewers ran (copy, fairness, security, docs-sync); their findings
  are fixed. Client 411 passed, lint 0 errors, tsc clean.
- [ ] Owner chose (2026-12-23): deploy right after their `/commit`, with the
  `deploy-beta` skill (backup first: V2 is a schema change; no live games).

## 1b. Release after: beta.9 (owner, 2026-12-23: "another day")

- [ ] **Running points totals per member** (V2): writers update a per-member
  total under the table lock they already hold; points reads stop summing
  the whole history. Backfill in V2 from today's sums, and a test that the
  totals match the sums after every writer.
- [ ] **Uptime check** (owner, 2026-12-23): `https://p2picks.com` and the
  health endpoint every 5 minutes, emailing the owner. **ASK OWNER**: their
  account (free service or Route 53 / CloudWatch), Claude walks them through.
  Hosted logs stay in MVP hardening.
- [ ] **Operator-access policy** (owner, 2026-12-23): who can reach the
  server and the database, that open picks aren't read (picks stay
  unencrypted at rest for the MVP); a page in the docs.

## 2. Owner tasks (ask in chat, one at a time)

- [ ] **ASK OWNER: push the beta.7 tag** (`git push origin v1.0.0-beta.7`),
  unless GitHub access is set up first.
- [ ] **ASK OWNER: GitHub push access for Claude, now** (owner, 2026-12-23).
  They create a fine-grained token (only this repository, Contents read and
  write, Administration read and write, 90-day expiry) and run `gh auth
  login --with-token` in this Mac's terminal (never in chat). Then Claude
  protects `main` (no direct or force pushes, no deletion) and pushes
  branches and tags itself.
- [ ] **ASK OWNER: phone smoke test of beta.7:** Google sign-in, a table
  with starting points, propose and call a bet, Settle table, tick Settled;
  For you: a ticket's arrow opens Preview, Send there; Edit opens the setup.
- [ ] **ASK OWNER: retry the freeze** after calling a U2Pick and after a host
  override, on their phone (the outcome menu fix wasn't reproduced in dev).
- [ ] **ASK OWNER: a monthly credit limit on the OpenRouter key** in their
  OpenRouter dashboard (owner, 2026-12-23; replaces a whole-app bet box cap).
- [ ] **ASK OWNER every few beta days:** mark typed bets Good or Wrong in the
  admin Bet log, then Export; Claude builds an eval set with that day's
  slate (`bet-box-evals` skill), runs it blind, and proposes fixes with the
  scores before and after. Open: "same as last time but double it"
  sometimes becomes a custom question; "Bulls game, 3 points, 5 minutes" is
  unchecked since the rebuild.
- [ ] **ASK OWNER later:** what Next drive is missing (deferred 2026-12-22),
  with a screenshot of a live Next drive ticket.
- [ ] **ASK OWNER later, optional:** an ADR for starting points (recommend the
  Phase 6 docs pass); more Privacy detail on standings and top-ups (only if
  the lawyer asks). The deletion test is in beta.8.
- [ ] Watch the admin Bet log, Perf and Sports tabs: what players do, where
  they get stuck, and (owner, 2026-12-23, instead of a recorded game night)
  whether Next Score and King Of The Hill bets still wash where the plays
  should decide them.
- [ ] **ASK OWNER at the end of the beta:** encrypted dump, Phase 6, wipe,
  `v1.0.0`.

## 4. MVP hardening and production (before launch)

- [ ] Release workflow on GitHub Actions (owner, 2026-12-23: before the
  MVP): a version tag builds the images for the server's CPU, pushes them to
  GitHub's container registry and deploys (the web image needs
  `--build-context caddy=infra/caddy`); prune old images. With it, a check
  that enforces the release cadence (Production, "Release cadence"). Check
  the test workflow's first run once Claude can push.
- [ ] Hosted logs and metrics (owner, 2026-12-23: before the MVP; the uptime
  check is in beta.8), watching realtime reconnects (`RealtimeListener`), the feed
  scheduler (`FeedScheduler`, `sports_feed_status`), lock and resolution
  failures (`BetLockWorker`, `SportsResolutionWorker`), connected sockets
  (`RealtimeSessions`) and limit rejections (`RateLimits`).
- [ ] **ASK OWNER (with a lawyer), before the MVP:** review the Terms and
  Privacy drafts (`client/src/features/legal/`), fill in the three
  bracketed placeholders, then set `DRAFT` to false in `legal/operator.ts`.
- [ ] Before any email beyond account notices: an unsubscribe setting and a
  Privacy Policy line about it.
- [ ] Retry-key rotation and recovery (today, replacing the key makes
  protected writes fail closed and invalidates chat cursors).

## 5. Phase 6: Clean V1 and launch (last before the MVP)

Afterwards the code, schema and docs read as one fresh version 1.

- [ ] Remove dead code and leftovers: unused classes, endpoints, flags,
  fixtures, config keys, the stray `prototype-ui` tag and the `prototypes/`
  folder (**ASK OWNER** to keep its unused Gemini key in a password manager or
  revoke it).
- [ ] Rename every identifier that still uses old money words, internal ones
  included (`debt_cap_exceeded`, `DebtCalculator`, `*_cents`, `wagerCents`,
  the `settlement` chat kind and report reason). **ASK OWNER** first for the
  new unit name (the roadmap's undecided rename of "points").
- [ ] Fold V2 into V1 and re-read `V1__baseline.sql` against the code: no
  unused columns, constraints or indexes, consistent names, comments that
  describe now.
- [ ] Docs: fold superseded ADRs into the current pages (ADR 0003 still
  mentions the removed sign-in throttle), remove history notes and LAN-era
  wording.
- [ ] Set the version to `1.0.0`, wipe the databases, tag `v1.0.0`.

**From that deploy on, the no-backwards-compatibility rule ends:** forward-only
Flyway migrations (expand, then contract), semantic version tags driving
deploys, a `CHANGELOG.md` entry per release. Update `CLAUDE.md`,
`.claude/rules/backend.md` and the `schema-change` skill in the same pass.

## 6. Phase 7: Traction (after launch)

- [ ] Usage metrics on a new admin tab: weekly active players, retention by
  sign-up week, tables and bets per week, modes played (server-side, plus a
  daily rollup table).
- [ ] Onboarding and retention work, guided by the metrics.
- [ ] **ASK OWNER:** move the domain, Google OAuth client, BallDontLie key and
  AWS project into transferable (business) accounts; a lawyer on the entity
  and the points-only terms before any sale or paid feature.

## 7. To explore (no decision yet; owner, 2026-12-23)

- Serving over IPv6 (an IPv6 subnet on the edge network, Caddy's IPv6
  address trusted too).
- The app's own `{code, message}` errors for firewall-rejected paths (`;`,
  `%2e`, `%5c`) and no `Via` header.
- Serving the static client from S3 and CloudFront.
- A shared For you model across tables (maybe a small neural network) once
  there are thousands of events; per-table data is too thin for one.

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
