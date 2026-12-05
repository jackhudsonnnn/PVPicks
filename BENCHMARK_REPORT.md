# Benchmark report: code quality and security review

Branch `benchmark/code-review`, cut from `main` at `462986c`. Each finding has its own commit.

## Summary

| Category | Found | Fixed | Reported only |
|---|---|---|---|
| Vulnerabilities (`VULN`) | 11 | 10 | 1 |
| Duplicate code (`DEDUP`) | 2 | 2 | 0 |
| Missing documentation (`DOC-ADD`) | 1 | 1 | 0 |
| Unneeded documentation (`DOC-DEL`) | 2 | 2 | 0 |
| Doc/code mismatches (`MISMATCH`) | 8 | 8 (7 doc side, 1 code side) | 0 |
| Unused code (`DEAD`) | 2 | 2 | 0 |
| Performance and scale (`PERF`, owner's request) | 8 | 6 | 2 |

**Baseline, before any change (`462986c`):**

- Backend `./gradlew test -PdocsPrebuilt=true`: 443 tests, 2 skipped, 0 failed.
- Client `npm test`: 301 passed, 3 skipped. Lint: 0 errors, 4 `react-refresh` warnings. `tsc --noEmit` is clean.
- No test failed in my baseline runs. Later, `RealtimeConsumerTest.privateSettlementChangesReachOnlyTheTwoPartiesWithoutAmounts` failed once at random. It was already flaky before my changes; see "Existing test changed" below.

**After all changes:** the backend gives 470 tests (443, plus 29 new, minus the 2 tomato tests), 2 skipped, 0 failed. The client gives 311 passed (301, plus 18 new, minus the 7 tomato tests and the 1 test deleted with dead code in PERF-4) and 3 skipped. Client test runs made while the backend suite was also running, or with every CPU busy, had a few random timing failures in files this work didn't touch; those files pass alone, and the full suite passes with `--maxWorkers=3`. Lint has 0 errors and the same 4 warnings, and `tsc` is clean.

**The codebase was already in good shape.** It had been through two security audit passes (`audit.md`, 2026-12-02 and 2026-12-03) with every finding fixed or deliberately deferred. Comments avoid repeating numbers that could drift, and it has no TODOs, no commented-out code and no restating comments. The finding counts are low because few real issues remained, not because areas were skipped. I've reported nothing speculative to fill the table.

**Earlier audits.** `audit.md` (passes 1 and 2) was used as a work list. Every fixed item was re-checked against the code and its cited test:

- **Pass 1:** QW1 (route-pattern matching), QW2 (body filter; no `GET` handler reads a body), QW3/QW11 (`LoginThrottle*Test`), QW4 (`role = 'PLAYER'` in both lookups), QW5 (`admin_audit_log_action_check`), QW6 (Caddy headers), QW7, QW8 (`READ_BACKSTOP`), QW9 (`replaceState` before the request), QW10 (split secrets in the provisioning scripts), CR1 (`codeSignIn`), CR2 (`KnownDevicesTest`), CR3 (memory fallback) and CR5 (cleanup jobs).
- **Pass 2:** P2-QW1–4 and P2-CR1.
- **Open items:** CR4 and the CSP enforcement wait for production and are in `docs/site/roadmap.md`. The owner's decisions D1–D3 stand.
- **The file:** it was then deleted, as the owner asked, and the roadmap now refers to "the December 2026 security audits" instead (`dcb656c`).

The new vulnerabilities below (VULN-3 to VULN-5) were in areas the earlier audits didn't cover.

**Found but deliberately not changed:**

- **`VULN-2`:** the provisioning scripts pass the generated database password to `sed` as an argument. See its entry for why I left it.
- **`DebtCalculator.calculate()`** is called only from `DebtCalculatorTest`; production code uses `calculateExact`. Removing it would mean rewriting a passing test, which the rules forbid.
- **The 403 response** (`"The operation is not permitted."`) appears 6 times, 3 of them as private helpers. This is the same pattern as `DEDUP-1`, but at this size sharing it saves little.
- **The 401 the security filter writes** (`SessionSecurity`, lines 114–118) repeats the `ApiErrors.unauthorized()` text as raw JSON. It writes to a servlet response, not a `ResponseEntity`, so it can't call the helper. The helper's Javadoc points to it so the two stay in step.
- **The card-game "Players" row** (waiting phase) is nearly the same in both tickets, but each builds its player list with a different function (`holdemPlayers` and `playersOf`). Sharing it would couple the two games' models for 9 lines.
- **`AuditAction` and `ButtonProps`** are exported but used only inside their own files. `ButtonProps` follows the shadcn/ui convention. Both are harmless.
- **The 4 existing ESLint `react-refresh` warnings** are out of scope.
- **CR4** (which proxy the client address is trusted from) was deferred by the owner to the production setup, as `audit.md` records.

**Existing test changed (justified):**

- **`RealtimeConsumerTest`** checked that the amount `100` appears nowhere in the serialized invalidation, but that JSON includes an `eventId` derived from `UUID.randomUUID()`. A random UUID contains "100" in about 1 run in 140, and one run failed on `b102e86e-9100-…`. The test was wrong, not the code. The check now removes `eventId` before the substring test, and the amount still can't appear in any other field. I reran it three times, all green. Commit `a07a784`.

**Known limitations:**

- For the 40 files the earlier audits reviewed in depth, I verified each fix and its test rather than re-reading every line. My own attacker review covered the rest of the surface: everything a signed-out client can reach, read endpoints that take another person's id, the table write services, the WebSocket inbound path, `POST /perf`, the Caddy edge, the GitHub workflows and the scripts.
- I didn't run a load test. VULN-3 was confirmed with an integration test, and VULN-4 and VULN-5 from the code plus tests (VULN-5 also with a throwaway Caddy), not by flooding a live stack.
- **Race conditions.** I checked every limit enforced by counting rows, plus the points limit, for the lock it runs under (round 5). I didn't stress them with concurrent load against the live stack.
- **Dynamic testing.** I ran it against the dev stack (round 5), through the Vite proxy as the browser does, signed in as a demo player. It didn't cover the LAN stack behind Caddy; Caddy was tested separately for VULN-5. The dev database MCP server never connected, so I read the database with `psql` in the container.
- I didn't check the `Standings` change (`DEDUP-2`) in a browser. The rendered markup is the same before and after, and the new unit test pins it.
- I checked the documentation by machine for file, class and `Class.method` references, configuration keys and numeric limits. I did not read all 45 doc pages line by line.

## Feature removal: tomatoes

The owner asked for the tomato feature to be removed completely before the MVP. It was a member throwing an animated tomato at another member's seat on the felt. This is a deliberate change in behavior. It touched 33 files: 819 lines removed and 31 added.

**Removed:**

- **Backend:** the endpoints `GET` and `POST /tables/{id}/tomatoes` (`TomatoController` and `TomatoService`). Also the `tomato_throws` table and its indexes in `V1__baseline.sql`, the `TABLE_TOMATO_THROWN` outbox event, the `tomatoes.changed` invalidation and its route in `RealtimeConsumer`, the `RateLimits.EXEMPT` entry, and the step in account deletion that deleted a user's throws.
- **Contract:** both operations and the `TomatoThrow` schema in `openapi.yaml`, the "tomatoes" item in the account-deletion description, and `tomatoes.changed` in both places in `realtime.schema.json`.
- **Client:**
  - the `TomatoLayer` animation (`tomatoes.tsx`), `tomato-model.ts`, `listTomatoes` and `throwTomato`, and the barrel export;
  - in the profile, the Throw button and the `canThrow`/`onThrown` props, plus the `toast` and `BackendError` imports only the button used;
  - `canThrowAt` in `seating.ts`, and the `data-tomato-*` attributes on the felt that only the animation read;
  - `tomatoes.changed` in the realtime enum.
- **Easy to overlook:**
  - `TABLE_SPLIT` and the `useMediaQuery` call on the table page existed only to tell whether the felt was on screen for a throw. The CSS `split` breakpoint stays, because the layout uses it.
  - The Reactions permission's description no longer says "and throw tomatoes".
  - Comments in `details-parts.tsx` and `app.test.tsx` mentioned throwing.
  - `table-page.test.tsx` was left with an unused `act` import and a `feeds` map that only the tomato test read.
- **Docs:** `backend.md`, `frontend.md` (the Throw paragraph), `kafka-redis.md` (the cooldown), `realtime-contract.md`, `domain-rules.md` (account deletion and the test name) and `status.md`.

**Kept on purpose:** the `can_react` member permission. Chat reactions use it too.

**Tests.** I removed the 9 tests that covered only this feature, as the brief allows for removed behavior:

- `ReportsAndTomatoesIntegrationTest.tomatoesReachMembersRespectPermissionsBlocksAndCooldown`;
- `RealtimeConsumerTest.tomatoThrowsInvalidateTheTableViewNamingOnlyTheTable`;
- the 4 tests in `table-page.test.tsx` `describe("tomatoes")`;
- the 3 tests in `seating.test.ts` `describe("canThrowAt")`.

The reports test kept its file, renamed to `ReportsIntegrationTest`, and is unchanged apart from four imports that are now unused. A repo-wide `git grep -i tomato` now finds nothing outside this report.

**Checked afterwards:**

- **LAN database.** It was already empty (no tables; this morning's dump in `recordings/lan/` holds the last party), and I wiped it with `down -v`. I also deleted two orphan volumes, `compose_pgdata` and `compose_kafkadata`, after starting Postgres on a copy to read them: they held only old demo data (203 demo players, last active November 20) under a project name no longer used.
- **Dev database.** Wiped (`docker compose down -v`) and rebuilt. `V1` migrated cleanly, `tomato_throws` doesn't exist, and the demo world seeded.
- **Browser.** Headless Chrome at 1440×900 and 390×844, signed in as the demo `pro`. Another member's profile (opened from Peers) shows only Report, Block and Close. No Throw button, no 🍅 and no "tomato" text appears, and the console has no errors besides the expected signed-out `GET /api/me` 401.

**Not done:**

- **Old LAN dumps.** The ones in `recordings/lan/` still contain `tomato_throws` rows. They're historical snapshots, so I left them.

## Findings

### VULN-1: The admin password is visible in the process list while `lan-players.sh` signs in

- **Category:** Vulnerability (exposure of sensitive information through process arguments)
- **Location:** `scripts/lan-players.sh:40-41` (before the fix)
- **Description:** The script prompts for the admin password without echoing it. It then sends the login body to curl on stdin and unsets the variables, so its intent is clearly to keep the password private. But it built that body by passing the password to `python3` as `argv[2]`. While Python runs, any local user can read the plaintext password with `ps -ax -o args`. This is the LAN admin password, and the admin account reveals every player's sign-in code.
- **Evidence:** On a Mac with more than one user account, an attacker runs `while :; do ps -axo args | grep -F 'json.dumps({"username"'; done` while the host runs `scripts/lan-players.sh`. The loop prints `python3 -c ... admin <password>`.
- **Severity:** Low (it needs a local account on the host machine). CWE-214.
- **Confidence:** High
- **Action taken:** Fixed. The password now reaches Python on stdin through `printf`, a bash builtin that starts no process.
- **Verification:** `bash -n` passes. Under bash, the old and new commands produce byte-identical JSON for a password containing a quote, a backslash, spaces and non-ASCII characters.
- **Commit:** `39fc6da`

### VULN-2: The generated database password is passed to `sed` as an argument

- **Category:** Vulnerability (exposure of sensitive information through process arguments)
- **Location:** `scripts/provision-dev.sh:29-30`, `scripts/provision-lan.sh:37-38`
- **Description:** `--init` passes the freshly generated database password to `sed` on the command line, so `ps` shows it for a moment.
- **Evidence:** Read from the code. Compose then hands the same password to the containers as an environment variable (`docker-compose.*.yml`), where `docker inspect` shows it to anyone who can use Docker.
- **Severity:** Info. CWE-214.
- **Confidence:** High that the exposure exists. Low that it matters.
- **Action taken:** Reported only. It runs once per machine, the database listens on loopback, and the password is visible through Docker by design anyway. A fix would add no real protection.
- **Verification:** None needed.
- **Commit:** None

### VULN-3: Any player could fill the database and the log with page routes of unbounded length (`POST /perf`)

- **Category:** Vulnerability (uncontrolled resource consumption)
- **Location:** `backend/app/src/main/java/com/p2picks/app/admin/PerfController.java:34` (the `PAGE` pattern, before the fix); `PerfRecorder.java` (`write`, and the warning in `flushBefore`); `V1__baseline.sql` (`perf_minutes.route text`, no length check)
- **Description:** `page` and `lcp` samples are filed under a route the client sends. `PerfRoutes` keeps `api` samples to real routes, and its Javadoc says this "keeps client reports from inventing routes". But page routes were only checked against `^/([a-z0-9-]+|\$[a-zA-Z]+)?(/…){0,4}$`, which puts no limit on a segment's length.
  - **Stored:** any route up to PostgreSQL's index-row limit (about 2.7 KB) goes into `perf_minutes` and is kept for 7 days. With the 300-routes-per-minute cap, that's roughly 1 GB a day.
  - **Logged:** a longer route fails the unique index on insert, and the warning `Dropped perf bucket {}` writes the whole key, route included, to the log. One request body (128 KB) is enough.
- **Evidence:** a signed-in player sends `POST /perf` with `{"samples":[{"kind":"lcp","path":"/a/zzzz…(41+ chars)","ms":1}, …]}` 10 times a minute (the endpoint's limit), using a new route in each sample. The new test `perfDropsPageRoutesWithOversizedSegments` failed before the fix: `"LCP /a/zzzz…"` was stored and listed in the admin report.
- **Severity:** Medium. Any signed-in player can do it, and it grows disk and log usage steadily. CWE-400 / CWE-770.
- **Confidence:** High
- **Action taken:** Fixed. Each segment is now limited to 40 characters. The longest real segment is 11 (`preferences`), and ids arrive as `$id`. The API spec already says invalid samples are skipped.
- **Verification:** The new test passes, and so do all 6 tests in `AdminDashboardIntegrationTest`, including the existing `perfRecordsServerAndBrowserTimingsByRoute`. The full backend suite passes.
- **Commit:** `08887d5`

### VULN-4: One LAN guest could stop everyone else at the party signing in

- **Category:** Vulnerability (denial of service through a shared limit)
- **Location:** `backend/app/src/main/java/com/p2picks/app/security/AuthenticationController.java:120-122`, `LoginThrottle.java` (`attemptCode`), `common/RateLimits.java` (`BACKSTOP`, `READ_BACKSTOP`, and `subject()` for signed-out requests)
- **Description:** Behind Docker Desktop on the host Mac, every phone reaches the backend as `192.168.65.1`. That's documented in `application-lan.yml` and `kafka-redis.md`, and LAN parties run on that Mac. Every limit keyed by address was therefore shared by the whole party. Known devices are exempt (CR2), but a phone signing in for the first time could be blocked in two ways:
  1. **The shared wrong-code budget:** 100 wrong codes per 15 minutes per address. A guest sends 100 wrong codes, to any made-up names, and from then on every new sign-in at the party gets 429 "Too many wrong codes" for 15 minutes. Keeping it up costs one request every 9 seconds.
  2. **The signed-out request backstops:** 120 writes and 1,200 reads a minute per address. About 20 `GET /config` a second use up the read budget, after which `GET /auth/csrf`, which every sign-in needs first, returns 429 for everyone.
- **Evidence:** I traced it in the code: `AuthenticationController.code`, then `LoginThrottle.attemptCode(subject, address)`, which refuses when either counter is full. `RateLimits.Interceptor.subject()` uses `address:<remoteAddr>` for anyone signed out. The two new tests failed before the change, or wouldn't compile without it.
- **Severity:** Medium. A guest at the party could do it, and it affects everyone joining. CWE-400 / CWE-770.
- **Confidence:** High
- **Action taken:** Fixed, using the owner's chosen option ("exempt sign-in").
  - **Real players:** a code attempt for a real player counts only against that player's own budget (`LoginThrottle.attemptPlayerCode`). It still counts toward the address, but the address limit never refuses it. The address backstop keeps refusing made-up names, which keeps random-name floods from creating Redis keys.
  - **Sign-in calls:** signed-out `GET /auth/csrf`, `GET /config`, `POST /auth/login` and `POST /auth/code` skip the request backstops (`RateLimits.SIGN_IN`). The sign-in throttle limits them instead.
  - **Docs:** `lan.md`, `kafka-redis.md`, `api-notes.md` and the `application-lan.yml` comment are updated.
- **Trade-offs, stated for the owner:**
  - **Spraying gets cheaper:** someone guessing across real players now gets 10 tries per player per window instead of 100 in total. For a single player the odds are unchanged (about 0.03% a night). Spraying 20 players all night raises the chance of getting *someone's* code to about 0.7%, up from about 0.35%. It's also noisy: every player sprayed shows up in the admin's lockout list.
  - **A username oracle:** once the address backstop is spent, a made-up name gets 429 where a real name gets "doesn't match". At a party, everyone already sees the names.
  - **The lasting fix** is giving the backend each phone's real address, through Caddy on host networking or running Caddy natively. That belongs with CR4.
- **Verification:**
  - New `RateLimitsIntegrationTest.signingInNeverSpendsTheSharedAddressBackstops`: with backstop limits of 1, three rounds of every sign-in call pass while signed out, and a second signed-out `POST /auth/logout` is still refused.
  - New `LoginThrottleIntegrationTest.aSpentAddressNeverStopsARealPlayerSigningIn`.
  - All 45 rate-limit and security tests pass, including the existing ones, unchanged. The full backend suite passes.
- **Commit:** `a03f16a`

### VULN-5: The actuator was reachable from the party Wi-Fi, signed out and outside every rate limit

- **Category:** Vulnerability (unnecessary exposure; defence in depth)
- **Location:** `infra/caddy/Caddyfile:45` (`handle_path /api/*` proxied everything, `/api/actuator/health` included)
- **Description:** `GET /api/actuator/health` was open to anyone. Actuator endpoints sit outside the MVC rate-limit interceptor, and each call checks PostgreSQL and Redis, so it was a signed-out way to make the backend do database work at whatever rate a client could send. Only the containers' own health checks use it, and they call `127.0.0.1:8080` from inside.
- **Evidence:** I found every user of the endpoint (the Compose health checks only). `management.endpoints.web.exposure.include: health` shows it's exposed, and Caddy routed `/api/*` to the backend.
- **Severity:** Low. It shows no details (`show-details: never`), so this is only extra load. CWE-770.
- **Confidence:** High
- **Action taken:** Fixed. Caddy answers 404 for `/api/actuator*`.
- **Verification:** I ran the real Caddyfile in a throwaway `caddy:2.10.2-alpine` with `tls internal`:
  - `/api/actuator/health`, `/api/actuator`, `/api/%61ctuator/health` and `/api//actuator/health` all return 404;
  - `/api/users` and `/docs/` are still proxied (502 there, since no backend was running).
- **Commit:** `377e0a6`

### VULN-6: A rematch told anyone with a bet id whether the game was over

- **Category:** Vulnerability (information exposure across tables)
- **Location:** `backend/app/src/main/java/com/p2picks/app/bets/CardGameRematch.java` (`runItBack`)
- **Description:** The rematch loaded the source bet by id alone and checked its status before any membership check. Someone who isn't at the table got different answers: 409 "This game isn't over yet." or "The rematch has already started.", or 404 only for an unknown bet. So anyone holding a bet id could watch another table's game progress. Every other read answers 404 here.
- **Evidence:** In the new test, an outsider's call returned 409 where 404 was expected before the fix (`expected: 404 but was: 409`). Nothing was written either way: `propose` and `join` both check membership.
- **Severity:** Info/Low. Bet ids are random UUIDs that only reach a table's members, so an attacker needs a leaked id. CWE-203 (observable response discrepancy).
- **Confidence:** High
- **Action taken:** Fixed. The bet lookup now joins the caller's membership of the bet's non-archived table, so a non-member gets the same 404 as an unknown bet before any status is checked. The spec's description says so.
- **Verification:** `JackblackIntegrationTest.someoneNotAtTheTableLearnsNothingFromARematch` checks for 404 while the game runs, after it ends, and after it has been run back. The existing rematch tests still pass.
- **Commit:** `7356efc`

### VULN-7: One player could crowd every other timing out of the admin's Perf tab

- **Category:** Vulnerability (shared-budget exhaustion)
- **Location:** `backend/app/src/main/java/com/p2picks/app/admin/PerfRecorder.java`, `PerfController.report`
- **Description:** `PerfRecorder` kept at most 300 routes per minute per source, shared by every client. Browser `page` and `lcp` routes are free text (any path matching the pattern), so one signed-in player sending 100 made-up page routes per call could take the whole minute's budget. Real page, LCP and API timings from everyone else were then dropped, which blinds the admin during an incident.
- **Evidence:** In the old code, the budget key was `minute|CLIENT` for every client sample and the cap was 300. `POST /perf` allows 10 calls of 100 samples a minute, which is 1,000 routes.
- **Severity:** Low. It hides monitoring data, and nothing else is affected. CWE-770.
- **Confidence:** High
- **Action taken:** Fixed.
  - Page and LCP routes have their own budget of 60 a minute. The app has 10 routes, so honest reports use about 20 keys.
  - Each player can add at most 10 new page routes a minute. Routes already kept still count new timings.
  - API samples keep the 300 budget. They can only be the server's real routes, so junk can't reach them.
  - Clients can still report made-up timings for real routes. That's inherent to browser telemetry, and the admin docs say samples come from browsers.
- **Verification:** New `PerfRecorderTest`:
  - one player's 1,000 junk routes keep only 10;
  - a second player's routes and all 300 API routes are still kept;
  - 20 players together stop at 60.

  `AdminDashboardIntegrationTest` (the perf tests included) and `EndpointCoverageTest` pass.
- **Commit:** `7356efc`

### VULN-8: A move on a card game told anyone with a bet id that the game existed

- **Category:** Vulnerability (information exposure across tables)
- **Location:** `backend/app/src/main/java/com/p2picks/app/bets/CardGames.java` (`act`)
- **Description:** A Jackblack or Hold'em move from someone not playing returned 403 when the bet existed and 404 when it didn't. Anyone could therefore confirm another table's game id. This is the same class as VULN-6, through a different endpoint.
- **Evidence:** Found in the live pass. As `newbie` against `pro`'s table: `POST /bets/{hold'em id}/holdem/actions` returned 403, and the same call with a random UUID returned 404.
- **Severity:** Info/Low. Ids only reach a table's members. CWE-203.
- **Confidence:** High
- **Action taken:** Fixed. A non-player who is a current member of the game's table still gets 403 (they're watching). Anyone else gets the 404 an unknown bet gets.
- **Verification:**
  - `JackblackIntegrationTest.onlyTheTableLearnsAGameExistsFromAMove`: watcher 403, outsider 404, unknown id 404.
  - Live on the rebuilt stack: the outsider's Hold'em move now returns 404.
- **Commit:** `e4b64e9`

### VULN-9: A malformed `Origin` on the WebSocket handshake logged a full stack trace per request

- **Category:** Vulnerability (log flooding)
- **Location:** `backend/app/src/main/java/com/p2picks/app/security/OriginFilter.java`. Spring's `OriginHandshakeInterceptor` throws `InvalidUrlException: Bad authority`.
- **Description:** `OriginFilter` only checked writes, so a WebSocket handshake (a `GET`) reached Spring's handshake handler. A malformed `Origin` header made that handler throw, and each such request logged about 80 lines at ERROR level. Any signed-in player could send about 1,200 a minute (the read backstop), filling logs and burying real errors.
- **Evidence:** Found by accident in the live pass, when a shell quoting mistake sent `Origin: https://evil.example yes`. The backend log showed `HandshakeFailureException` / `InvalidUrlException: Bad authority` with full stack traces.
- **Severity:** Low. It needs a session, and it only affects log volume and the signal-to-noise of real errors. CWE-779 (logging of excessive data).
- **Confidence:** High
- **Action taken:** Fixed. `OriginFilter` treats a WebSocket upgrade like a write, so any `Origin` other than the allowed one, malformed or missing, gets the usual 403 JSON before Spring parses it. Plain reads are unaffected. Spring's own origin check stays behind it.
- **Verification:**
  - `LanSecurityTest.webSocketHandshakesNeedTheOriginToo`: allowed origin passes; foreign, malformed and missing origins get 403; a plain GET is unaffected.
  - `RealtimeIntegrationTest` (CSRF, origin, revocation over a real socket) still passes.
  - Live: the malformed handshake is refused, with 0 exception lines in the log afterwards.
- **Commit:** `98a2fe5`

### VULN-10: A refused realtime subscription put the client in a reconnect loop that locked the account out of every read

- **Category:** Vulnerability (resource exhaustion, self-amplifying)
- **Location:**
  - `backend/app/src/main/java/com/p2picks/app/delivery/SubscriptionGuard.java` (`SUBSCRIBE_LIMIT`, 120 a minute);
  - `client/src/lib/realtime-connection.ts` (reconnect backoff);
  - `client/src/app/app.tsx:259` (every connect refetches every view).
- **Description:** Three parts combined into the loop:
  - Each connect subscribes 3 personal feeds plus 2 per table, and accounts may sit at 100 tables. So 120 subscriptions a minute ran out after 3–4 reloads at 16 tables, and on the very first connect at 59 or more.
  - Over the limit, the server sent a STOMP `ERROR` (with Spring's generic "Failed to send message to ExecutorSubscribableChannel" text and no retry time) and closed the socket.
  - stomp.js resets its backoff on every CONNECTED, so the client reconnected about once a second, and each reconnect refetched every view, about 35 profiles among them. The account hit the 1,200-a-minute read backstop, and every screen showed "The backend returned an error (429)".

  Invite preferences default to friends `open`, so a friend who hosts tables can add someone directly. Thirty adds an hour got anyone to 59 tables in two hours, after which they could not load the app while the tables remained.
- **Evidence:**
  - The owner's dev session as `pro` (16 tables) showed 429s on every read. `perf_minutes` recorded 1,675 `GET /users/{userId}` in one minute (normally about 50 per page load) and about 33 runs each of `/me`, `/auth/csrf` and the other startup reads. `/config` was absent, which rules out page reloads.
  - Reproduced with Playwright: 4 reloads within 12 s, then an `ERROR` and a reconnect every 1.1 s. That was 1,284 requests in 20 s, 134 of them 429.
- **Severity:** Medium. It needs only a friend who hosts tables, or no attacker at all for a heavy account, and it denies the victim the whole app, not just realtime. CWE-770 (allocation without limits or throttling, here the reconnect) and CWE-400.
- **Confidence:** High
- **Action taken:** Fixed on both sides.
  - The limit is now 5 full connects at the table cap: 5 × (3 + 2 × 100 + 1) = 1,020 a minute, derived from `MembershipLimits.TABLES_PER_USER`.
  - A new `StompErrors` handler sends the guard's own reason in `ERROR`, never the CSRF token. Over the limit it says "Too many realtime subscriptions. Try again in N seconds." and adds `retry-after`.
  - The client waits for `retry-after`, and after repeated drops within 30 s of connecting it backs off 2, 4, 8… up to 30 s. A single drop still reconnects at once.
  - Docs updated: `kafka-redis.md`, `reference/realtime-contract.md`, `frontend.md`.
- **Verification:**
  - `SubscriptionLimitTest`: the limit fits five full connects; a refusal carries its message and `retry-after`; other refusals keep their reason and never echo the token.
  - `RealtimeIntegrationTest.aRefusedFrameSaysWhyInItsError`, over a real socket.
  - Client: `realtime-connection.test.ts` covers the backoff sequence, reset after a stable connection, and `retry-after`.
  - Live, rerunning the same 4-reload run as `pro`: 172 subscriptions, no `ERROR`, no 429, 375 requests.
- **Commit:** `2d42a52`

### VULN-11: One member's chat made every member of the table refetch, once per message

- **Category:** Vulnerability (asymmetric resource consumption, amplification). This is the main flaw behind the scalability review the owner asked for; the decision record is `docs/site/adr/0006-realtime-fan-out.md`.
- **Location:**
  - `backend/app/src/main/java/com/p2picks/app/delivery/RealtimeConsumer.java` (every event went straight to the gateway);
  - `RealtimeGateway.java` (`toTable` scanned every subscription on the instance for each event);
  - `client/src/features/tables/components/table-cards.tsx` and `features/chat/previews.ts` (two subscriptions per table on Home);
  - `features/bets/jackblack-game.ts` and `holdem-game.ts` (a table-feed subscription per ticket and a 4-second poll even with realtime up).
- **Description:** Realtime messages are invalidations: each one makes every viewer refetch over HTTP. Nothing bounded how many went out:
  - One message from one member reached every member of the table, each followed by a refetch. At the 500-member cap that's 500 HTTP reads per chat line. Sending 120 messages a minute (the write backstop) costs the sender 120 requests and the server 60,000.
  - Home subscribed to 2 feeds per table (203 subscriptions at the 100-table cap), so every bet or chat at any table refetched Home's lists. With the `my-bets` prefix, one bet event refetched three queries.
  - The gateway looked for the destination among all subscriptions on the instance, so delivery cost grew with everyone connected.
- **Evidence:**
  - `scripts/load/measure.mjs fanout 100` against the 500-member seeded table (`scripts/load/seed-cap.sql`): 20 chat messages in 0.4 s gave **2,000 invalidations to 100 watchers (20 each)**.
  - In the browser, `pro` idle on Home for 60 s: 220 events, 211 requests (72 `/me/bets`, fired three at a time).
- **Severity:** Medium. Any member can do it within every limit, honest busy tables do it by accident, and it scales with table size. CWE-405 (asymmetric resource consumption, amplification) and CWE-770.
- **Confidence:** High
- **Action taken:** Fixed.
  - **Server coalescing:** new `RealtimeCoalescer` sends the first invalidation per (table, feed) at once, folds the rest of a one-second window into one, and sends that when the window ends. Changes to different bets fold into `bets.changed`.
  - **Routing by membership:** `RealtimeGateway.toTable` looks up the table's members and their sessions instead of scanning every subscription. It mirrors bet and chat changes to each member's personal feed with `tableId`, so Home needs no table subscriptions.
  - **Client:** Home, the Tickets page and card-game tickets listen on the personal feed. Realtime refetches throttle per query to one a second, leading and trailing (`lib/invalidate-soon.ts`). De-duplication is per feed. Card games poll only while realtime is down (`bets/bet-feed.ts`).
  - **Abuse limit:** the subscription cap drops from 1,020 to 330 a minute, since Home no longer subscribes per table.
  - **Docs:** ADR 0006, the realtime contract, `kafka-redis.md`, `frontend.md`, `domain-rules.md`, `status.md`.
- **Verification:**
  - `RealtimeCoalescerTest` (5): a burst sends first and last; a quiet feed sends at once; windows per feed and table; different bets become `bets.changed`; a failed send still closes the window.
  - `RealtimeIntegrationTest.homeHearsItsTablesOnThePersonalFeedAndABurstArrivesAsOneOrTwo`, over real sockets: a member's personal feed gets `bet.changed` with `tableId`, valid against the schema; 20 chat events arrive as at most 2; an outsider gets nothing.
  - `SubscriptionLimitTest` updated for the new sizing. The test encoded the old client design (2 subscriptions per table), which no longer exists.
  - Client: `invalidate-soon.test.ts` (3), `bet-feed.test.ts` (2), and a per-feed de-duplication case in `realtime-connection.test.ts`.
  - **Measured after:** the same fan-out run gives **200 invalidations (2 per watcher)**, with 1 subscription per watcher instead of 2. Home as `pro` sends 3 subscriptions instead of 35, and every table event arrives on `/user/queue/me`. Home and Tickets checked in the browser at 1440 and 390 px, with no console errors.
- **Commit:** `a57c614`

### DEDUP-1: The same 401 response is written out about 80 times across 42 controllers

- **Category:** Duplicate code
- **Location:** 42 files under `backend/app/src/main/java/com/p2picks/app/`, for example `bets/BetReadController.java:324-326`, `bets/BetMutationController.java:346-348`, `tables/TableReadController.java:190-192`, `settlement/PointsSettlementController.java:56-58`, `settlement/SettlementReceiptController.java:57-59`, `settlement/SettlementGroupController.java:197-199` and `bets/TableBalanceController.java:246-248`. Helper added at `common/ApiErrors.java:16-19`.
- **Description:** Every controller spelled out `error(401, "unauthorized", "Authentication required or credentials invalid.")`, and seven of them wrapped it in their own private `unauthorized()` helper. The client relies on this response (`useExpireOnUnauthorized`), so a change to its wording or code had to be made in about 80 places.
- **Evidence:** `grep -rc` found the literal in 42 files, and `grep` found seven identical private helpers.
- **Severity:** Low
- **Confidence:** High
- **Action taken:** Fixed. Added `ApiErrors.unauthorized()`, replaced every use with a static import, deleted the private copies and dropped the `error` imports that became unused. The response is byte-for-byte the same.
- **Verification:** `:app:compileJava` passes. The full backend suite gives 443 tests, 2 skipped, 0 failed, the same as the baseline. The integration tests assert the 401 code on many endpoints.
- **Commit:** `380a97a`

### DEDUP-2: Both card-game tickets carried the same Standings row

- **Category:** Duplicate code
- **Location:** `client/src/features/bets/components/holdem-ticket.tsx:169-185` and `jackblack-ticket.tsx:175-191` (before the fix). Now `card-ticket-shell.tsx`, `Standings`.
- **Description:** The final-standings row was copied line for line into both games: totals sorted best first, "Even" for zero, signed points, a win or loss tone and a highlight for the viewer. The shared shell already holds the frame both tickets use (`FeltRow`, `Tile`, `People`), and its doc comment describes the standings as part of that frame. If only one copy were changed, the two games would show final results differently.
- **Evidence:** The two blocks were identical apart from their surrounding phase checks.
- **Severity:** Low
- **Confidence:** High
- **Action taken:** Fixed. Added `Standings` to the card-ticket shell, and both tickets now call it. The markup is unchanged. The results row stayed separate in each game, because its content really does differ.
- **Verification:** Added `card-ticket-shell.test.tsx`, which checks the order, "Even" for zero, signed points and "You" for the viewer. The bets tests give 90 passed and 2 skipped. ESLint and `tsc` are clean.
- **Commit:** `ac9bd94`

### MISMATCH-1: The rate-limit table in the docs leaves out six limits the code enforces

- **Category:** Doc/code mismatch (the docs were wrong)
- **Location:** `docs/site/kafka-redis.md:202-220`, against `backend/app/src/main/java/com/p2picks/app/common/RateLimits.java:43-51`
- **Description:** `.claude/rules/backend.md` names this table as the source for limit numbers. It was missing GIF favorites (60 a minute), Jackblack seats (30) and moves (60), Hold'em seats (30) and moves (120), and card-game rematches (10). Anyone tuning or debugging a 429 on a card game would find no documented limit.
- **Evidence:** I compared every `new Rule(...)` in `RateLimits.RULES` with the table rows. Every number that was listed matched.
- **Severity:** Low
- **Confidence:** High. The code is the deliberate, tested behavior (`RateLimitsIntegrationTest`).
- **Action taken:** Fixed on the docs side by adding the six rows.
- **Verification:** Docs only. Each number was checked against `RateLimits.java`.
- **Commit:** `6151aff`

### MISMATCH-2: Two docs pages point to `AGENTS.md`, which no longer exists

- **Category:** Doc/code mismatch (the docs were wrong)
- **Location:** `docs/site/backend.md:196` and `docs/site/getting-started.md:25-27`
- **Description:** `AGENTS.md` was removed in `3737da4` ("contains outdated project guidance"), and `CLAUDE.md` and `.claude/` replace it. Both pages still sent readers to the deleted file. The getting-started page also claimed that README and `AGENTS.md` were the only Markdown files outside the docs site.
- **Evidence:** `git ls-files` doesn't include `AGENTS.md`, and `git log` shows when it was removed. Every file path referenced in the docs was checked against the tree, and these were the only misses.
- **Severity:** Low
- **Confidence:** High
- **Action taken:** Fixed on the docs side. The pages now point to `CLAUDE.md` and `.claude/`.
- **Verification:** Docs only.
- **Commit:** `7d830fd`

### MISMATCH-3: The test guide names a test class that was deleted

- **Category:** Doc/code mismatch (the docs were wrong)
- **Location:** `docs/site/reference/test-guide.md:91-92`
- **Description:** The guide says `settlement.SettlementGroupControllerTest` covers the pending-review list. That class was deleted in `d0c3857`. The behavior is now covered by `settlement.SettleIntegrationTest`, in `aChangedBalanceMustBeReviewedBeforeSettlingAndReviewsArePrivate` and `groupsListPeopleYouAreSquareWithLastAndHistoryPages`, among other tests.
- **Evidence:** Every class name in backticks in the docs was checked against the source tree. This was the only one that isn't a library class.
- **Severity:** Info
- **Confidence:** High
- **Action taken:** Fixed on the docs side. The guide now names the current test and what it covers.
- **Verification:** Docs only. The test names were read from the file.
- **Commit:** `96175d3`

### MISMATCH-4: The lifecycle rule contradicted the same page's read rules and the code

- **Category:** Doc/code mismatch (the docs were wrong)
- **Location:** `docs/site/reference/domain-rules.md:10` (the Lifecycle row), against the same page's line 293 and `backend/app/src/main/java/com/p2picks/app/bets/BetReadController.java:238-242`
- **Description:** The Lifecycle row said other participants aren't visible until lock and that host overrides were "(planned)". Both were stale:
  - **Who's in:** `participantIds` has been public in every status since the owner's 2026-11-24 decision. The code comment and the page's own "Reads and recovery" rule both say so.
  - **Host overrides:** they're built (`HostOverrideService`, `POST /bets/{betId}/override`).
  - **Why it matters:** this is the page the project rules name as the source of truth for modes, so a reader could "fix" the code back to the old rule.
- **Evidence:** `BetReadController` returns `participantIds` with no status check, and `BetMutationController.java:251` maps the override. I checked the other "planned" markers in the docs against the code (for example, no scheduler lock exists), and they're accurate.
- **Severity:** Low
- **Confidence:** High. The code carries the dated owner decision.
- **Action taken:** Fixed on the docs side: "who's in is public from the start … never anyone else's pick", and "(planned)" is removed.
- **Verification:** Docs only.
- **Commit:** `20aa95a`

### MISMATCH-5: The API spec's header said most operations were unimplemented

- **Category:** Doc/code mismatch (the docs were wrong)
- **Location:** `backend/api/openapi.yaml:5-17` (`info.description`)
- **Description:** The header listed a subset of features ("Dev implements authentication, … receipt, group and balance-change-review reads and actions") and said "Other operations remain unimplemented". It also said "In dev, browser requests are same-origin", as if that applied to dev alone. Card games, sports, admin, moderation, social writes and more are all served, on LAN too. Anyone reading the contract would think most of it was aspirational.
- **Evidence:** `EndpointCoverageTest.everyEndpointIsInTheContractAndEveryOperationIsServed` checks both directions. Every served endpoint is in the spec, and exactly three spec operations aren't served (`PLANNED`): Quick Pick subscribe and unsubscribe, and `POST /bets/{betId}/wash`.
- **Severity:** Low
- **Confidence:** High
- **Action taken:** Fixed on the docs side. The header says every served endpoint is described here, names the three planned operations, and says requests are same-origin in dev and on LAN.
- **Verification:** The YAML parses. The backend suite (which loads the spec) passes.
- **Commit:** `e77c158`

### MISMATCH-6: The API spec still said built features were "not implemented"

- **Category:** Doc/code mismatch (the docs were wrong)
- **Location:** `backend/api/openapi.yaml` (the table settings update, member removal and block descriptions)
- **Description:** Three descriptions claimed things were missing that exist:
  - "Proposal and Quick Pick services are not implemented yet": proposals are built (`BetProposalWriter`); only Quick Pick fan-out isn't.
  - Member removal: "delivery is not implemented". `RealtimeConsumer` delivers `TABLE_MEMBER_REMOVED`.
  - Blocks: "future invitation services must also enforce the block. Chat filtering is not implemented." `InvitationResponseService` and `TableCreationService` enforce blocks, and `ChatVisibility.VISIBLE` hides a blocked player's messages from the blocker.
- **Evidence:** Each class was read at the line that does it. A fourth claim ("personal settlement-history actions are not implemented") was left alone, because it's too vague to check.
- **Severity:** Low
- **Confidence:** High
- **Action taken:** Fixed on the docs side.
- **Verification:** The YAML parses. `EndpointCoverageTest` passes.
- **Commit:** `c026956`

### MISMATCH-7: The frontend guide's list of feature folders left one out

- **Category:** Doc/code mismatch (the docs were wrong)
- **Location:** `docs/site/frontend.md:371-382`
- **Description:** The guide says "one folder per product area" and lists them. `client/src/features/devdata` (the Dev page) was missing.
- **Evidence:** I compared `ls client/src/features` with the list. Every other folder is listed, and every listed folder exists.
- **Severity:** Info
- **Confidence:** High
- **Action taken:** Fixed on the docs side by adding the folder to the list.
- **Verification:** Docs only.
- **Commit:** `d81a618`

### MISMATCH-8: Framework request errors reached signed-in players as 401 "Authentication required"

- **Category:** Doc/code mismatch, code side wrong (a bug)
- **Location:** `backend/app/src/main/java/com/p2picks/app/security/SessionSecurity.java` (authorization rules), plus the missing handler `common/FrameworkErrors.java`
- **Description:** The spec documents 400 `BadRequest` and 404 `NotFound` with the `{code, message}` body. Instead, every error Spring raises itself went to the servlet's `/error` dispatch:
  - malformed JSON;
  - an id that isn't a UUID;
  - a missing required query parameter;
  - an unknown path (including the three planned endpoints);
  - the wrong method.

  The session filter doesn't run again on that dispatch, so `anyRequest()` saw an anonymous request and answered **401 "Authentication required or credentials invalid."** Unhandled server exceptions took the same path, so a real 500 also surfaced as 401.

  The client treats any 401 as an expired session (`useExpireOnUnauthorized`), so such a request dropped the player to "Your session expired. Please sign in again." The admin's Perf tab also counted these as 401s instead of 4xx/5xx, hiding server errors.
- **Evidence:** Found in the live pass. Signed in as `newbie` on the dev stack:
  - `GET /tables/{id}/members` without `q` returned 401;
  - `GET /bets/not-a-uuid` returned 401;
  - `PUT /me/debt-cap` with `{not json` returned 401;
  - `GET /no-such-endpoint` returned 401;
  - `DELETE /me` returned 401;
  - `GET /me` was still 200 afterwards.

  The existing MockMvc tests couldn't catch it, because MockMvc never runs the error dispatch.
- **Severity:** Medium as a bug: it signs players out of the app, and it hides 5xx errors from monitoring. As security, it's monitoring-related only. CWE-755.
- **Confidence:** High
- **Action taken:** Fixed in code, because the spec and the client both describe the intended behavior.
  - `FrameworkErrors` (a `ResponseEntityExceptionHandler`) answers Spring MVC's standard exceptions inside the request, with their real status and the spec's body (`bad_request`, `not_found`, `method_not_allowed`, …), keeping headers such as `Allow`.
  - Security now permits the `ERROR` dispatcher type, so anything left keeps its real status. A request to `/error` itself is still a normal request and still needs a session.
- **Verification:**
  - `FrameworkErrorsIntegrationTest` runs over the real server: four error statuses with the `Error` schema, `Allow: GET` on the 405, and the player still signed in. Signed-out requests still get 401, `/error` included.
  - Without the fix, the signed-in test fails with the 401 body.
  - Live: 400/400/400/404/405 with the API body, and the planned `wash` endpoint now returns 404.
- **Commit:** `372ad52`

### DOC-ADD-1: `IdempotencyGuard` had no documentation

- **Category:** Missing documentation
- **Location:** `backend/app/src/main/java/com/p2picks/app/common/IdempotencyGuard.java`
- **Description:** This is the public API every mutation service calls inside its transaction (about 40 callers), and it had no comments at all. The contract isn't obvious from the code:
  - what NEW, REPLAY and CONFLICT ask of the caller;
  - when to call `discardNewClaim` (a refusal that still commits other changes);
  - what `operation` and `canonicalRequest` must contain for a retry to count as the same request;
  - that a verifier row refuses *every* write if `PVPICKS_IDEMPOTENCY_SECRET` changes.
- **Evidence:** The class, `validKey` and `claim` had no Javadoc. I read the `discardNewClaim` callers (`TableCreationService`, `BetProposalWriter`, `InvitationResponseService`) to describe its use accurately.
- **Severity:** Low
- **Confidence:** High
- **Action taken:** Added Javadoc to the class, `validKey` and `claim`. No code changed.
- **Verification:** `:app:compileJava` passes.
- **Commit:** `4ba90ac`

### DOC-DEL-1: Twenty "Dev implementation" markers in the API spec

- **Category:** Unneeded documentation (obsolete and misleading)
- **Location:** `backend/api/openapi.yaml`, 20 operation descriptions (for example `updateProfile`, `proposeBet`, `putMyPick`, `clearMyPick`, `overrideSportsBet`, the Quick Pick and receipt operations, `GET /ticker`)
- **Description:** The marker dates from when the spec separated built operations from planned ones. Every one of these operations is now served in dev and on LAN, so the marker only suggested they were dev-only. Two bare `description: Dev implementation.` lines said nothing else. Three markers also carried a scope that had gone stale:
  - `proposeBet` "for U2Pick and every sports mode except choose_their_fate" left out Jackblack and Hold'em, which go through the same endpoint (`BetMutationController:61-75`);
  - `overrideSportsBet` "for the score modes" is wrong, because `HostOverrideService:68` accepts every sports mode.
- **Evidence:** `EndpointCoverageTest` (as in MISMATCH-5). The scopes were checked against `BetMutationController`, `ModeController`, `SportsProposalService.MODES` and `HostOverrideService`.
- **Severity:** Info
- **Confidence:** High
- **Action taken:** Removed the markers. The three scoped ones now state the true scope.
- **Verification:** The YAML parses, and the backend suite passes.
- **Commit:** `5a2277e`

### DOC-DEL-2: References to the removed prototype client

- **Category:** Unneeded documentation (obsolete)
- **Location:** `backend/api/openapi.yaml` (`sendChatMessage`), `backend/app/src/main/java/com/p2picks/app/bets/PayoutCalculator.java:114`
- **Description:** The prototype client was removed; `docs/site/frontend.md` points to the `prototype-ui` tag. Three places still relied on it:
  - the chat spec said text is trimmed "as in the prototype" and GIF ids are restricted to "the current prototype catalog";
  - it also opened with "Dev requires", although the rule holds in every mode;
  - the payout shuffle's comment said it "matches the prototype". That no longer explains why it must not change.
- **Evidence:** `PostgresText.trim` uses JavaScript whitespace rules. `ChatSendController` checks GIF ids against `GifCatalog`, which `GET /gifs` serves. `BetResolutionWriter.apply` re-runs `PayoutCalculator.settle` on a correction, so the seeded order has to stay the same.
- **Severity:** Info
- **Confidence:** High
- **Action taken:** Fixed. The spec states the actual trimming and catalog rules. The comment now gives the real reason: a corrected result recomputes the payout, and the leftover cents must go to the same winners.
- **Verification:** The YAML parses, and the backend suite passes.
- **Commit:** `e409d48`

### DEAD-1: `DebtCalculator.requireNonnegative` is never called

- **Category:** Unused code
- **Location:** `backend/app/src/main/java/com/p2picks/app/settlement/DebtCalculator.java:79-84` (before the fix)
- **Description:** This private helper was left over from an earlier version of the calculator.
- **Evidence:** It's `private static`, so reflection is the only way anything outside the class could reach it, and nothing uses reflection on it. Its name appears exactly once in `backend/app/src` and `backend/shared`, at its own declaration. A script listed every method name declared once in `main` and counted its uses, and this was the only real result; the others were SQL functions and framework callbacks.
- **Severity:** Info
- **Confidence:** High
- **Action taken:** Fixed (deleted).
- **Verification:** Compiles, and the full backend suite passes (443 tests, 2 skipped, 0 failed).
- **Commit:** `2ff508b`

### DEAD-2: A stray VitePress cache and a `.DS_Store` were committed

- **Category:** Unused code (unused files)
- **Location:** `docs/.vitepress/cache/deps/` (12 files, 2.6 MB, added in `c3460d1`) and `/.DS_Store` (added in `6557eb7`)
- **Description:** VitePress's root is `docs/site` (`docs/package.json` scripts, `docs/scripts/build.mjs`, `backend/Dockerfile`). Its cache there is already git-ignored. This cache came from a run with `docs/` as the root, which nothing uses. `.DS_Store` is macOS folder metadata.
- **Evidence:** Nothing in the repository refers to `docs/.vitepress`. The docs build and dev scripts only use `site`, and VitePress regenerates its dependency cache on demand.
- **Severity:** Info
- **Confidence:** High
- **Action taken:** Fixed. Both paths are removed from the repository, and ignore rules (`docs/.gitignore`, root `.gitignore`) stop them coming back. The local `.DS_Store` is kept but untracked.
- **Verification:** `git ls-files docs/.vitepress` is empty, and the docs dev and build scripts don't reference that path.
- **Commit:** `b937f3c`

## Performance and scale (owner's request, 2026-12-05)

The owner asked for a scalability pass with the trade-offs written down. These findings fall outside the benchmark's six categories, so they have their own IDs. The realtime amplification is VULN-11 above. Targets, agreed with the owner: stay fast at the caps (100 tables per person, 500 members per table) with a few thousand people connected on 2–3 instances. Method and numbers: `docs/site/performance.md`.

### PERF-1: Bet lists across tables read every bet the tables ever had

- **Location:** `backend/app/src/main/java/com/p2picks/app/bets/BetReadController.java` (`read`, `withCapabilities`); `V1__baseline.sql` (bet indexes).
- **Description:** `GET /me/bets` (Home's Tickets column, in-play highlight, the Tickets page) joined all of the viewer's tables to all of their bets, sorted, then took a page. Its cost grew with every table's whole history, and realtime refetches it on every bet change. Also:
  - each page loaded every member of every table on it (up to 30 × 500 rows) for two flags;
  - the status filter `(? IS NULL OR status = ?)` defeats the index once Postgres caches a generic plan for pgJDBC's server-prepared statement;
  - the sports and U2Pick-expiry workers filtered `status = 'PENDING'` with no index for it.
- **Evidence:** on the seeded cap data (100 tables, 30,335 bets), `EXPLAIN ANALYZE`:
  - the Settled page seq-scanned 30,335 bets for 31 rows (27.8 ms, 1,781 buffers);
  - with `plan_cache_mode = force_generic_plan`, the Active page took 57 ms (5 ms with a custom plan).
- **Action taken:** Fixed (ADR 0007, with the alternatives weighed).
  - The read walks the viewer's tables and takes at most one page per table from `(table_id, [status,] created_at DESC, id DESC)`, then merges. It returns the same rows: the global top N can't hold more than N from one table.
  - The status condition is in the SQL only when asked for.
  - Member lists load only for tables whose page holds a Pending bet under "anyone not in the pot"; otherwise only the viewer's own membership row is read.
  - New partial index `bets_pending_idx`. `bets_table_created_idx` gained `id DESC`; `bets_table_status_idx` became `bets_table_status_created_idx`.
  - V1 was edited in place and dev was wiped (schema-change skill). **LAN needs a wipe before its next start**, or Flyway refuses the changed V1. Dump it first if the party data is worth keeping.
- **Verification:**
  - The full backend suite, including every bet read, Tickets and paging test, passes unchanged against a fresh V1.
  - Query: Settled 27.8 → 3.2 ms (309 buffers); generic-plan Active 57 → 11.5 ms.
  - HTTP p50/p95 at the cap: Active 12.3/45.2 → 7.5/10.3 ms, Pending 17.0/57.4 → 8.0/10.6, Settled 35.3/50.2 → 10.1/16.8.
- **Commit:** `08a349e`

### PERF-2: No way to measure at the limits

- **Location:** `scripts/load/` (new), `docs/site/performance.md` (new).
- **Description:** Nothing seeded data at the caps or measured fan-out, so the flaws above only showed up as an owner's 429s (VULN-10).
- **Action taken:** Added `scripts/load/seed-cap.sql` (idempotent, dev only) and `scripts/load/measure.mjs` (no dependencies: Node's `fetch` and `WebSocket`; read p50/p95 and fan-out counts). `performance.md` documents how to run them, the before and after numbers, and the work still open.
- **Commit:** `0adb5b2`

### PERF-3: Refetches after a realtime nudge re-sent bodies that hadn't changed

- **Location:** `backend/app/src/main/java/com/p2picks/app/common/ConditionalReads.java` (new); `client/src/lib/api-client.ts` (`request`, `forgetReads`); `client/src/app.tsx`.
- **Description:** Most refetches realtime sets off return exactly what the viewer already has: a reaction doesn't move a table's chat preview, and a bet at another table doesn't change your first page of tickets. Each one still sent, parsed and re-rendered the whole body. Every private read is `no-store`, so the browser's own revalidation never applied.
- **Evidence:** in the browser, `pro` idle on Home: most `/me/bets` and `/me/chat/latest` refetches returned byte-identical bodies.
- **Action taken:** Fixed (ADR 0007, "Revalidation", options F/G/H weighed). The owner said not to defer it.
  - `ConditionalReads` tags every successful JSON `GET` with an `ETag` that is the SHA-256 of the body. A matching `If-None-Match` gets `304` with no body. Responses stay `no-store`.
  - `request()` remembers the last body and tag of up to 300 recent GETs (512 KB per body at most), in memory only, sends `If-None-Match` and reuses the body on a 304. Sign-out and sign-in clear it.
  - A bet change no longer refetches the "you have tickets" check once it has found one.
  - Because the tag is the body's own hash, a 304 can't be stale and reveals nothing to someone who doesn't already hold those bytes.
- **Verification:** `ConditionalReadsIntegrationTest` (3: 304 with no body and still `no-store`; a changed tag gets a full 200; refusals carry no tag); `api-client.test.ts` (4); `has-tickets.test.ts`. Measured, `pro` idle on Home for 90 s: 50 of 93 `/me/bets`, 31 of 39 `/me/chat/latest` and 11 of 15 Jackblack reads were 304s.
- **Commit:** `59ba289`

### PERF-4: A table's live list had no upper bound

- **Location:** `backend/app/src/main/java/com/p2picks/app/bets/BetReadController.java` (live condition); `TableBalanceController.java` (new count endpoint); `client/src/features/tables/components/host-settle.tsx`; `V1__baseline.sql`.
- **Description:** `GET /tables/{id}/bets` returned every resolved bet whose points weren't settled, as well as the open ones. At a table that never settles, that list grows forever, against the rule that every list that can grow is bounded on the server. The Host panel counted those bets in the browser from the same list, so the list couldn't simply be cut.
- **Action taken:** Fixed (a redesign, as the owner allowed).
  - The live list carries Active and Pending bets plus the newest 30 resolved bets awaiting points (`LIVE_RESOLVED`); older ones load when opened, like any older bet.
  - New `GET /tables/{tableId}/points-settlement` returns `{waitingBets}`, the full count, from a new partial index `bets_awaiting_points_idx`. The Host panel reads it under the table's bets key, so every bet change refreshes it.
  - The client's own count, `awaitingPointsSettlement` (`features/bets/bet-results.ts`), became unused and was deleted with its test. Its rule (resolved, not 4fun, points not settled; washed and open bets don't count) is now the server's, and the new server test checks every one of those cases. This also follows "the server owns every rule".
  - OpenAPI, `domain-rules.md`, `frontend.md`, `performance.md` and ADR 0007 updated.
- **Verification:** `MyBetsAndBalancesIntegrationTest.theLiveListCarriesTheNewestWaitingResultsAndTheCountCoversAll` (35 waiting results plus a 4fun, a washed, a points-settled, an Active and a Pending bet: the list holds the open ones plus the newest 30, the count is 35, a foreign table gets 404, signed out gets 401). In the browser as `pro` (host of Office Pool) at 1440 and 390 px: "3 resolved bets are waiting" matches the database; after Settle table points the line reads "No resolved bets are waiting." and the button turns off.
- **Commit:** `a73ff34` (docs `f5a8120`)

### PERF-5: Home loaded each person's profile with its own request

- **Location:** `backend/app/src/main/java/com/p2picks/app/users/UserLookupController.java`; `common/RateLimits.java`; `client/src/features/people/api.ts`.
- **Description:** Every avatar and name needs the person's profile, and each was a separate `GET /users/{id}`: about 50 requests on Home's first load, each spending the read backstop.
- **Action taken:** Fixed.
  - New `GET /profiles?ids=` resolves up to 50 people in one query with the same visibility rule as `GET /users/{id}`; both now share that query (`lookup`). It leaves out the people a single lookup would 404. Rate limit: 120 a minute.
  - `getProfile` collects the lookups made in the same tick and sends them as one batch (a lone lookup still uses `/users/{id}`). A missing person rejects with 404; a refused batch rejects every waiter.
- **Verification:** `UserIntegrationTest.userLookupRespectsBlocksAndHistoricalConnections` gained assertions: the batch returns exactly the people the single lookups showed (blocked and unrelated people left out, deleted ones as `Deleted user`), a bad id or 51 ids is 400, and signed out is 401. Client: two new cases in `people/api.test.ts`. In the browser, Home as `pro`: 43 profiles in 4 requests (3 batches and one single).
- **Security:** the batch reveals nothing a single lookup wouldn't. The project's `security-auditor` reviewer found one cost problem I had introduced. For a deleted player, the last visibility check scanned the chat of every table the viewer can reach. A single lookup was capped by the 1,200-a-minute read backstop, but batches of 50 at 120 a minute raised that to 6,000 scans a minute. I fixed it in the same change. The check now starts from the person: their bet messages (`chat_messages_author_idx`), system messages that name them (new `chat_messages_system_subject_idx`), and settlements they hosted (new `settlements_host_idx`) or have a line in. Only then does it keep rows at the viewer's tables. With 100,000 messages at the cap viewer's 100 tables, the worst case (a deleted id that matches nothing) went from 10.8 ms, a full chat scan, to 0.9 ms. Its cost now follows that person's own history, not the viewer's tables. The rule is unchanged: `userLookupRespectsBlocksAndHistoricalConnections` gained a deleted player visible only through a system message and one visible only as a settlement host, and the second goes to 404 once that archive expires.
- **Commit:** `d76b4d9` (docs `f5a8120`)

### PERF-6: Every instance would run the sports polls and sweeps

- **Location:** `backend/app/src/main/java/com/p2picks/app/common/JobLeases.java` (new); `sports/SportsConfiguration.java`; `bets/BetLockScheduling.java`; `V1__baseline.sql` (`job_leases`).
- **Description:** Each instance runs every `@Scheduled` job. Row locks keep the effects correct, but a second instance would double calls to the sports provider (a 5-a-minute plan, per account) and repeat the sports-resolution and U2Pick-expiry scans. The pollers also keep state between runs in memory (round-robin of games, the pause after a 429, backoff).
- **Action taken:** Fixed. The scores poll, stats poll, sports resolution and U2Pick expiry run under a lease: a row in `job_leases`, taken with one `INSERT … ON CONFLICT DO UPDATE … WHERE` until `now() + interval`. Only the instance that gets it runs the job. The lease is sticky: the holder renews it, and another instance takes over only after the holder missed a whole interval, so the pollers' memory stays on one instance. Times come from PostgreSQL. I chose PostgreSQL over the Redis lease `kafka-redis.md` had planned: it is already required, has one clock, and Redis stays a disposable cache; the sticky lease removes the need to move poller state into Redis. The relay, lock and card-game workers already share work row by row and stay everywhere. Docs: `kafka-redis.md` item 3 (now Built), `performance.md` ("Background jobs"), `architecture.md`, roadmap.
- **Verification:** `JobLeasesIntegrationTest` (4): one run per interval; the holder renews ahead of others; another instance takes over after a missed interval; jobs have their own leases.
- **Commit:** `be3de5c` (docs `f5a8120`)

### Found and reported only

Each is in `docs/site/performance.md` ("Not done yet") and `status.md`:

- **`pg_stat_statements` is off.** Turn it on in production so slow queries show up by shape.
- **Audience lookups on every instance.** Each instance looks up a table's members for every realtime event, even with none of them connected to it (ADR 0006). It is one indexed query per event per instance, which is fine at 2–3 instances; a shared presence map would remove it.

**Existing tests changed in this part (justified):**

- **`BetLockSchedulingTest`:** registers a mock `JobLeases`, because `BetLockScheduling` gained that constructor dependency. A wiring change only; no assertion changed.
- **`betting.test.tsx`:** mocks `getPointsSettlement` (default 0 waiting; 1 in "lets a host settle the table's resolved points"). The count now comes from the server instead of the bet list, so the test supplies it the new way. The assertions are unchanged.
- **`UserIntegrationTest`:** assertions added to an existing test for the batch endpoint; none changed.
- **`bet-results.test.ts`:** deleted with the code it tested (PERF-4).

## Checked and found sound

These are listed so reviewers can see what was covered:

- **SQL:** every interpolated fragment comes from a constant or is chosen by the server (`BetReadController` ordering, `UserAudit` columns, `ChatWindowService` selection, `DemoReset` table list, `MembershipLimits`).
- **Files and outbound HTTP:**
  - `DevSportsController` checks names against a regex and an allow-list, and `/dev/**` is denied outside dev.
  - `DocsController` only forwards to fixed paths.
  - The only outbound HTTP goes to the fixed sports-feed host.
  - `FeedRecorder` builds file names from cleaned endpoint names.
- **Gating:** `DemoController` and `PartyController` exist only when their property is set and sit under denied or admin-only paths. The client's SSR error page leaks no stack trace.
- **GitHub workflows:** no event text is interpolated into `run:` steps. The review uses `pull_request`, not `pull_request_target`. The Claude action only answers users with write access.
- **Configuration:** every key in `.env.example` is used and forwarded by compose, and the README's provisioning steps match the scripts.
- **Client dead code:**
  - Every export is used, some only by tests, which is legitimate.
  - Every dependency is imported or is a peer dependency of `@lovable.dev/vite-tanstack-config`.
- **Backend dead code:** every class is referenced or registered by Spring (controllers, `@Component`, filters, beans, implementations of a list-injected interface such as `ScoreLockRules`).
- **Attacker review (round 2):**
  - **Read endpoints that take another person's id** (`/users/{id}`, `/users/{id}/settlements`, `/people/{id}/settles`, `/tables/{t}/members/{u}/bets`) are scoped to the viewer or their shared tables, and their page sizes are bounded.
  - **Table write services** (quick picks, settings, profile, archive) lock the member row and check `HOST`.
  - **WebSocket:** a repeated CONNECT on an open socket costs no query, SEND is refused, frames are capped at 16 KB, and there are 10 sockets per account.
  - **Chat input:** reactions accept one RGI emoji, and polls are bounded.
  - **Usernames** are `[a-z0-9_]{3,15}`.
  - **The slur filter's regexes** have no nested quantifiers, so there's no catastrophic backtracking.
  - **Jackson** has no default typing.
  - **No secrets in logs.**
  - **LAN compose** publishes 443, plus 80, which Caddy uses only to redirect to HTTPS (308, checked live).
- **Bet and settlement writes (round 3)**, the files neither audit pass covered:
  - **`BetResolutionWriter`:** a guarded status update, and corrections add compensating ledger entries.
  - **`CardGameRematch`:** the unique index settles a double tap, which answers 409.
  - **`AccountBetWashes`:** users are locked in UUID order, then table, then bet. Self-deletion is refused while the account is in open bets.
  - **`DebtCapService`:** the limit only changes at zero, and the controller and a database check both bound it.
  - **`SettlementNetReconciliation`:** rows are locked.
  - **`U2PickDefinition` and `U2PickProposalService`:** question, choices and points are bounded.
  - **`JackblackRules` and `HoldemRules`:** fields are allow-listed and range-checked.
  - **`BetLiveStats`:** game numbers only, no picks.
  - **`TableBalanceController`:** members only.
  - **Hold'em and Jackblack moves:** they go through `CardGames`, which pass 2 reviewed.
- **Live attack pass (round 5)**, on the dev stack, as `newbie` against `pro`'s table (51 members, live bets, a Hold'em game, an invite, a settle):
  - **Reads:** every `GET` in the spec (59) with the victim's ids, signed in and signed out. Every table, bet, chat, balance, settle and invite read gave 404 to the outsider and 401 signed out. Every `/admin/*` gave 403 to a player. `/users/{id}/settlements` returns only your own receipts with that person.
  - **Writes:** 40 write calls (34, plus 6 retried with corrected bodies after input validation stopped them), covering every operation that takes another table's, bet's, message's, settle's or invite's id:
    - proposing, picking, seating, moves, rematch, settle, override;
    - table profile, settings, members, hosts and permissions;
    - quick picks, chat, polls, votes, reactions, settle-points, settle reject, review acknowledge;
    - accepting someone else's invite, read marker, deleting the table.

    All were refused, and a `psql` snapshot of the victim's table, members, bets, invite, settle and the attacker's picks, reactions and seats was identical before and after.
  - **Realtime:**
    - subscribing to another table's view, chat and bets feeds, or to the raw `/queue/...` broker destination, is refused;
    - a handshake from a foreign origin is refused;
    - a `CONNECT` without the CSRF token is refused.
  - **Limits and headers:**
    - `POST /perf` allows 10 calls and then returns 429 with `Retry-After` and the documented message;
    - API responses carry `Cache-Control: no-store`, `nosniff` and `X-Frame-Options: DENY`;
    - the CSRF cookie is HttpOnly and SameSite=Strict (Secure on LAN).
  - **Dev-only surface:** `/dev/**` is open signed out in dev by design and `denyAll` in every other mode (`SessionSecurity`).
- **Client (round 5):**
  - no `dangerouslySetInnerHTML`, `innerHTML`, `eval` or computed navigation;
  - the only user-supplied link (feedback, admin-only) must start with `http(s)://` on the server, and React 19 blocks `javascript:` URLs as well;
  - chat GIFs are catalog ids resolved by the server, so a sender can't choose an image URL;
  - the session is an HttpOnly cookie, and `localStorage` holds only per-user pending-retry intents and settings;
  - sign-in codes in QR links are cleared from the address bar with `replaceState`;
  - no third-party scripts and no production source maps, and the dev server is bound to loopback on the host.
- **Races (round 5):**
  - every count-based limit runs under the lock it relies on: tables per player, members per table, waiting requests, GIF favorites and reports a day all count under the account row lock and, for tables, the table row lock;
  - the points limit is always checked with the user row locked (picks, proposals, seats);
  - the card-game deal locks every player in id order, then the table, bet and game, and re-checks that the player set didn't change;
  - settles lock their lines in id order.
