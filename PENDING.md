# Pending (delete this file when everything here is done)

The working list through the MVP and the Traction milestone. The docs
describe what's built and keep the long-term product ideas
(`docs/site/roadmap.md`, "Later"); near-term work and open decisions live
here. Background on the 2026-12-17 cost work (Kafka and Redis removed, events
on PostgreSQL NOTIFY, limit counters in an unlogged table, Home refresh every
5 s): `docs/site/limits-and-events.md`, ADR 0002 and 0003.

**Goal (owner, 2026-12-17):** grow traction, then possibly sell the app. The
docs say this neutrally (a Traction milestone, ready for a new operator).
That favors portable parts, transferable accounts, usage metrics and runbooks.

## Decided (2026-12-17)

- **Next track:** the production path (sign-in, sessions, the server).
- **Hosting:** one Lightsail 2 GB server running the Compose stack, about
  $12.50/mo. Move the database to RDS later only if data or downtime demands
  it. Design: ADR 0008.
- **Sign-in:** Google directly from Spring Security, not Cognito or
  serverless (ADR 0008).
- **Sign-up:** anyone with a Google account; the first sign-in creates the
  account and asks for a username.
- **Sessions:** 30 days, sliding.
- **Admins:** sign in with Google too; the admin role goes to Google accounts
  allowlisted in server config. No passwords in production.
- **Google data:** store the subject id and email only. Email is never shown
  to other players; the privacy policy and retention decision cover it.
- **Sign-up gate:** one checkbox at first sign-in, "I'm 18 or older and agree
  to the Terms and Privacy Policy", with the date stored.
- **Policy pages:** I draft plain-language Terms and Privacy Policy pages
  (points language), and a lawyer reviews them before public launch.
- **Indexes:** add both (task under "Load and code").
- **Usage metrics:** our own, in PostgreSQL, on an admin tab. No third-party
  tracker.
- **Premium:** if it ever exists, it's only easier bet creation. Market
  lines are for every player.
- **Admin sessions:** 12 hours, never renewed. Google sign-in is a redirect,
  not a popup.
- **Address:** the app at `p2picks.com`; `www.p2picks.com` redirects to it.
- **Cloudflare:** DNS only (grey cloud). Caddy gets the Let's Encrypt
  certificate itself. Switch to the proxy later only if attacked.
- **Backups:** a nightly `pg_dump`, encrypted with age, to an S3 bucket the
  server can only upload to (cents a month, 30 days kept; changed from a
  Lightsail bucket on 2026-12-18), plus Lightsail's automatic daily snapshots.
- **Deploys:** GitHub Actions, no Jenkins. Every push and pull request runs
  tests, lint and types. A version tag (`v0.1.0`) builds both images, pushes
  them to GitHub's container registry, and the server pulls and restarts.
  The nightly backup-restore check runs on the server, not in CI.
- **LAN mode is removed** before the production stack: no party table, sign-in
  codes, QR links, admin passwords or LAN stack. Parties use an ordinary table
  in production. Dumps already in `recordings/lan/` stay.

## Decisions for the owner

### 1. BallDontLie GOAT for the NBA after the NFL season

GOAT is **$39.99/mo per league** (not $60), versus All-Star at $9.99.
All-Access is $299.99/mo for every league. A 7-day GOAT trial runs at
5 requests a minute.

- **For:**
  - **Rate limit:** 600 requests a minute, versus 60 on All-Star. Polling
    could run at a few seconds, and the historic backfill (Production setup,
    below) would take minutes instead of a day.
  - **Live box scores:** one call returns every live game's player stats. That
    could replace the stats poller's per-game rotation, which is simpler and
    fresher.
  - **Market lines:** betting odds (spreads, totals, moneyline) and player
    props from the 2025 season on. These are the input for the market
    lines every player sees (decision 2).
  - **More data:** season averages, advanced stats, play-by-play, win
    probabilities, lineups, standings and leaders, which open new NBA modes.
- **Against:**
  - About +$30/mo, so the provider would cost 3× the server.
  - Code work comes first: the per-league plan setting (Sports, below),
    odds ingestion and storage, and dev replay of odds. The odds code can only
    be tested with a GOAT key, through the trial or recordings.
  - NBA play-by-play is no reason to buy GOAT for Predict Drive: that mode is
    NFL only (owner decision, 2026-12-17).
