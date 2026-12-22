# Pending (delete this file when everything here is done)

The working plan through the MVP and the Traction milestone. Only open work
is listed: what's built is described in the docs (`docs/site/status.md` says
what's built, `reference/domain-rules.md` the rules, `player-stats.md` the
sports data). Long-term product ideas live in `docs/site/roadmap.md`, "Later".

**Goal (owner, 2026-12-17):** grow traction, then possibly sell the app. That
favors portable parts, transferable accounts, usage metrics and runbooks.

## Handoff (for the next session)

**Where things stand.** All work is on `prod-prep`; `main` is untouched.
Phases 1 to 4 are built and documented. Production runs the beta on
p2picks.com (Beta, below); deploys are by hand with the `deploy-beta` skill
until the release workflow (owner, 2026-12-21).

**Pushing:** the owner pushes from VS Code (Sync, or `git push origin
prod-prep`); a push from the agent's shell has no GitHub credentials.

**How to work** (the rest is in `CLAUDE.md`): work on `prod-prep` only and
never push to `main`; commit each item on its own with its tests; no pull
request unless asked; leave the owner a human smoke test for UI changes.
They often read on a phone.

**Cloud session setup.** No API keys (BallDontLie, OpenRouter), no local
recordings and no `backend/.tools` JDK: set up Java 21 as
`docs/site/backend.md` describes. Integration tests need Docker
(Testcontainers); if `dockerd` won't start, remove a stale
`/var/run/docker/containerd/containerd.pid` and `/var/run/docker.pid` first.
Build and test against the fixtures in
`backend/app/src/test/resources/fixtures/balldontlie/`. Test runs use the
`dev` profile, so both leagues are on GOAT there.

## Phase 3 leftover (needs recordings)

