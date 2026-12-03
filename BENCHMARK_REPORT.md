# Benchmark report: code quality and security review

Branch `benchmark/code-review`, cut from `main` at `462986c`. Each finding has its own commit.

## Summary

| Category | Found | Fixed | Reported only |
|---|---|---|---|
| Vulnerabilities (`VULN`) | 7 | 6 | 1 |
| Duplicate code (`DEDUP`) | 2 | 2 | 0 |
| Missing documentation (`DOC-ADD`) | 1 | 1 | 0 |
| Unneeded documentation (`DOC-DEL`) | 2 | 2 | 0 |
| Doc/code mismatches (`MISMATCH`) | 7 | 7 (doc side) | 0 |
| Unused code (`DEAD`) | 2 | 2 | 0 |

**Baseline, before any change (`462986c`):**

- Backend `./gradlew test -PdocsPrebuilt=true`: 443 tests, 2 skipped, 0 failed.
- Client `npm test`: 301 passed, 3 skipped. Lint: 0 errors, 4 `react-refresh` warnings. `tsc --noEmit` is clean.
- No test was failing before I started.

**After all changes:** the backend gives 444 tests (443, plus 3 new, minus the 2 tomato tests), 2 skipped, 0 failed. The client gives 295 passed (301, plus 1 new, minus the 7 tomato tests) and 3 skipped. Lint has 0 errors and the same 4 warnings, and `tsc` is clean.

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

**Known limitations:**

- For the 40 files the earlier audits reviewed in depth, I verified each fix and its test rather than re-reading every line. My own attacker review covered the rest of the surface: everything a signed-out client can reach, read endpoints that take another person's id, the table write services, the WebSocket inbound path, `POST /perf`, the Caddy edge, the GitHub workflows and the scripts.
- I didn't run a load test. VULN-3 was confirmed with an integration test, and VULN-4 and VULN-5 from the code plus tests (VULN-5 also with a throwaway Caddy), not by flooding a live stack.
- I didn't trace business logic for race conditions service by service. The audit had already covered the row-locked paths (settle, picks, card games).
- No dynamic testing against a running stack. The dev database MCP server failed to connect during this session.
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

- **Dev database.** Wiped (`docker compose down -v`) and rebuilt. `V1` migrated cleanly, `tomato_throws` doesn't exist, and the demo world seeded.
- **Browser.** Headless Chrome at 1440×900 and 390×844, signed in as the demo `pro`. Another member's profile (opened from Peers) shows only Report, Block and Close. No Throw button, no 🍅 and no "tomato" text appears, and the console has no errors besides the expected signed-out `GET /api/me` 401.

**Not done:**

- **LAN database.** I didn't wipe it. It needs `docker compose down -v` on the LAN stack before its next start.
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
  - **LAN compose** publishes only 443.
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
