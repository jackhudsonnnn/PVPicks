# Pending (delete this file when everything here is done)

The working plan through the MVP and the Traction milestone. Only open work
is listed: what's built is described in the docs (`docs/site/status.md` says
what's built, `reference/domain-rules.md` the rules, `player-stats.md` the
sports data). Long-term product ideas live in `docs/site/roadmap.md`, "Later".

**Goal (owner, 2026-12-17):** grow traction, then possibly sell the app. That
favors portable parts, transferable accounts, usage metrics and runbooks.

## Handoff (2026-12-19 evening, for the next session)

**Where things stand.** All work is on `prod-prep`; `main` is untouched.
Phases 1 to 4 are built and documented (the bet box: `reference/domain-rules.md`,
"Bet box"). Phase 4 still needs the owner's smoke test and a decision on
three blind eval misses. Also built and documented since (2026-12-19), each
in its own commit: four leagues (NBA, NFL, Custom, Card games) from
`GET /modes`; one Points limits section in the host panel; Quick Picks
removed and moved to the roadmap; the 10-second exit window on pick bets
(domain rules, "Exit window"); demo games on real rosters, rotating every
team, with upcoming games, and the bet box's "no game today" note.

**Pushing:** earlier commits (from `ec23712` on) may still be local only. The
owner pushes from VS Code (Sync, or `git push origin prod-prep`); a push from
the agent's shell hangs on the credential prompt.

**Next steps, in order:**
1. Owner: the smoke tests below (the bet box is item 2, this session's
   changes item 3). Their findings
   and the three blind misses (step 2) decide whether Phase 4 needs another
   round before Phase 5.
2. Blind eval misses (2026-12-19, real models; regression sets 150/151, the
   miss one the prototype also had; blind 44/48 and 38/42). Three critical,
   all in the frozen blind sets, so not tuned on: "Bills ML +150, 2 points"
   read as a spread on the suggested line, "same as last time but double it"
   as a custom question, "Thunder Wolves total 227.5" as a custom question.
   Run them again with `BetBoxEvalTest` (README in
   `backend/app/src/test/resources/betbox/evals/`).
3. UI notes from the browser check, for the owner: the app-wide toasts
   (bottom right, 7 s) can cover the Propose sheet's Send button on a phone
   while a reading's notes show (a newer reading clears them); "Bulls game,
   3 points, 5 minutes" read "Bulls game" as part of a custom question.
4. Then Phase 5.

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

## Human smoke tests (owner)

Do these before the next feature work lands on top:

1. On your phone and a desktop browser:
   - **Predict Drive:** start the `nfl-drives` scenario (Dev data, the
     flask icon beside the logo), propose Predict Drive on its game with a 30 s window, pick, and
     watch it settle "Touchdown" about two minutes in. Check the mode's (i)
     page reads well.
   - **Propose sheet:** an NFL-only mode (Predict Drive) opens on an NFL game.
     Totals and Spreads show "Suggested" lines where a fresh line exists, and
     "Set a line" otherwise; Player Props shows "Suggested" or "Season avg".
   - **Injury tags** in the player picker; **whole-number lines** (a total of
     exactly the line washes as a push).
   - **Live tickets** move within seconds of a score in a dev scenario.
   - **Next Score and King Of The Hill** on `nba-total-on-the-line` and
     `nfl-late-touchdown`.
   - **Sign out of other devices** (Preferences, Account): signed in on two
     browsers, the other one is signed out and this one stays.
   - **Fonts** look as before (they now come from our own server).
2. **Bet box** (dev stack with the OpenRouter key; any table, "+ New Bet"):
   - On the phone, type a dozen real-sounding bets: a prop, a spread, a
     total, a nickname ("Ant over 26.5"), a custom question, one in slang,
     one with a pick window ("5 minutes"), and one vague one. Each should
     land on the Preview when everything is clear, or on the setup with the
     fields to check marked, never on a wrong Preview.
   - Try the three dropdowns (league, mode, window) and the (i) tips.
   - A close call shows the switch row on the setup; switching keeps both
     filled in.
   - Admin workspace, **Bet log** tab: each message is there with what you
     did next (sent, edited, backed out); mark a few Good or Wrong, filter,
     and Export.