- [ ] **Phase 3 exit check:** record a GOAT game night locally (start the dev
  backend with `PVPICKS_DEV_REAL_SPORTS=1`, while prod isn't polling) and cut chunks
  (`scripts/cut-sports-chunk.py`). Replayed, they should resolve every Next
  Score and King Of The Hill bet that washed under the old snapshot logic,
  except true ties. (Predict Drive's play words are checked against every
  play of the eleven NFL games of 2026-12-20: `PredictDriveRealGamesTest`.)

## Phase 4: Bet box (built; closing)

- [ ] **Owner:** keep marking the beta's typed bets Good or Wrong in the
  admin Bet log. Every few beta days (owner, 2026-12-21): Export, and Claude
  builds a new set with that day's slate (`bet-box-evals` skill), runs it
  blind once, then proposes fixes with the score before and after. The reading was rebuilt on 2026-12-20 around the owner's
  principles, from the 17 marked that day (the `beta1` eval set, all
  passing; [Bet box](/reference/domain-rules#bet-box)). Turn the next days'
  marks into a new blind eval set nobody tunes on, and decide further fixes
  from it. Still open: "same as last time but double it" sometimes becomes
  a custom question (model variance); "Bulls game, 3 points, 5 minutes" is
  unchecked since the rebuild.

## Suggested bets (spec: `scroll.md`, owner 2026-12-21)

A scrollable feed of ready-to-send bets in the Propose sheet, ranked per
table. The full spec and the owner's decisions are in `scroll.md` at the
repository root.

- [x] Phases 1 to 3 (shared ticket pieces; candidates, filters and feed read;
  send and Undo): built overnight 2026-12-21/22, committed on `prod-prep`
  (four commits: Radix update, toast taps, shared ticket pieces, the feed);
  live in `v1.0.0-beta.6`.
- [x] 2026-12-22 (owner): Type a bet in its own tab (For you first), tab
  info behind the title's (i), one League/Game/Mode for For you and Type a
  bet; dev runs on made-up games unless `PVPICKS_DEV_REAL_SPORTS=1`.
- [x] Owner decisions 2026-12-22, built before beta.6 (live in
  `v1.0.0-beta.6`):
  - an **Edit** button beside the send arrow: opens the mode's setup filled
    in from the ticket, then the usual Preview and Send; an edited send stays
    linked to its suggestion, marked edited (same mode, any terms);
  - King Of The Hill's suggested target gets a floor per stat (setup and
    feed);
  - feed pages: 200 an hour per account on top of 30 a minute and 500 a day;
  - fix `DemoBotsIntegrationTest.startupSeedsTheMainAccountsHistoriesConsistently`
    failing after midnight Eastern.
  Kept as is (owner): the starting wager isn't fitted to points limits; the
  focus game may lead until the Phase 4 learner; 10 proposals a minute
  includes suggested sends; no host switch for For you in the beta; both
  overnight fixes (Radix update, toast taps) stay.
- [x] Deployed as `v1.0.0-beta.6` (2026-12-22, 11:01 a.m. Eastern): backup
  `p2picks-2026-12-22T1548Z.dump` first (restore check passed, in S3), V2
  applied by Flyway, checks green.
- [ ] Owner's phone smoke test on the dev stack or after a deploy: open
  Propose at a table with a live game (For you opens first); scroll a few
  tickets; change a wager and a window on one; send it and tap Undo in the
  toast (the ticket comes back, the sheet stays open); send another and let
  the 5 s run out (it shows on the table); tap the pencil on a third, change
  its line, Preview and Send; set League to Card games; switch to All modes. Also check that a host-only table hides For you for a
  member.
- [ ] Phase 4 (per-table bandit), Phase 5 (thumbs on every bet), Phase 6
  (admin metrics, docs): a later session.
- [x] V2 is on prod since beta.6 (owner's exception, folded into V1 at the
  beta reset). **Never edit `V2__suggested_bets.sql` again, not even a
  comment:** Flyway checks its checksum and prod would refuse to start. A
  change needs a new migration (ask the owner first).

## Phase 5: MVP hardening and production (before launch)

### 5.1 Security hardening

- [ ] The owner's security list (to come: ask for it).
- [ ] Write an operator-access policy (who can reach the server and the
  database, and that open picks aren't read). Owner, 2026-12-22: picks stay
  unencrypted at rest for the MVP (the key would sit on the same server).
- [ ] Optional (security audit 2026-12-21): pin the CI workflow's actions to
  commit SHAs and add `gradle/actions/wrapper-validation` before Gradle runs.
- [ ] Optional: serve over IPv6 too (an IPv6 subnet on the edge network, with
  Caddy's IPv6 address trusted as well).
- [ ] Optional, last (roadmap, Milestone 3): a whole-app daily bet-box cap
  (or a credit limit on the OpenRouter key: no code); refused realtime
  subscriptions logged at WARN, not ERROR
  (`StompSubProtocolHandler` "Failed to send message", one per refusal);
  `{code, message}` errors for firewall-rejected paths (`;`, `%2e`, `%5c`
  get Spring's default JSON, `%5c` Tomcat's HTML page) and no `Via` header.

### 5.2 UI cleanup

- [ ] The owner's UI list (to come: ask for it).

### 5.3 Production setup

- [ ] **Owner:** GitHub push access for Claude (owner, 2026-12-21). Create a
  fine-grained token (GitHub, Settings, Developer settings, Fine-grained
  tokens): only this repository, Contents read and write, Administration
  read and write (for the next step), 90-day expiry. In this Mac's terminal,
  run `gh auth login --with-token` and paste it there (never in chat). Then
  Claude protects `main` (no direct pushes, no force pushes, no deletion)
  and pushes `prod-prep` and tags itself.

- [ ] A standard release process that enforces the release cadence
  (Production, "Release cadence": ideas listed there). Today it's a written
  rule only (owner, 2026-12-21).
- [ ] GitHub Actions: the test workflow is in (`.github/workflows/test.yml`;
  check its first run after the push). Still to do: a release workflow on
  version tags (build for the server's CPU, push to GitHub's
  container registry, deploy). The web image needs
  `--build-context caddy=infra/caddy` (the Compose file passes it). Prune old
  images (private storage is limited on the free plan).
- [ ] **Owner and a lawyer:** review the Terms and Privacy drafts
  (`client/src/features/legal/`). Fill in the three bracketed placeholders
  (where P2Picks may be used, governing law, breach notice), then set `DRAFT`
  to false in `legal/operator.ts`. The Privacy page's retention periods are
  set and pinned by tests (`*PrivacyTest`, `PrivacyPromisesTest`).
- [ ] Before any email beyond account notices (for example re-engagement): an
  unsubscribe setting, and a Privacy Policy line about it.
- [ ] Retry-key rotation and recovery. Today, replacing the key makes protected
  writes fail closed and invalidates chat cursors.
- [ ] Uptime check (owner, 2026-12-20): a free external check of
  `https://p2picks.com` and the health endpoint every 5 minutes, emailing the
  owner when it's down (owner's account, transferable).
- [ ] Later, observability: metrics, logs and alarms on a hosted service. Watch:
  - realtime listener reconnects (`RealtimeListener`), also shown on the
    admin Perf tab
  - the feed scheduler's budget use, backoffs and stale datasets per league
    (`FeedScheduler`, `sports_feed_status`)
  - lock and resolution failures (`BetLockWorker`, `SportsResolutionWorker`)
  - connected sockets (`RealtimeSessions`)
  - limit rejections (`RateLimits`)
## Beta (from 2026-12-20; still pre-MVP)

Owner decision (2026-12-20): production goes live for a few days with invited
friends, to watch how people play. The pre-MVP rules hold (V1 edited in
place, no backwards compatibility), and points and history may be reset once
when the beta ends (tell players up front; keep an encrypted dump first).
Phase 6 waits until the beta ends. Details: roadmap, Milestone 2.

**Live:** `v1.0.0-beta.6` (2026-12-22) on https://p2picks.com: Lightsail
"Ubuntu-1", us-east-2, static IP 3.130.189.19; daily encrypted backups to S3
(Production, "Backups"). Deploys with the `deploy-beta` skill.

- [ ] Phone smoke test on prod: Google sign-in, join a table, propose and
  settle one bet.
- [ ] **Next release: starting points + reset** (owner, 2026-12-22; one
  release, beta.7). Tables get starting points (the host enters them when
  creating): everyone starts there and can't go below 0, the host can top a
  player back up to the start, and Settle table records each player's final
  up/down against the host with a host-ticked Settled box, then resets
  everyone. Settle-ups (Friends tab, receipts, the 48-hour reject, the review
  gate) and every per-person points limit go. The reset keeps accounts and
  follows only; everything else is wiped, and V2 folds into V1.
  Also in it, already committed: the Add players messages (Request sent /
  Not added: they aren't taking table adds right now / Requested / Can't
  add; a Closed setting, a freeze and the person's own limits read alike),
  no re-asking within 30 days of a decline, and declines cancelled with
  waiting requests (on freezes too).
- [ ] **Owner decisions:** the rest of the blocking audit in `block.md`
  (questions 3 to 6; 1 and 2 are settled by starting points).
- [ ] **Owner, first thing:** move `~/p2picks-backup-age-key.txt` (the
  backups' private key, readable only by you) into your password manager,
  then delete the file. Without it no backup can be restored.
- [ ] During the beta: the release workflow and hosted monitoring (5.3).
- [ ] Watch: the admin Bet log, Perf and Sports tabs; note what players do and
  where they get stuck.
- [ ] End of beta (owner decides): encrypted dump, Phase 6, wipe, `v1.0.0`.

## Phase 6: Clean V1 and launch (last before the MVP)

The last pre-MVP pass, right before production goes live. Afterwards the code,
schema and docs read as one fresh version 1 with no leftovers from earlier
designs. Git history stays.

- [ ] Remove dead code and leftovers: unused classes, endpoints, flags,
  fixtures, config keys, the stray `prototype-ui` tag, and the `prototypes/`
  folder (its `.env` has nothing the app needs: the OpenRouter key is the same
  one as `infra/compose/.env`, Jev's model id is the app's default, and the
  Gemini key isn't used; keep that one in a password manager or revoke it).
- [ ] Rename every identifier that still uses old money words, internal ones
  included: error codes (`debt_cap_exceeded`), classes and methods
  (`DebtCalculator`, `DebtCapExceeded`), DB columns and API fields (`*_cents`,
  `wagerCents`). Pick the new unit name first (see the roadmap's undecided
  rename of "points") so this is done once.
- [ ] Re-read `V1__baseline.sql` against the code: no unused columns,
  constraints or indexes, consistent names, comments that describe now.
- [ ] Add an index on `table_invites (table_id, from_id, created_at)` for
  the host's Requested list and the decline check (security review,
  2026-12-22; deferred because V2 is deployed and the schema is frozen
  until the reset).
- [ ] Docs: fold superseded ADRs into the current pages (keep only ADRs that
  explain choices still in force; ADR 0003 still mentions the removed sign-in
  throttle), remove history notes and LAN-era wording, check every page
  describes the current state.
- [ ] Set the version to `1.0.0` (backend and client), wipe the databases, and
  tag `v1.0.0` for the first production deploy.

**From that deploy on, the no-backwards-compatibility rule ends.** The
versioning process replaces it:

- Flyway migrations are forward-only: `V2__…`, `V3__…`, never edited once
  merged. Schema changes go expand-then-contract (add, deploy, backfill,
  switch, remove later), so a deploy never breaks the running app or data.
- Semantic version tags (`v1.2.0`) drive the GitHub Actions deploys; a short
  `CHANGELOG.md` entry per release.
- Update `CLAUDE.md`, `.claude/rules/backend.md` and the `schema-change` skill
  to the new process in the same pass.

## Phase 7: Traction (after launch, ongoing)

- [ ] Usage metrics on a new admin tab: weekly active players, retention by
  sign-up week, tables and bets per week, modes played. Counted on the server
  from existing tables plus a daily rollup table.
- [ ] Onboarding and retention work, guided by the metrics.
- [ ] Ready for a new operator: the domain, Google OAuth client, BallDontLie
  key and AWS project held in accounts that can be transferred (a business
  account rather than a personal one; ask a lawyer about the entity and the
  points-only terms before any sale or paid feature).
- [ ] Optional: serve the static client from S3 and CloudFront.

## Backlog (no phase yet)

- [ ] Audience lookups run on every instance even when no member is connected
  there. This only matters with more than one instance.
- [ ] Default React Query `staleTime` (approved 2026-11-23). First give the
  queries without a realtime invalidation `staleTime: 0`.

## Nightly findings

Written Q&A from overnight work. Answer in chat; Claude moves each answer
into the spec or docs.

(None open. The 2026-12-21 night's questions were answered on 2026-12-22;
the decisions are under "Suggested bets" above.)

## Standing decisions (not in the docs; still guide open work)

Hosting, sign-in, Cloudflare, backups, deploys (GitHub Actions) and the
BallDontLie plans are in `docs/site/production.md` and ADR 0008.

- **Premium:** if it ever exists, it's only easier bet creation (the bet box
  included), from the same suggested lines as the free form; market lines are
  for every player. Charging money in a points app is a legal and positioning
  question to settle first.
- **Points language:** never book names, odds, prices, links or "Vegas" in
  the UI, API or stored tables.
- **Not planned:** a live play feed on tickets, past seasons of sports data.
