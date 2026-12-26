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

## 1. Live: v1.0.0-beta.12 (deployed 2026-12-24 04:04 UTC)

beta.12 (commit c45f19d): the "Hosts who follow you" invite setting (Request
or Closed, default Closed; `V5__followers_invites.sql`, Flyway at 5, with
`table_invite_mode`), Add players listing people you follow who chose
Request, declines that survive the host's unfollow, Host tab member cards.
beta.11 (5ad8797, V4) is live under it. Both shipped during live NBA games at
the owner's call, with no bets open. Backup before beta.12:
`daily/` at 2026-12-24T03:59Z (restore check passed). V2 to V5 are deployed:
never edit them; the next schema change is a V6. Rollback images are
beta.11's (a rollback past V5 needs the backup restore).

## 1b. Next release: beta.13 (built, committed on `prod-prep`, not deployed)

Also in it (owner, 2026-12-24): the realtime fix. A signed-in player could
send a STOMP `MESSAGE` frame that reached another online player's feed as if
the server had sent it (live in beta.12; no data exposed);
`delivery.SubscriptionGuard` now refuses every frame but the five a client
needs. Backend 656 passed, 2 skipped, 0 failed with it.

Joining needs the admin's approval (owner, 2026-12-23): sign-up files a
request (`V6__signup_requests.sql`, `security.SignupRequests`), Admin >
Users > Sign-up requests lets in or declines; declines and expiry (30 days)
delete everything; account deletion also deletes any leftover request.
Checks: backend 641/0, client 419 passed, lint 0 errors, tsc clean, browser
(admin desk + mini, welcome SE). Security and copy reviews applied. Open:
a flood of throwaway Google accounts could fill the 200 cap (per-address
daily limits would break the Privacy page's "addresses for up to an hour");
the admin declines one by one. A bulk decline is the fix if it ever happens.
Share links (owner, 2026-12-25; `V7__share_links.sql`, domain rules "Share
links") are also in it: a friend link beside Sign out and the host's table
invite link, one person each, 7 days. The host only, by the owner's choice.
Deploy needs a backup first (V6, V7). Before deploying, tell the owner that new
friends must be let in from Admin > Users.

## Nightly findings (2026-12-24, after the audit)

Full report (private artifact, for the owner):
https://claude.ai/artifact/Kq7bNheuz7zThyYTSusP1x

**Decided by the owner (2026-12-24, dialog):** the realtime fix ships in
beta.13; Spring Boot goes to a supported version next, as its own release
(3.5's free support ended 2026-06-30; recommend 4.2, check Modulith first);
targeted cleanup (one shared table-write path, one payout writer, one paging
helper, own threads for scheduled jobs, a Java formatter, dead code and stale
docs); no written report for management.

**Bugs still open from the audit** (part of the targeted cleanup): scheduled
jobs share the WebSocket heartbeat pool (production has 2 CPUs);
`BetBoxPipeline.run`'s two parallel fills share one plain `ArrayList` trace;
`OpenRouterModels.post` checks its size cap after reading the whole reply;
`RealtimeListener.run` catches only `SQLException`; `ArchiveRetention.clean`
calls its `@Transactional` method directly, so the four deletes aren't one
transaction (harmless: the next night finishes the job).

**ASK OWNER** (options and trade-offs are in the report; recommendation first):

1. Low-risk cuts: approve (leftovers, the For you learner with thumbs, docs
   trim) / keep thumbs / not yet.
2. Which modes survive the beta: a mode goes if fewer than 3 tables used it in
   the last two weeks / by feel / keep all.
3. Type a bet: test one structured AI request against the current reader with
   the existing evals, then decide / remove / leave.
4. Demo world: move to a dev-only module / move and shrink / leave.
5. Big structural changes (code-first API contract, client-made ids instead of
   retry keys, opaque sessions, one bet-mode interface): at the clean V1 / now /
   after launch.
6. Fresh Google sign-in for deleting players and strikes: yes / no.
7. Is the GitHub repository private? If public, deploy beta.13 before pushing
   (the realtime commit shows how the live hole works).

## 2. Owner tasks (ask in chat, one at a time)

- [ ] **ASK OWNER: push the branch and tags** (`git push origin prod-prep
  --tags`: v1.0.0-beta.10, beta.11 and beta.12), unless GitHub access is set up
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
