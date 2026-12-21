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

- [ ] **Phase 3 exit check:** record a GOAT game night locally (the dev
  backend with the key, while prod isn't polling) and cut chunks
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

## Phase 5: MVP hardening and production (before launch)

### 5.1 Security hardening

- [ ] The owner's security list (to come: ask for it).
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
- [ ] Google sign-in, known limitation: signing in with Google doesn't end the
  browser's earlier session (the return from Google can't see the
  SameSite=Strict cookie). It still expires or ends at sign-out. Fix if it
  matters: revoke it from the welcome or home page's first request.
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

- [x] Launch: live on https://p2picks.com since 2026-12-20, from tag
  `v1.0.0-beta.1`, minus the backup bucket. Lightsail "Ubuntu-1", us-east-2,
  static IP 3.130.189.19; Let's Encrypt certificates for both names; Google
  sign-in in production.
- [ ] Next beta deploy (rebuild the backend and the web image; no games
  live): everything committed since `v1.0.0-beta.2`, none of it live yet:
  - lines ask for `game_ids[]` (a one-game request was a 400, so Sunday
    night's line froze);
  - feed rounds stop starting work after 4 s (on 2026-12-20 the NFL slate's
    rounds ran 2 to 4 minutes, freezing scores and stats: the ticker's "Live
    scores are unavailable" spells and a player prop that washed at lock);
  - Predict Drive reads a play's team as the team with the ball after it (on
    real data every punt read as a turnover);
  - retention jobs (archived chat after a year; sports history before the
    previous season compacted) and the Privacy page's periods;
  - Caddy's logs drop visitors' addresses and headers;
  - live stats end with the Suggested line row (proposed, at lock, now);
  - the bet box reading rebuilt around the owner's principles (a name typed
    alone is a bet, phrases over the suggested line, words over dropdowns).
- [ ] While prod runs, the dev stack doesn't poll BallDontLie: both share one
  key's request budget. Its backend was stopped 2026-12-20; keep it stopped,
  or run it without the key.
- [ ] Phone smoke test on prod: Google sign-in, join a table, propose and
  settle one bet.
- [x] Backups to S3 (2026-12-20 night, docs: Production, step 5): bucket
  `p2picks-backups-594532712203` (versioned, 30-day lifecycle, TLS only),
  upload-only key on the server; the first dump was downloaded, decrypted
  and listed (49 tables) as a check.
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

## Decisions for the owner

### 1. Encrypt picks at rest

Picks are stored in plaintext, so anyone with infrastructure access can read
open picks.

- **For:** protects pick secrecy before lock from whoever runs the server.
- **Against:** it complicates every pick query (counts, lock-time reveal,
  resolution), and the key would live on the same server, so it protects
  little against the operator.
- **Recommendation:** not for the MVP. Write the operator-access policy down
  instead.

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