3. **This session's changes** (dev stack):
   - **Leagues:** the bet box League dropdown lists NBA, NFL, Custom and
     Card games, and Custom leaves only U2Pick; U2Pick's tags read NBA, NFL
     and Custom.
   - **Host panel:** one Points limits section with the table's limit and
     yours; no Quick Picks anywhere (host panel, About, Guide).
   - **Exit window:** propose a U2Pick with a 30 s window from one account
     and pick from two. When the clock hits 0, the ticket and the felt count
     10 seconds down in red: only your own side is tappable, and tapping it
     takes you out. The participant count doesn't drop until the bet locks,
     then picks show.
   - **Real prompts:** type bets about real players ("Jokic over 26.5
     points", a nickname, an NFL quarterback). One whose team is on a demo
     or real game today lands on it; one with no game says "… has no game
     today, so pick a game." The ticker now also shows the next two demo
     games per slot.
4. Tell the next session anything that looks off.

## Phase 1 to 3 leftovers (need the owner's key or recordings)

These close the exit checks of the built phases:

- **Phase 1 exit check:** with the prod config, a full NBA night and an NFL
  Sunday are stored (plays, lines, injuries, 5 s stats) within the budget,
  and the admin sports explorer shows them.
- **With the key, on a live NBA night and NFL Sunday (dev backend recording;
  the owner left the stack recording on the night of 2026-12-19):**
  - Run `scripts/check-feed-recordings.py`. Fix
    `GameLookup.Moment.endOfPeriod` if a label shows `?`, or the stats match
    if player totals routinely disagree with the scoreboard mid-game.
  - Check that NBA live box-score team totals match the scoreboard (Player
    Props and King Of The Hill wait for that at their start).
- **Phase 2 exit check:** a proposal on a live game opens with a fresh
  suggested line, whole lines push, and tickets move within seconds of the
  feed (covered by the smoke tests above, then once on a real game).
- **Phase 3 exit check:** record a GOAT game night locally and cut chunks
  (`scripts/cut-sports-chunk.py`). Replayed, they should resolve every Next
  Score and King Of The Hill bet that washed under the old snapshot logic,
  except true ties. Use the same recordings to confirm Predict Drive's NFL
  play-type words (rush, pass, sack, punt, field goal, kickoff, fumble,
  interception, touchdown, safety; tries: extra point, two-point,
  conversion), which are checked against five fixture plays only.

## Phase 4: Bet box (built; closing)

Built, tested and documented ([Bet box](docs/site/reference/domain-rules.md#bet-box),
the admin's Bet log, `BetBoxEvalTest`).

- [ ] **Owner's smoke test** (Human smoke tests, item 2).
- [ ] **The three blind misses** (Handoff, step 2): fix them, or accept them
  and leave the blind sets frozen.
- [ ] After launch, once the log has real messages: export marked rows and
  turn them into a new blind eval set that nobody tunes on.

**Accepted drawbacks** (not bugs to chase): readings aren't deterministic
(about 1 case in 10 changed over 3 tries), so a misread costs a tap, never a
bet; it leans toward making a bet, so players must read the Preview; off-slate
bets become custom questions the hosts settle; custom questions take 3 to 5
seconds (sports bets about half a second); the guard can over-refuse a
message that quotes an instruction; nicknames go stale between refreshes.

**Still open:**
- Jev is early access: rate limits, SLA and data retention are undocumented.
  It sits behind `BetBoxModels`, so the model can be swapped.
- Routing leans toward real modes over U2Pick for near fits; revisit the
  routing prompt when modes are added.
- **Premium:** if the bet box is ever paid, it may only be the faster way to
  create a bet, from the same suggested lines as the free form. Charging money
  in a points app is a legal and positioning question to settle first.

## Phase 5: MVP hardening and production (before launch)

### 5.1 Security hardening

- [ ] The owner's security list (to come: ask for it).
- [ ] Finish the security review of the production profile: headers,
  cookies, origins, secrets and exposed routes (the CSP, forwarded addresses
  and backups are done; re-check the forwarded-address test if Caddy ever
  gets `trusted_proxies`).
- [ ] Optional: serve over IPv6 too (an IPv6 subnet on the edge network, with
  Caddy's IPv6 address trusted as well).

### 5.2 UI cleanup

- [ ] The owner's UI list (to come: ask for it).

### 5.3 Production setup

- [ ] GitHub Actions: a test workflow on pushes and pull requests (backend
  suite with Docker, client tests, lint, types, docs build), and a release
  workflow on version tags (build for the server's CPU, push to GitHub's
  container registry, deploy). The web image needs
  `--build-context caddy=infra/caddy` (the Compose file passes it). Prune old
  images (private storage is limited on the free plan).
- [ ] The server (ADR 0008): one Lightsail 2 GB instance running the Compose
  stack, HTTPS on `p2picks.com` (`www` redirects), DNS on Cloudflare (DNS
  only). Runbook: docs, "Production".
- [ ] **Owner:** create the Google OAuth client in a Google Cloud project that
  can be transferred (not tied to a personal account). Set the consent
  screen's app name, the Terms and Privacy URLs, and the redirect URI
  `https://<domain>/api/auth/oauth2/callback/google`. Add a separate test
  client for `http://localhost:5173` to try it in dev.
- [ ] **Owner and a lawyer:** review the Terms and Privacy drafts
  (`client/src/features/legal/`). Fill in governing law and the retention
  periods, then set `DRAFT` to false in `legal/operator.ts`.
- [ ] Google sign-in, known limitation: signing in with Google doesn't end the
  browser's earlier session (the return from Google can't see the
  SameSite=Strict cookie). It still expires or ends at sign-out. Fix if it
  matters: revoke it from the welcome or home page's first request.
- [ ] Before any email beyond account notices (for example re-engagement): an
  unsubscribe setting, and a Privacy Policy line about it.
- [ ] If production uses TLS to PostgreSQL, set it in the JDBC URL or Hikari's
  `data-source-properties`. The realtime listener copies those.
- [ ] Retry-key rotation and recovery. Today, replacing the key makes protected
  writes fail closed and invalidates chat cursors.
- [ ] Observability: metrics, logs and alarms on a hosted service. Watch:
  - realtime listener reconnects (`RealtimeListener`), also shown on the
    admin Perf tab
  - the feed scheduler's budget use, backoffs and stale datasets per league
    (`FeedScheduler`, `sports_feed_status`)
  - lock and resolution failures (`BetLockWorker`, `SportsResolutionWorker`)
  - connected sockets (`RealtimeSessions`)
  - limit rejections (`RateLimits`)
- [ ] **Human smoke test** on the production server before launch: sign up
  with Google on a phone, join a table, propose and settle one bet of each
  kind, sign out of other devices, and check the Terms and Privacy pages.

## Phase 6: Clean V1 and launch (last before the MVP)

The last pre-MVP pass, right before production goes live. Afterwards the code,
schema and docs read as one fresh version 1 with no leftovers from earlier
designs. Git history stays.

- [ ] Remove dead code and leftovers: unused classes, endpoints, flags,
  fixtures, config keys, the stray `prototype-ui` tag, and the `prototypes/`
  folder once its feature is built or dropped.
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

- [ ] Demo bots read the split of open picks on a U2Pick to choose a side
  (`demo/BetBots.java`, `BotMind.pick`; fairness audit 2026-12-19): an
  information advantage over real players, demo only. Give them only the
  public count, or pick from the terms alone.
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

### 2. Data retention

How long to keep archived tables' data and a deleted account's data.
Archives are hidden after 90 days but never deleted, and deleted accounts
keep their tombstone and history.

- **For a policy now:** a production privacy baseline, decided once.
- **Against:** the points ledger must stay zero-sum, so history can be
  anonymized but not removed.
- **Sports history:** `game_snapshots`, `player_stat_snapshots`, plays and
  line history only ever grow, faster at 5-second polling. Recommendation:
  keep the current and previous season, then delete (or compact to final
  lines) in the same cleanup job.
- **Decide:** the periods (for example, remove archive chat after 1 year and
  anonymize deleted accounts at once), then build the cleanup job.

## Standing decisions (not in the docs; still guide open work)

Hosting, sign-in, Cloudflare, backups, deploys (GitHub Actions) and the
BallDontLie plans are in `docs/site/production.md` and ADR 0008.

- **Premium:** if it ever exists, it's only easier bet creation. Market lines
  are for every player.
- **Points language:** never book names, odds, prices, links or "Vegas" in
  the UI, API or stored tables.
- **Not planned:** a live play feed on tickets, past seasons of sports data.