- **Terms (balldontlie.io, 2026-10-20):**
  - Commercial use, display and caching are allowed.
  - You may not call it "official league data".
  - Live data is best effort.
  - It shouldn't be the only basis for settling bets without verification.
    Host overrides already cover this.
- **Recommendation:** let All-Star NFL lapse when the season ends. Use the
  GOAT trial to prototype odds ingestion. Buy GOAT for the NBA only once
  decision 2 is a yes.

### 2. Market lines for everyone (needs decision 1)

With GOAT, every player sees the live market lines and can propose from them
for free. The proposal form suggests balanced lines, for example a totals or
spread line near the market's, or player props near their market lines.
Premium (decision 3) adds nothing here.

- **For:**
  - Lines near the market split close to 50/50, which suits the fairness
    rule.
  - Faster proposals.
  - A clear first use of GOAT data.
- **Against and risks:**
  - **Fairness:** every player sees the same lines, so there's no
    information advantage. A suggestion must help set a neutral line, never
    say which side is likely to win.
  - **Points language:** the data comes from sportsbooks (DraftKings,
    FanDuel, Kalshi and others). The UI can show the line itself ("BOS −6.5",
    "Total 221.5") but never "Vegas", book names, odds or prices, or anything
    that reads like a sportsbook. Call it the "market line" or just "line".
  - It needs a stored odds history and a fallback when no line exists.
- **Decide:** whether lines are shown on the game, pre-filled in the form,
  or both. Keep them as lines, not pick advice ("BOS is likely to cover"),
  even for everyone, because advice reads like a tipping service.

### 3. Natural-language bet builder (premium, further out)

A player types "Curry over 4.5 threes tonight" and the app fills in the
proposal form. The player confirms, and the server validates it like any
other proposal.

**Jev (TypeSafe AI) fits this well.** It's a hosted "decision" model, not a
chat model: you send text plus a schema of questions and get structured
answers, each with a confidence score. A proposal is a finite space: mode,
game, player, stat, side and line, with stake capped by the table limits. So
the server builds the choices from today's real games and rosters, Jev picks
among them, and anything below a confidence threshold becomes a question back
to the player ("Did you mean Stephen or Seth Curry?"). A small chat model
(Claude Haiku 5.5) is the fallback for free-form custom questions, which
aren't a finite choice.

Known so far, from jevai.net. That's a community site that isn't the vendor's,
so check every point against docs.typesafe.ai first:

- **Price:** $0.084 per million input tokens, and output is free. A request is
  a few hundred tokens, so even thousands of requests a day cost cents.
- **API:** HTTP only, with no SDK, which a Spring `RestClient` handles easily.
  Limits: 64k tokens per request, 32k per question.
- **Maturity:** version 1.14 (October 2026), still in early access. Rate
  limits, SLA, data retention, license and latency are all unstated.

- **For:**
  - The fastest way to propose.
  - Choice questions can only return a valid option, so a mis-parse can't
    produce an invalid bet. The server still checks everything.
  - Confidence scores give a clean "ask the player" path.
  - Very cheap, and with little prompt-injection exposure, because the output
    is a choice, not text.
- **Against and risks:**
  - It's an early-access vendor whose limits and retention are undocumented.
    Keep it behind one interface so the model can be swapped.
  - Player text goes to a third party, which needs a privacy-policy line.
  - It needs its own rate limit.
  - The model must never see other players' picks or hidden data (the
    visibility rule). Send only the player's own text and public game data.
  - Numeric fields (line, stake) may suit plain parsing better than a model.
  - **Charging money for features of a points betting app** is a legal and
    positioning question you should settle first (points have no cash value).
  - **Fairness:** premium is only the faster way to create a bet. It makes
    the same bets from the same lines as the free form (decision 2), so
    payers get no information advantage.
- **Decide:** whether premium features exist at all, and under what terms,
  before building anything paid. If yes: Jev for choices, with Haiku as the
  fallback.

### 4. Encrypt picks at rest

Picks are stored in plaintext, so anyone with infrastructure access can read
open picks.

- **For:** protects pick secrecy before lock from whoever runs the server.
- **Against:**
  - It complicates every pick query (counts, lock-time reveal, resolution).
  - The key would live on the same server, so it protects little against the
    operator.
- **Recommendation:** not for the MVP. Write the operator-access policy down
  instead.

### 5. Data retention

How long to keep archived tables' data and a deleted account's data.
Archives are hidden after 90 days but never deleted, and deleted accounts
keep their tombstone and history.

