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

## 1. Live: v1.0.0-beta.9 (deployed 2026-12-23 14:45 UTC)

beta.9 (commit 9b0db44, client only): Follow, Follow back and Unfollow in a
member's profile at a table. beta.8 (4078b83, 14:20 UTC) shipped
`V2__beta8.sql` (Flyway history 1,2): never edit V2; a later beta schema
change is a V3, folded into V1 at the MVP reset. Rollback images are tagged
`:rollback` on the server (they are beta.8's).

## 1b. Next release: beta.10 (was planned as beta.9) (owner, 2026-12-23: "another day")

- [x] **Running points totals per member** (built 2026-12-23, uncommitted):
  `V3__running_totals.sql` adds `member_points` (top-ups and results since
  the last standing), kept by an AFTER INSERT trigger on ledger_entries,
  top_ups and standings (all insert-only), backfilled from the history.
  TablePoints, TableBalanceController and Standings read it. Every
  integration test checks afterwards that the totals equal the sums.
- [x] **Operator-access policy** (built 2026-12-23, uncommitted): Production,
  "Operator access".
- [x] Security review fixes: `member_points` refuses direct UPDATE, DELETE
  and TRUNCATE (only the trigger writes it); policy now says the Mac holds
  `.env.prod`, snapshots and server dumps are unencrypted, MFA, full
  handover checklist; Restore warns about data-only restores.
- [x] Owner 2026-12-23: the Mac copy of `.env.prod` is gone (owner saved
  it). Read-only role `p2picks_readonly` built
  (`infra/postgres/operator/readonly.sql`, `OperatorReadonlyRoleTest`); the
  deploy applies it after `up` (deploy-beta step 4).
- [ ] Full suite, dev rebuild (V3 backfill on the demo data), reviewers
  (security on the policy and trigger, docs-sync), then ASK OWNER to
  `/commit` and deploy (backup first: schema change).

## 2. Owner tasks (ask in chat, one at a time)

- [ ] **ASK OWNER: push the branch and tags** (`git push origin prod-prep
  --tags`: v1.0.0-beta.7, beta.8 and beta.9), unless GitHub access is set up
  first.
- [ ] **ASK OWNER: GitHub push access for Claude, now** (owner, 2026-12-23).
  They create a fine-grained token (only this repository, Contents read and
  write, Administration read and write, 90-day expiry) and run `gh auth
  login --with-token` in this Mac's terminal (never in chat). Then Claude
  protects `main` (no direct or force pushes, no deletion) and pushes
  branches and tags itself.
- [ ] **ASK OWNER: phone smoke test of beta.8 and beta.9:** Follow from a
  member's profile at a table; level pills in All modes, a
  thumb on a joined bet's ticket, Change result hidden on a one-sided bet;
  and from beta.7: Google sign-in, a table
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

- [ ] **Uptime check** (owner, 2026-12-23: "save this one for later"):
  options and the likely choice (Route 53 health check) are in the roadmap.
  ASK OWNER which service before building.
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
