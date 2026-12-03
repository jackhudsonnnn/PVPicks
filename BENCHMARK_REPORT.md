# Benchmark report: code quality and security review

Branch `benchmark/code-review`, cut from `main` at `462986c`. Each finding has its own commit.

## Summary

| Category | Found | Fixed | Reported only |
|---|---|---|---|
| Vulnerabilities (`VULN`) | 2 | 1 | 1 |
| Duplicate code (`DEDUP`) | 2 | 2 | 0 |
| Missing documentation (`DOC-ADD`) | 0 | 0 | 0 |
| Unneeded documentation (`DOC-DEL`) | 0 | 0 | 0 |
| Doc/code mismatches (`MISMATCH`) | 3 | 3 (doc side) | 0 |
| Unused code (`DEAD`) | 2 | 2 | 0 |

**Baseline, before any change (`462986c`):**

- Backend `./gradlew test -PdocsPrebuilt=true`: 443 tests, 2 skipped, 0 failed.
- Client `npm test`: 301 passed, 3 skipped. Lint: 0 errors, 4 `react-refresh` warnings. `tsc --noEmit` is clean.
- No test was failing before I started.

**After all changes:** the backend suite is unchanged (443 tests, 2 skipped, 0 failed), and the client suite passes with one added test.

**The codebase was already in good shape.** It had been through two security audit passes (`audit.md`, 2026-12-02 and 2026-12-03) with every finding fixed or deliberately deferred. Comments avoid repeating numbers that could drift, and it has no TODOs, no commented-out code and no restating comments. The finding counts are low because few real issues remained, not because areas were skipped. I've reported nothing speculative to fill the table.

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

- I didn't re-audit the 20 files the earlier audit reviewed in depth. I only spot-checked its conclusions: the route map, the rate-limit rules and the SQL built from fragments.
- I didn't trace business logic for race conditions service by service. The audit had already covered the row-locked paths (settle, picks, card games).
- No dynamic testing against a running stack. The dev database MCP server failed to connect during this session.
- I didn't check the `Standings` change (`DEDUP-2`) in a browser. The rendered markup is the same before and after, and the new unit test pins it.
- I checked the documentation by machine for file, class and `Class.method` references, configuration keys and numeric limits. I did not read all 45 doc pages line by line.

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