- **For a policy now:** a production privacy baseline, and you'd decide it
  once.
- **Against:** the points ledger must stay zero-sum, so history can be
  anonymized but not removed.
- **Decide:** the periods (for example, remove archive chat after 1 year and
  anonymize deleted accounts at once), then build the cleanup job.

## MVP: security hardening

- [ ] Your security list (to come).
- [ ] Self-host the fonts (today every visit loads Google Fonts, which sees
  each visitor's IP address). Then drop the Privacy Policy's Google Fonts line
  and the CSP's `fonts.googleapis.com` and `fonts.gstatic.com` sources.
- [ ] Revoke a single session ("sign out of other devices"). Freezing and
  deleting an account already end every session.
- [ ] Security review of the production profile before launch: headers,
  cookies, origins, secrets and exposed routes.
  - Done on `prod-prep`: the Content-Security-Policy is enforced (the build
    hashes the shell's inline scripts), and Tomcat trusts forwarded addresses
    only from Caddy's fixed address.
  - Still to test: a forged `X-Forwarded-For` doesn't change what the
    throttles see (Caddy ignores incoming forwarded headers by default, since
    no `trusted_proxies` is set).
  - Done: uploads are encrypted with age to a public key; the private key
    stays in the owner's password manager.
  - Done: the bucket is a plain S3 bucket (decided 2026-12-18, not a
    Lightsail bucket, whose keys can always delete), and the server's key can
    only upload. S3's lifecycle rule expires copies after 30 days. Setup
    files: `infra/backup/aws/`.
  - Optional: serve over IPv6 too (an IPv6 subnet on the edge network, with
    Caddy's IPv6 address trusted as well).

## MVP: UI cleanup

- [ ] Your UI list (to come).

## MVP: production setup

- [ ] The server (ADR 0008), with HTTPS on the project's domain and DNS on
  Cloudflare.
- [x] Google sign-in (built 2026-12-17 on `prod-prep`): PKCE code flow,
  accounts linked by Google id, `/welcome` sign-up with username and the
  18+/Terms checkbox, 30-day renewing player sessions (90-day cap), 12-hour
  admin sessions, admins by verified email (`PVPICKS_GOOGLE_ADMINS`, pinned to
  the first Google account), `__Host-` cookies, draft `/terms` and `/privacy`. Security review: no
  critical or high findings; the medium and low ones are fixed or listed here.
  Docs: Backend, "Google sign-in".
- [x] Remove LAN mode (done 2026-12-17 on `prod-prep`): the `lan` package and
  profile, sign-in codes, QR links, known devices, admin passwords, the
  sign-in throttle and lockouts, admin-created players, the LAN Compose stack
  and scripts, `docs/site/lan.md`, the `lan-party` skill. Dev keeps its
  stand-in sign-in. `infra/caddy/Caddyfile` and `client/Dockerfile` stay as
  the base for the production stack. A player's Google email shows in their (logged) admin audit only.
  Afterwards (2026-12-17): the `lan` DNS record is deleted, the certbot
  Cloudflare token revoked, and the local LAN secrets, certificate and
  Let's Encrypt folder removed.
- [x] Production stack (built 2026-12-17 on `prod-prep`, tested locally on
  `https://localhost`): `application-prod.yml` and `AppMode.PROD` with a
  startup check that refuses missing secrets, test overrides and dev
  features; Secure `__Host-` cookies outside dev; Caddy for `p2picks.com` with
  HSTS (`includeSubDomains`), an enforced CSP and the `www` redirect; forwarded
  headers trusted only from Caddy; log rotation, memory caps and a JVM cap;
  `pg_stat_statements`; nightly dumps with a restore check, uploaded to a
  bucket; separate non-superuser database roles for the app and the backup
  job; IPv4-only listening (no AAAA record). Security review: no critical or
  high findings; the rest are fixed or listed under security hardening.
  Runbook: docs, "Production".
- [ ] GitHub Actions: a test workflow on pushes and pull requests, and a
  release workflow on version tags (build for the server's CPU, push to
  GitHub's container registry, deploy). The web image needs
  `--build-context caddy=infra/caddy` (the Compose file passes it). Prune old images (private storage is
  limited on the free plan).
- [ ] Google sign-in follow-ups:
  - **You:** create the Google OAuth client in a Google Cloud project that
    can be transferred (not tied to a personal account). Set the consent
    screen's app name, the Terms and Privacy URLs, and the redirect URI
    `https://<domain>/api/auth/oauth2/callback/google`. Add a separate test
    client for `http://localhost:5173` to try it in dev.
  - **You and a lawyer:** review the Terms and Privacy drafts
    (`client/src/features/legal/`). Fill in governing law and the retention
    periods, then set `DRAFT` to false in `legal/operator.ts`.
  - Known limitation: signing in with Google doesn't end the browser's earlier
    session (the return from Google can't see the SameSite=Strict cookie). It
    still expires or ends at sign-out. Fix if it matters: revoke it from the
    welcome or home page's first request.
  - Before any email beyond account notices (for example re-engagement): an
    unsubscribe setting, and a Privacy Policy line about it.
- [ ] If production uses TLS to PostgreSQL, set it in the JDBC URL or Hikari's
  `data-source-properties`. The realtime listener copies those.
- [ ] Retry-key rotation and recovery. Today, replacing the key makes protected
  writes fail closed and invalidates chat cursors.
- [ ] Observability: metrics, logs and alarms on a hosted service. Watch:
  - realtime listener reconnects (`RealtimeListener`)
  - feed health and backoff (`GamePoller`, `StatsPoller`)
  - lock and resolution failures (`BetLockWorker`, `SportsResolutionWorker`)
  - connected sockets (`RealtimeSessions`)
  - limit rejections (`LoginThrottle`, `RateLimits`)

  Also show listener reconnects on the Perf tab.

## Traction (after the MVP)

- [ ] Usage metrics on a new admin tab: weekly active players, retention by
  sign-up week, tables and bets per week, modes played. Counted on the server
  from existing tables plus a daily rollup table. Design the rollup when the
  MVP schema settles.
- [ ] Onboarding and retention work, guided by the metrics.
- [ ] Ready for a new operator: the domain, Google OAuth client, BallDontLie
  key and AWS project held in accounts that can be transferred (a business
  account rather than a personal one; ask a lawyer about the entity and the
  points-only terms before any sale or paid feature).
- [ ] Optional: serve the static client from S3 and CloudFront (pennies;
  takes load off the server).

## Sports

- [ ] Make the sports plan a per-league setting that drives poll rates,
  endpoints and the modes offered (ADR 0005). This comes before decision 1.
- [ ] Pause each league's plan in its off-season. That saves about $90 a year on
  All-Star; the NFL ends in February.
- [ ] Event-driven sports resolution:
  1. `GameSync` and `StatsSync` emit per-game events.
  2. The instance holding the resolution lease resolves only that game's
     pending bets, from a `CommittedEvent` listener.
  3. The 30-second scan becomes a slow sweep, for time-driven cases and
     events missed during a reconnect.
- [ ] Live sports tickets poll `/bets/{id}/live` every 15 s (about 20 requests a
  minute per Home viewer). Refresh them on those per-game events instead.
- [ ] Historic backfill of past games, snapshots and player stats into the admin
  explorer, in the background and resumable. At All-Star rates a season takes
  about a day; with GOAT it takes minutes.

## Load and code

- [x] The two indexes (`settlement_lines_settle_idx`,
  `reports_open_target_idx`), in V1 with the Google sign-in wipe.
- [ ] Audience lookups run on every instance even when no member is connected
  there. This only matters with more than one instance.
- [ ] Default React Query `staleTime` (approved 2026-11-23). First give the
  queries without a realtime invalidation `staleTime: 0`.
- [x] AWS cost artifact (`3501b9a4-9c5c-4f5a-9099-10c555d6bab5`) rebuilt
  2026-12-17 for one Lightsail server: about $14/mo on AWS at 100 players,
  $35/mo with both BallDontLie All-Star plans and the domain.

## Housekeeping

- [ ] Leftovers from the LAN removal (2026-12-17), all minor:
  - `infra/compose/.env.auth` (local, git-ignored) still holds an unused
    `PVPICKS_CODE_SECRET` line. Delete the line; nothing reads it.
  - ADR 0003 still names "the sign-in throttle" as a `counters` user. It's a
    dated record, so leave it or add a one-line note.

- [ ] Dumps taken before the wipe:
  `recordings/lan/2026-12-17-lan-before-postgres-only.sql`,
  `recordings/dev/2026-12-17-dev-before-postgres-only.sql`.
