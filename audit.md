# Security audit, pass 1: the top 20 files

2026-12-02 · branch `refactor/backend-feature-packages` · read-only review, no code changed

**Threat model.** Today: party guests on the LAN (friends who might cheat, grief or snoop). Before the MVP: anyone
on the internet, plus signed-in strangers. Players sign in with codes on LAN only; prod uses Google sign-in
(owner decision, 2026-12-02).

**Verified on the dev stack** (demo player session): QW1 (rate-limit bypass), QW2 (30 MB unauthenticated body),
QW4 (admin found in player search), and that the admin route guard is *not* bypassable by path tricks.
Everything else is from reading the code.

Backend paths below are under `backend/app/src/main/java/com/p2picks/app/`.

## The top 20 files, and why

Ranked by what an attacker gets if the file is wrong.

| # | File | Why it's in the top 20 | Result |
|---|---|---|---|
| 1 | [security/SessionSecurity.java](backend/app/src/main/java/com/p2picks/app/security/SessionSecurity.java) | The route map for every request in every mode (public, admin-only, player-only), JWT validation and the CSRF cookie. One wrong matcher exposes the whole API. | Sound default-deny. CR1, QW10 |
| 2 | [security/AuthenticationController.java](backend/app/src/main/java/com/p2picks/app/security/AuthenticationController.java) | The only writes a stranger can reach (`/auth/login`, `/auth/code`). Issues every session. | QW2, CR2 |
| 3 | [security/LoginThrottle.java](backend/app/src/main/java/com/p2picks/app/security/LoginThrottle.java) | The only brake on guessing 4-character codes and the admin password. | QW3, CR2 |
| 4 | [security/SignInCodes.java](backend/app/src/main/java/com/p2picks/app/security/SignInCodes.java) | Player credentials: generation, storage, rotation and the sign-out that rotation triggers. | Sound: SecureRandom, keyed HMAC lookup, AES-GCM for the admin view, unique codes. QW10 |
| 5 | [security/Sessions.java](backend/app/src/main/java/com/p2picks/app/security/Sessions.java) | Creates and revokes sessions; bcrypt admin login. | Sound: dummy hash hides which accounts exist, 72-byte cap, password change ends other sessions. |
| 6 | [security/OriginFilter.java](backend/app/src/main/java/com/p2picks/app/security/OriginFilter.java) | CSRF defence for every write. | Sound: one exact origin, a missing Origin is refused. |
| 7 | [security/JwtCookieFilter.java](backend/app/src/main/java/com/p2picks/app/security/JwtCookieFilter.java) (+ `SessionCookies.java`) | Turns the cookie into an identity on every request; cookie flags. | Sound: HttpOnly, SameSite=Strict, Secure on LAN, duplicate cookies refused, dead sessions cleared. |
| 8 | [common/RateLimits.java](backend/app/src/main/java/com/p2picks/app/common/RateLimits.java) | Every per-endpoint abuse limit, the 120/min write backstop and the exempt list. | **QW1 (verified bypass)**, QW8 |
| 9 | [common/RateLimiter.java](backend/app/src/main/java/com/p2picks/app/common/RateLimiter.java) | The Redis counter every limit shares, and what happens when Redis is down. | CR3 |
| 10 | [infra/caddy/Caddyfile](infra/caddy/Caddyfile) | The edge: TLS, security headers, client address, what's routed where. | QW2, QW6, CR4 |
| 11 | [resources/application-lan.yml](backend/app/src/main/resources/application-lan.yml) (+ `application.yml`) | The deployed profile: forwarded-header trust, Secure cookies, throttle numbers, actuator exposure. | Sound: actuator is health only, no details. CR4 |
| 12 | [delivery/SubscriptionGuard.java](backend/app/src/main/java/com/p2picks/app/delivery/SubscriptionGuard.java) (+ `WebSocketConfiguration`, `CsrfHandshake`) | Who can listen to which table's live feed. | Sound: own feeds or tables you're in, SEND refused, CSRF on CONNECT, 16 KB frames. QW7 |
| 13 | [delivery/RealtimeGateway.java](backend/app/src/main/java/com/p2picks/app/delivery/RealtimeGateway.java) (+ `RealtimeAccess`) | Every realtime delivery. | Sound: messages carry ids only (no picks, text or amounts); session and membership rechecked per message. |
| 14 | [bets/BetReadController.java](backend/app/src/main/java/com/p2picks/app/bets/BetReadController.java) | The single projection that hides other players' picks until lock. Fairness and privacy both depend on it. | Sound: picks only after ACTIVE, every read scoped to the viewer's tables, no IDOR. |
| 15 | [bets/HoldemService.java](backend/app/src/main/java/com/p2picks/app/bets/HoldemService.java) (+ `JackblackService` view) | Hidden cards and shuffle seeds. A leak here is cheating. | Sound: only your own hole cards, the dealer's hole card shows as `??` until turned, seeds only after the game. |
| 16 | [accounts/AdminPlayerController.java](backend/app/src/main/java/com/p2picks/app/accounts/AdminPlayerController.java) (+ `PlayerProvisioning`) | Reveals live sign-in codes (a code *is* the account); creates and deletes players. | QW5 |
| 17 | [admin/UserAuditController.java](backend/app/src/main/java/com/p2picks/app/admin/UserAuditController.java) (+ `UserAudit`) | The admin's view of a player's private chats, polls and bets: the most sensitive personal data in the app. | QW5, D1 |
| 18 | [accounts/AccountDeletionService.java](backend/app/src/main/java/com/p2picks/app/accounts/AccountDeletionService.java) | Erasing a person's data. | Sound: chat, reactions, feedback, relationships, code and sessions removed; the ledger stays under "Deleted user". |
| 19 | [chat/ChatSendController.java](backend/app/src/main/java/com/p2picks/app/chat/ChatSendController.java) (+ `ChatSendService`) | The busiest untrusted text input, shown to other players. | Sound: 2,000-character cap, control-character check, slur filter, GIF allow-list, membership and permission checks. (QW1 weakens its limit.) |
| 20 | [settlement/SettleService.java](backend/app/src/main/java/com/p2picks/app/settlement/SettleService.java) | Changes the points balance between two people: where an IDOR would hurt most. | Sound: rows locked, lines must belong to the pair, stale selections refused, 3 sends a day, idempotent. |

Also reviewed and sound: `UserSearchController` (apart from QW4), `FeedbackController` (links are http/https only
in both the API and a DB CHECK; React 19 also blocks `javascript:`), `IdempotencyGuard`, `MutationAuthentication`,
`TablePermissionService`, `BetPickService` (database clock, row locks), `AdminBootstrap`, `PerfController`,
`docker-compose.lan.yml` (only Caddy is exposed), the client (no `dangerouslySetInnerHTML` or other HTML sinks),
git history (only `.example` env files were ever committed), and `npm audit` on production dependencies (0 issues).

---

## Quick wins

Small, contained fixes. The first three are also critical.

### QW1 · High · Per-endpoint rate limits are skipped by percent-encoding the path (verified)

**Status: fixed 2026-12-02.** Rules now match the route Spring chose (`HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE`,
path variables as `*`), falling back to the decoded path, and `HEAD` spends the `GET` budget (it runs the same
handler; found in the follow-up security review). Covered by tests in `RateLimitsIntegrationTest`, which fail
against the old matching.

**Where:** [common/RateLimits.java:147](backend/app/src/main/java/com/p2picks/app/common/RateLimits.java#L147), [:158](backend/app/src/main/java/com/p2picks/app/common/RateLimits.java#L158)

The interceptor matches rules against the raw `getRequestURI()`, but Spring MVC routes on the decoded path. So
`/%75sers` reaches the `/users` handler without matching the `users.search` rule.

**Proof:** 35 × `GET /users?query=ab` gave 30 × 200, then 429. 35 × `GET /%75sers?query=ab` gave 35 × 200.

**Impact:** every per-endpoint rule falls back to the 120/min write backstop, and reads become unlimited. Chat
goes from 30 to 120 a minute, proposals from 10 to 120 a minute, table creation from 10 an hour to 120 a minute,
and feedback from 5 an hour to 120 a minute. Caps enforced inside services (membership limits, one open report)
still hold. The admin guard is **not** affected: Spring Security decodes the same way MVC does (`/%61dmin/players`
gave 403).

**Fix:** match on the route Spring actually chose, `request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)`
(for example `/tables/{tableId}/messages`), and rewrite the rule patterns in that form. Add an encoded-path case
to the rate-limit tests.

### QW2 · High · No request size limit: a signed-out client can make the server parse 30 MB of JSON (verified)

**Status: fixed 2026-12-02.** 128 KB cap (real requests stay under ~30 KB) in two places. `common.RequestBodyLimit`
runs ahead of security: a declared length over the cap gets 413 `payload_too_large` at once, and a body without one
(chunked, or HTTP/2) is read at most one byte past the cap. Multipart parsing is off, since no endpoint takes
uploads. Not covered: a slow-drip body still holds a thread until it finishes (a time limit, not a size one). Caddy's `request_body { max_size 128KiB }` was checked with a throwaway Caddy in
front of the dev backend; it never passes more than 128 KiB upstream. `RequestBodyLimitIntegrationTest` covers the
backend over real HTTP.

**Where:** [infra/caddy/Caddyfile:33](infra/caddy/Caddyfile#L33) (no `request_body` limit), and every
`@RequestBody JsonNode` endpoint, e.g. [AuthenticationController.java:92](backend/app/src/main/java/com/p2picks/app/security/AuthenticationController.java#L92)

**Proof:** one 30 MB body sent to `POST /auth/code` was read and fully parsed, then answered 400 after 0.8 s. The
CSRF token it needs comes from `GET /auth/csrf`, which anyone can call.

**Impact:** a few dozen concurrent requests hold gigabytes of parsed JSON, so the backend runs out of memory or
stalls in garbage collection, and the party is over for everyone. No sign-in is needed.

**Fix:** in Caddy, add `request_body { max_size 256KB }` inside `handle_path /api/*` (WebSocket frames are already
capped at 16 KB). In the backend, add a small filter that refuses a `Content-Length` over the same cap and limits
chunked bodies, so prod is covered even without Caddy in front. Measure the largest legitimate body first (a
`/perf` batch, a settle selection) and keep 3–5× headroom.

### QW3 · High (LAN) · The sign-in throttle fails open when Redis is down, and codes have no slow hash behind it

**Status: fixed 2026-12-02.** While Redis is unreachable, failures are counted in memory (`security.LocalCounters`)
with the same keys and windows. A counter in either place blocks. The table is capped at 50,000 counters; when it's
full of live ones, a new name is refused rather than let through uncounted. The admin's lockout list and Unlock work
during an outage (no more 503). The wrong comments are corrected. The follow-up security review added three things:
- after a Redis error, sign-in skips Redis for 5 s, so an outage doesn't cost a 2 s timeout per call;
- Redis and memory counts add up instead of being checked separately;
- a failure that couldn't be counted anywhere keeps the check failing closed for a window.

`LoginThrottleOutageTest` covers an unreachable Redis and one that times out. QW11 (count first) later made the
"failing closed after an uncounted failure" guard unnecessary: an attempt that can't be counted is simply refused.

**Where:** [security/LoginThrottle.java:114-121](backend/app/src/main/java/com/p2picks/app/security/LoginThrottle.java#L114) (codes), [:75-81](backend/app/src/main/java/com/p2picks/app/security/LoginThrottle.java#L75) (password)

If Redis is unreachable, `blockedCode` returns false and failures aren't counted. Checking a code is one fast HMAC
and one indexed query, so nothing slows a guesser down. The comment at [:32](backend/app/src/main/java/com/p2picks/app/security/LoginThrottle.java#L32)
("BCrypt as the remaining brake") is only true for the admin password. The write backstop fails open too (CR3), so
nothing limits the attempts.

**Exploit:** during a party, Redis restarts or runs out of memory. A guest notices the 429s have stopped, runs a
script through all 923,521 codes against a friend's username, and is signed in as them well within an hour.

**Fix:** keep a small in-memory fallback counter (same keys and windows, e.g. a Caffeine cache) and use it whenever
Redis throws, for both code and password failures. Also correct [:112](backend/app/src/main/java/com/p2picks/app/security/LoginThrottle.java#L112):
"centuries" is wrong. At 10 guesses per 15 minutes (960 a day), one player's whole code space falls in about 2.6
years, or 50% in about 1.3 years. That's fine for one night (240 guesses ≈ 0.03%), which is why codes stay LAN-only.

### QW4 · Medium · Players can find the admin's username in search (verified)

**Status: fixed 2026-12-02.** Search and lookup-by-id (`GET /users/{id}`, which also showed admins to anyone holding
their id) return players only. Member search was already safe (only people seated at the table, and admins can't
sit). Follows, blocks, invitations and table roles now treat an admin target as unknown (`lockActivePair`). Covered in
`UserIntegrationTest` and `SocialIntegrationTest`. Still open: D2 (renaming yourself reveals whether an admin name is
taken).

**Where:** [users/UserSearchController.java:61](backend/app/src/main/java/com/p2picks/app/users/UserSearchController.java#L61)

Search hides deleted accounts but not admins. Admins can't play, so players never need to find them, and the
username is half of the admin sign-in. Knowing it enables CR2 (locking the admin out) and targeted password guessing.

**Fix:** add `AND u.role = 'PLAYER'`. Check the other player-facing lookups (`UserLookupController`, member
search) for the same gap.

### QW5 · Medium · Revealing a code, rotating it and deleting an account leave no audit trail

**Status: fixed 2026-12-02.** Create, rotate and delete record inside their own transactions, so an action and its entry commit together (final review). Clearing every lockout at once isn't tied to one player and goes to the server log only (accepted). `common.AdminAuditLog` records every read of a player's writing (D1: unthrottled) and every action on their account: create, show code, rotate code, clear lockout, delete, report strike/dismiss, clear strikes, unfreeze. The admin's audit-log views label them all. `admin_audit_log_action_check` in V1 lists the actions (schema change).

**Where:** [AdminPlayerController.java:60](backend/app/src/main/java/com/p2picks/app/accounts/AdminPlayerController.java#L60) (reveal), [:65](backend/app/src/main/java/com/p2picks/app/accounts/AdminPlayerController.java#L65) (rotate), [:74](backend/app/src/main/java/com/p2picks/app/accounts/AdminPlayerController.java#L74) (delete); the log helper is at [UserAuditController.java:114](backend/app/src/main/java/com/p2picks/app/admin/UserAuditController.java#L114)

Only `view_user` and `search_activity` reach `admin_audit_log`. A revealed code is the player's account, so whoever
holds the admin session (or a future second admin) can read a code, sign in as that player and act as them, and
nothing records it.

**Fix:** log `reveal_code`, `rotate_code`, `delete_player`, unfreeze, clear strikes, report strike/dismiss and
lockout clears, and show them in the player's "Audited by" list. Move the insert into a small shared component so
`accounts` and `moderation` can call it.

### QW6 · Medium · No Content-Security-Policy or Permissions-Policy

**Status: fixed 2026-12-02 (CSP report-only).** Caddy sends `Permissions-Policy` (no camera, microphone, location, payment, USB) and the target CSP as `Content-Security-Policy-Report-Only`, allowing Tenor/GIPHY media and Google Fonts. Enforcing it waits for nonces on the SSR client's inline scripts (roadmap, prod security review).

**Where:** [infra/caddy/Caddyfile:19-26](infra/caddy/Caddyfile#L19)

I found no HTML-injection sinks, so this is defence in depth. If one slips in later, nothing stops an injected
script from calling the API as the signed-in player. The cookie is HttpOnly, but same-origin scripts don't need to
read it.

**Fix:** ship `Content-Security-Policy-Report-Only` first, along the lines of
`default-src 'self'; img-src 'self' data: <the Tenor/GIPHY media hosts>; connect-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'none'`.
TanStack Start inlines hydration scripts, so enforcing will need a nonce or hashes; watch the reports during a test
session, then enforce. Add `Permissions-Policy: camera=(), microphone=(), geolocation=()`.

### QW7 · Medium · No cap on WebSocket connections per account

**Status: fixed 2026-12-02.** Each account may hold 10 open sockets per server. The count comes from the handshake's sign-in, so sockets that never send CONNECT count too; an 11th is closed as it opens (`RealtimeIntegrationTest`).

**Where:** [delivery/RealtimeSessions.java:54](backend/app/src/main/java/com/p2picks/app/delivery/RealtimeSessions.java#L54)

Subscriptions are capped at 120 a minute; connections aren't. One account can open thousands of sockets, and each
one holds buffers and joins the database query in the 15-second sweep.

**Fix:** on CONNECT, count the account's open sockets and refuse past about 10 (a phone, a laptop, a few tabs).

### QW8 · Low · Reads have no backstop

**Status: fixed 2026-12-02.** `READ_BACKSTOP`: 1,200 GET/HEAD a minute per account. The busiest honest use measured was about 320 a minute (one person, several tabs, dev) and about 200 per person at the LAN party's peak.

**Where:** [common/RateLimits.java:65](backend/app/src/main/java/com/p2picks/app/common/RateLimits.java#L65) (the backstop covers POST/PUT/PATCH/DELETE only)

Apart from user and member search, a signed-in account can call any GET as fast as it likes. Each call runs two
session queries plus the read, so one script can slow the database for everyone.

**Fix:** add a per-account read backstop (start around 600 a minute), sized from the Perf tab's busiest honest
client with 3–5× headroom.

### QW9 · Low · A QR code can stay in the address bar

**Status: fixed 2026-12-02.** The code is cleared from the address bar as soon as it's read, before the request (`code-link.test.tsx`).

**Where:** [client/src/features/auth/code-link.tsx:26](client/src/features/auth/code-link.tsx#L26), [:37](client/src/features/auth/code-link.tsx#L37)

The `#<id>.<code>` fragment is cleared only after a successful sign-in. If the code is stale or the network fails,
it stays in the address bar of what may be a borrowed phone.

**Fix:** call `history.replaceState(null, "", "/signin")` right after reading the link, before the request. The
browser's own history list may still keep the URL; rotating codes after a party covers that.

### QW10 · Low · One secret, named "dev", does three jobs in every mode

**Status: fixed 2026-12-02.** `PVPICKS_SESSION_SECRET` signs sessions, with the issuer per mode (`p2picks-dev`, `p2picks-lan`); `PVPICKS_CODE_SECRET` keys the codes; `PVPICKS_IDEMPOTENCY_SECRET` keys retry records. Provisioning scripts and the local env files are updated. Codes and sessions were reissued once.

**Where:** [security/SessionSecurity.java:45-49](backend/app/src/main/java/com/p2picks/app/security/SessionSecurity.java#L45), [security/SignInCodes.java:49](backend/app/src/main/java/com/p2picks/app/security/SignInCodes.java#L49)

`PVPICKS_DEV_JWT_SECRET` signs LAN sessions (issuer `p2picks-dev`) and is also the root of the code lookup and
sealing keys. Rotating the session key, the normal response to a leak, silently reissues every player's code. The
name also invites reusing a dev value in a real deployment. (LAN does get its own random value from
`provision-lan.sh`.)

**Fix:** before prod, rename the secret (e.g. `PVPICKS_SESSION_SECRET`), set the issuer per mode, and give code
sealing its own secret.

### QW11 · Medium · Simultaneous sign-in attempts all pass the throttle before any is counted

**Status: fixed 2026-12-02.** Each attempt is counted before its password or code is checked. One Lua script checks
both limits and increments both counters atomically; memory does the same under a lock. A right attempt clears the
account's or player's count and refunds the address. One that wasn't a guess (a frozen account's right credentials, a
weak new admin password) refunds both. An attempt that can't be counted anywhere is refused. In
`LoginThrottleIntegrationTest`, 64 simultaneous attempts against real Redis with a limit of 3 let exactly 3 through.

**Where:** [AuthenticationController.java:105](backend/app/src/main/java/com/p2picks/app/security/AuthenticationController.java#L105) (check) and `:114` (count); the same for passwords at `:63` and `:78`.

Found by the security review of QW3; it predates it. The throttle checks a counter, then checks the code, then counts
the failure. A burst of concurrent attempts against one player all pass the check first. While Redis is up, the
120/min write backstop limits a burst to about 120 guesses per window instead of 10. Over a party night that's
roughly 0.3% for one targeted player instead of 0.03%.

**Fix:** count first, then check. One Lua call increments the subject and address counters and refuses if either is
over the limit (memory does the same with `compute`). A right code or password deletes the subject counter and refunds
the address one, so honest sign-ins still never count.

---

## Critical

Bigger changes, or must be done before production.

### CR1 · Critical before prod · Make `/auth/code` impossible on the prod host

**Status: fixed 2026-12-02.** `SessionSecurity.codeSignIn(mode)`: only dev and LAN permit `/auth/code`; prod denies it in the security rules and the controller answers 404 (`KnownDevicesTest`).

**Where:** [security/SessionSecurity.java:147](backend/app/src/main/java/com/p2picks/app/security/SessionSecurity.java#L147), [AuthenticationController.java:92](backend/app/src/main/java/com/p2picks/app/security/AuthenticationController.java#L92)

Codes are LAN-only by your decision, but the endpoint is mapped and `permitAll` in every non-dev mode, so a prod
mode added later inherits it. On the open internet, with 1,000 players and the current per-player limit, a
distributed guesser takes over about one account a day.

**Fix:** put code sign-in behind a property only `application-lan.yml` sets, the same way `demo` and `lan` features
are switched on. That covers `/auth/code`, the admin's code reveal/rotate endpoints and
`SignInCodes.issueMissingOnStart`. Add a test that `/auth/code` returns 404 without the property.

### CR2 · High · Anyone can keep the admin locked out

**Status: fixed 2026-12-02 (device cookies; owner decision).** A right password or code sets a signed, HttpOnly `known_device` cookie (90 days). That browser's attempts count on their own budget, so strangers' wrong guesses can't lock it out. This covers players too. Prod admin sign-in via Google remains part of the production setup. After the final security review: a cookie fingerprints the account's current code rotation or password (rotating or changing voids older cookies), and a player's device counters are filed under them, so the admin sees them and Unlock clears them. The admin's password change also uses the device budget.

**Where:** [security/LoginThrottle.java:75-81](backend/app/src/main/java/com/p2picks/app/security/LoginThrottle.java#L75), [AuthenticationController.java:51](backend/app/src/main/java/com/p2picks/app/security/AuthenticationController.java#L51)

Ten wrong passwords for one account name within 15 minutes block that account, even for the right password. The
admin's name is findable (QW4). Players' codes work the same way (10 wrong codes lock a player until the admin
unlocks them).

**Exploit:** on LAN, a guest runs `curl` ten times every 15 minutes, and the admin can't reach the portal all night
to unlock players or rotate codes. In prod, anyone on the internet can do this.

**Fix:** use device cookies (the OWASP pattern). After a successful admin sign-in, set a signed, long-lived device
cookie; attempts carrying a valid one are counted separately and aren't blocked by other people's failures.
Per-address blocking won't help on LAN, because Docker Desktop shows every phone as one address. For prod, also
sign the admin in with Google (allow-listed email, the provider's MFA) and drop the admin password there.

### CR3 · High (prod) · Every abuse limit disappears when Redis does

**Status: fixed 2026-12-02.** `RateLimiter` counts in memory with the same rules while Redis fails, and skips Redis for 5 s after an error. If its memory table fills, new subjects pass, because these limits guard load; the sign-in throttle fails closed instead. Keeping rate keys from eviction is a prod Redis setting (roadmap).

**Where:** [common/RateLimiter.java:47](backend/app/src/main/java/com/p2picks/app/common/RateLimiter.java#L47) (and `LoginThrottle`, QW3); ADR 0003

Failing open is a deliberate choice (Redis is disposable). In prod it means one Redis outage, failover or eviction
removes every rate limit, the write backstop and the sign-in throttle at once, and an attacker can tell (the 429s
stop).

Measured on the dev stack (2026-12-02): with Redis stopped, every write waits out the limiter's 2 s Redis timeout,
about 3 s per sign-in attempt. The sign-in throttle itself (QW3) skips Redis for 5 s after an error.

**Fix:** a per-instance in-memory fallback with the same rules, so limits loosen by the number of instances instead
of vanishing. Reuse the sign-in throttle's 5-second skip, so an outage doesn't add a timeout to every write. Reuse the QW3 fallback, update ADR 0003, and keep rate keys from being evicted in prod (`noeviction`
or a separate Redis database).

### CR4 · Medium (prod) · Decide which proxy is trusted for the client address

**Status: deferred (owner decision, 2026-12-02)** to the production setup, where the exact settings and test are now written into the roadmap.

**Where:** [application-lan.yml:8](backend/app/src/main/resources/application-lan.yml#L8) (`forward-headers-strategy: native`), [Caddyfile:33](infra/caddy/Caddyfile#L33)

Today Caddy is the only proxy and replaces any `X-Forwarded-For` a phone sends, and Tomcat trusts any private-range
proxy. With an AWS load balancer in front, one of two things happens:

- every request appears to come from the load balancer, so per-address counters become global and one attacker locks sign-in for everyone; or
- trust is widened carelessly, and clients forge the header to get a fresh address on every request.

**Fix:** choose the prod chain now (load balancer → Caddy → backend, or load balancer → backend). Set Caddy's
`trusted_proxies` to the VPC range and Tomcat's `server.tomcat.remoteip.internal-proxies` to exactly the proxy in
front. Add a test that a forged `X-Forwarded-For` doesn't change the address the throttle sees.

### CR5 · Medium (prod) · Retry records and sessions are never cleaned up

**Status: fixed 2026-12-02.** Daily jobs delete retry records older than 7 days (`common.IdempotencyCleanup`) and sessions that ended over 30 days ago, keeping each account's newest (`security.SessionCleanup`). New indexes on `http_idempotency.created_at` and `auth_sessions.expires_at`.

**Where:** [common/IdempotencyGuard.java:68](backend/app/src/main/java/com/p2picks/app/common/IdempotencyGuard.java#L68) (one row per write), [security/Sessions.java:111](backend/app/src/main/java/com/p2picks/app/security/Sessions.java#L111) (one row per sign-in)

Nothing deletes these rows; the roadmap lists retention as not built yet. An account running at the write backstop
adds about 170,000 retry rows a day, bloating indexes that every write touches.

**Fix:** a scheduled cleanup like `OutboxCleanup`: retry records after 48 hours, expired or revoked sessions after
30 days.

---

## Decisions for you

**D1 · Admin access to private chats.** **Decided 2026-12-02: keep it, log every read (done in QW5).** `GET /admin/users/{id}/activity`
([UserAuditController.java:59](backend/app/src/main/java/com/p2picks/app/admin/UserAuditController.java#L59))
lets the admin read and search any player's messages, polls and bets across every table. That's reasonable for
moderating friends. With strangers in prod, it's the most sensitive data you hold. If it stays:

- say so in the privacy notice;
- log every read, not only searches and once per 10 minutes;
- consider limiting it to the messages a report points at.

**D2 · A separate namespace for admin usernames.** **Decided 2026-12-02: accepted for now.** Admins and players share one username space, so a player who
tries to rename themselves to a guessed admin name gets "That username is taken", which confirms it. That undoes part
of QW4. Options:
- give admin sign-in names a form players can't type, or a separate column with its own unique index (a schema change);
- or accept it, since the password, the per-account throttle and bcrypt still protect admin sign-in. CR2's plan
  (Google sign-in for the admin in prod) makes this moot there.

## Not covered in this pass

The other ~190 files. Suggested next 20:

- **Bet writes:** `BetMutationController`, `BetProposalWriter`, U2Pick proposal and resolution, `HostOverrideService`, `CardGames` moves.
- **Tables:** membership, hosts and quick picks. The 6-character share codes need a throttle once subscriptions consume them.
- **Moderation and social:** `ReportService`, `ModerationService`, `InvitationResponseService`, blocks.
- **Sports feed parsing:** `BallDontLieFeed`, which handles untrusted provider input.
- **Client:** route guards.
- **Dependencies:** a Gradle dependency advisory check, which isn't wired up yet.

---

# Pass 2: the next 20 files (game logic, points, membership, feed)

2026-12-03 · read-only review, nothing changed · pass 1's fixes are assumed in place

Pass 1 covered the doors (sign-in, sessions, limits, the edge). Pass 2 covers what happens once someone is inside:
the code that moves points, decides results, deals cards and admits people to tables. The bar here is **fairness and
integrity** as much as security: a bug means cheating, a wrong balance or a hidden card shown early.

**Verified by running code** (the containers are down, so no live stack): the slow `BigDecimal` path in P2-QW2 (an
exponent of 300,000 took 24 s) and that the backend's Jackson version can't deliver such a number today.

Backend paths are under `backend/app/src/main/java/com/p2picks/app/`.

## The next 20 files, and why

| # | File | Why it's in the top 20 | Result |
|---|---|---|---|
| 1 | [bets/PayoutCalculator.java](backend/app/src/main/java/com/p2picks/app/bets/PayoutCalculator.java) | Every U2Pick and sports payout. A bug here creates or destroys points. | Sound: zero-sum (winners split exactly what losers put in), leftover cents in a bet-seeded order, duplicates and unknown choices refused. |
| 2 | [bets/U2PickResolutionService.java](backend/app/src/main/java/com/p2picks/app/bets/U2PickResolutionService.java) (+ `U2PickSettler`) | Who may call a U2Pick result, the moment points move. | Secure: every affected user locked, settler rule enforced, replays safe. Fairness question D3. |
| 3 | [bets/BetProposalWriter.java](backend/app/src/main/java/com/p2picks/app/bets/BetProposalWriter.java) | Every bet's creation: membership, mode gates, points limit, deadline. | Sound: locks and rechecks, per-mode gates, points limit, deadline from the database clock. |
| 4 | [bets/BetMutationController.java](backend/app/src/main/java/com/p2picks/app/bets/BetMutationController.java) | The entry point for every bet write; parses wagers, windows, lines. | Sound: strict integer typing and server-side bounds. See P2-QW2 for `line`. |
| 5 | [bets/BetLockService.java](backend/app/src/main/java/com/p2picks/app/bets/BetLockService.java) | The moment picks become visible; drops ineligible picks; lock washes. | Sound: database clock, re-checks each picker (status, permission, points limit) under lock. |
| 6 | [bets/HostOverrideService.java](backend/app/src/main/java/com/p2picks/app/bets/HostOverrideService.java) | The only manual way to set a sports result. | Secure: hosts only, sports only, until points settle, recorded and posted in chat. Fairness question D3. |
| 7 | [bets/CardGames.java](backend/app/src/main/java/com/p2picks/app/bets/CardGames.java) | The card games' shared frame: seats, worst-case holds, every move, the payout. | Sound frame (locked, idempotent, timer before late taps). **P2-QW1**: payouts aren't checked for zero-sum. |
| 8 | [bets/HoldemGame.java](backend/app/src/main/java/com/p2picks/app/bets/HoldemGame.java) | Move validation, side pots, ties. A gap lets someone act out of turn or bet chips they lack. | Sound: turn enforced, raises clamped to the stack, side pots and odd chips correct, one hand per seat with a shuffled order. |
| 9 | [bets/JackblackGame.java](backend/app/src/main/java/com/p2picks/app/bets/JackblackGame.java) | A player deals and banks the round; any dealer choice would be an edge. | Sound: the dealer's moves are forced (hit under 17, then stand). |
| 10 | [bets/CardShuffle.java](backend/app/src/main/java/com/p2picks/app/bets/CardShuffle.java) (+ the Hold'em/Jackblack views) | The shuffle's secrecy and auditability; what each viewer sees. | Sound: `SecureRandom` 32-byte seeds, committed up front, revealed after the game. The bots' card reads are dev-only. |
| 11 | [bets/SportsProposalService.java](backend/app/src/main/java/com/p2picks/app/bets/SportsProposalService.java) | Live-game bets built from the feed's current state. | **P2-CR1** (feed-lag courtsiding); P2-QW2. |
| 12 | [sports/BallDontLieFeed.java](backend/app/src/main/java/com/p2picks/app/sports/BallDontLieFeed.java) (+ `FeedRecorder`) | The one outside data source; it decides sports results. | Sound parsing, timeouts, capped paging, safe file names. P2-QW3 (no response size cap). |
| 13 | [settlement/TablePointsSettlementService.java](backend/app/src/main/java/com/p2picks/app/settlement/TablePointsSettlementService.java) | A host turns a table's results into receipts between people. | Sound: hosts only, every party locked, eligible bets re-checked, exact big-integer totals. |
| 14 | [tables/TableHostService.java](backend/app/src/main/java/com/p2picks/app/tables/TableHostService.java) | Promoting and demoting hosts, who hold the table's powers. | Sound: hosts only; the last active host can't be demoted. |
| 15 | [tables/TableMemberRemovalService.java](backend/app/src/main/java/com/p2picks/app/tables/TableMemberRemovalService.java) | Removing someone, which could strand their points. | Sound: hosts only, never another host, never while bets are unsettled. |
| 16 | [social/InvitationResponseService.java](backend/app/src/main/java/com/p2picks/app/social/InvitationResponseService.java) | The way into a table. | Sound: only the invitee can answer; blocks, preferences and limits re-checked under lock. |
| 17 | [moderation/ReportService.java](backend/app/src/main/java/com/p2picks/app/moderation/ReportService.java) | Reports copy a message into the admin's view. | Sound: you can only attach a message from a table you're in, written by the person you report. |
| 18 | [chat/ChatWindowService.java](backend/app/src/main/java/com/p2picks/app/chat/ChatWindowService.java) (+ `ChatVisibility`) | Who reads a table's chat. | Sound: members only (former members for 90 days after a table is deleted); blocked authors hidden. |
| 19 | [chat/PollService.java](backend/app/src/main/java/com/p2picks/app/chat/PollService.java) + [tables/TomatoService.java](backend/app/src/main/java/com/p2picks/app/tables/TomatoService.java) | Other member writes that reach everyone. | Sound: membership, table switches and permissions, blocks, cooldown. |
| 20 | [sports/AdminSportsController.java](backend/app/src/main/java/com/p2picks/app/sports/AdminSportsController.java) + a sweep of every SQL string built with `formatted()` | Free-form admin filters; string-built SQL is where injection hides. | Sound: everything interpolated is a code constant or an enum; request values are always bound parameters. |

Also checked and sound: quick-pick share codes (shown to hosts only; nothing looks a table up by code yet).

---

## Pass 2 quick wins

### P2-QW1 · Medium · Card-game payouts aren't checked to add up to zero

**Status: fixed 2026-12-03.** `CardGames.payoutProblem` checks results before the ledger: zero-sum, seated players only, no loss beyond the worst case held. Otherwise the game washes ("The game's results didn't add up") and an error is logged. Both worst-case formulas were confirmed as true upper bounds first, and the Hold'em and Jackblack integration tests still pay out normally (`CardGamePayoutCheckTest`).

**Where:** [bets/CardGames.java:329](backend/app/src/main/java/com/p2picks/app/bets/CardGames.java#L329) (`settle`)

Each player's final result goes straight into the ledger. Reading the engines, their results add up to zero by
construction (Hold'em redistributes its pots; Jackblack's dealer takes the opposite of every hand), but nothing
enforces it: a future bug in Hold'em or Jackblack (a side-pot or rounding slip) would silently create or destroy
points, and they'd flow into balances and receipts.

**Fix:** before writing the ledger, refuse results whose sum isn't zero, or where any player loses more than the
worst case held against their points limit (throw, so the transaction rolls back and the game stays Pending for a
host to look at). One loop, plus a test with a rigged engine.

### P2-QW2 · Low · A sports line is divided before its range is checked (latent, not reachable today)

**Status: fixed 2026-12-03.** A magnitude check (|line| ≤ 1000) runs before any arithmetic; `SportsProposalLineTest` refuses `1e300000` well inside a 1-second limit.

**Where:** [bets/SportsProposalService.java:63](backend/app/src/main/java/com/p2picks/app/bets/SportsProposalService.java#L63)

`line.remainder(BigDecimal.ONE)` runs before the range checks below it. On a huge exponent it does an enormous
division: measured with the project's JDK, `1e100000` took 2.7 s and `1e300000` took 24 s. **It isn't reachable
today**: the backend's Jackson (2.21) reads such a number as a double, which overflows and fails cleanly (verified),
and integer literals are capped at 1,000 digits. It becomes a one-request CPU denial-of-service the day anyone turns on
`USE_BIG_DECIMAL_FOR_FLOATS`.

**Fix:** check the range (and reject a scale below, say, -3) first, then the half-point rule.

### P2-QW3 · Low · Feed responses have no size cap

**Status: fixed 2026-12-03.** Responses are read through a 10 MB cap (about nine times the largest real one); HTTP errors, including 429, behave as before (`BallDontLieFeedTest`).

**Where:** [sports/BallDontLieFeed.java:161](backend/app/src/main/java/com/p2picks/app/sports/BallDontLieFeed.java#L161)

The body is read whole into a string. The provider is trusted and reached over TLS, so this needs a provider fault or
compromise to matter, but a multi-gigabyte reply would exhaust the backend's memory.

**Fix:** read through a size-limited stream (a few MB, far above a real page of 100 games or stat lines).

### P2-QW4 · Low · Nothing scans the backend's dependencies for known vulnerabilities

**Status: added 2026-12-03.** `.github/dependabot.yml`: weekly updates for Gradle (`/backend`), npm (`/client`, `/docs`) and GitHub Actions, minor and patch bumps grouped. It takes effect once pushed; turn on "Dependabot alerts" and "security updates" in the repository's Settings → Code security for vulnerability fixes.

`npm audit` covers the client (0 issues in pass 1); the Gradle side has no check, and the repo has GitHub workflows
already. **Fix:** add Dependabot (Gradle, npm and GitHub Actions) or the OWASP dependency-check Gradle plugin to CI.

---

## Pass 2 critical

### P2-CR1 · High (fairness) · Live-game bets can be won by whoever sees the game before the feed does

**Where:** the "next score" baseline at lock ([docs: Player stats](docs/site/player-stats.md), "Baseline"), and the
"line must be above the current score" checks at
[bets/SportsProposalService.java:146-149, 171-172](backend/app/src/main/java/com/p2picks/app/bets/SportsProposalService.java#L146)
and the matching lock washes.

Every live-game check uses the **feed's** state, which trails the real game: the LAN polls every 15 s, the provider
adds its own delay, and `pvpicks.sports.freshness` lets a feed up to 3 minutes old count as current. Anyone watching
a faster picture (the TV at a watch party, a phone stream) can bet on something that has already happened:

- **Scorcerer ("next score"):** the home team scores on TV. Before the feed shows it, someone proposes "next basket",
  picks home, and lets a 30-second window lock. The basket reaches the feed after lock, so it counts as the *next*
  score, and the informed player wins.
- **Over/under (Total Disaster, Prop Hunt, King of the Hill):** the server only accepts lines above the *feed's*
  current number, so a line the real game already passed is accepted and Over is a sure thing.

This breaks the fairness rule (no information advantage), and it's the classic exploit of live betting
("courtsiding").

**Fix (needs your call on the delay):** start live bets after the feed has caught up, not at lock.
- Take the baseline from the first feed observation at least **D seconds after lock** (D ≥ poll interval + provider
  delay; 60–90 s on the LAN plan). Anything that happened before lock is then inside the baseline and can't win.
- At that same point, wash any line bet whose line was already reached ("Line reached before the bet began").
- Refuse proposals on live games while the feed is older than D, instead of the 3-minute freshness.
- Tell players on the ticket: "Counts from about 90 s after lock."

**Refined plan (owner decisions, 2026-12-03).** The open window is fine as it is; only the seconds around lock
matter, so the delay is short and tied to polling:
- **Delay** = `PVPICKS_SPORTS_LOCK_DELAY_MULTIPLIER` (default 1) × the slower of the score and stats polls: 15 s on
  the LAN plan today, 5 s if polling drops to 5 s, 30 s with a multiplier of 2. The provider's own lag sits on top of
  polling; if late-arriving events still decide tickets, raise the multiplier.
- **Next score (Scorcerer):** the starting point becomes the last observation at or before lock + delay. A score the
  feed first shows inside the window doesn't count; the next one decides. No new wash.
- **Line bets (Total Disaster, Prop Hunt, King of the Hill):** the "line already reached" check also runs at lock +
  delay, from the stored snapshot history. Reached by then means a wash: "Line reached around lock".
- **Players** are told in each live mode's (i) info, not on tickets.

**Status: fixed 2026-12-03 (as refined).** `bets.LiveBetWindow` sets the delay; `SportsResolutionService` decides
nothing before the start, washes lines and targets reached by then, and moves Scorcerer's baseline to the start. The
setting is `PVPICKS_SPORTS_LOCK_DELAY_MULTIPLIER` in both profiles. The sports (i) info has one new line, and the domain
rules have a "Live bets start after lock" section. Tests:
- `LiveBetWindowTest`: the delay math and the line and target checks;
- `ScorcererOutcomeTest`: a 3 first seen 5 s after lock wins when counted from lock, and doesn't count from the start;
- `SportsBetIntegrationTest`: a Prop Hunt line first seen 5 s after lock waits, then washes; one crossed after the
  window settles normally at the final.

After the fairness review (owner decision, 2026-12-03), a game the feed shows over by the start washes too, whatever the
mode or side ("Game ended around lock"; with overtime off, regulation over). That closes the same lag for spreads,
Either/Or and the Under side of line bets, and covers a game that ended while picks were open. Each live mode's (i) now
says what applies to it rather than one shared line. Test: a spread whose game ends 5 s after lock washes.

---

## Pass 2 decisions for you

**D3 · Result calls by people in the pot.** Two transparent, opt-in powers let an interested party decide a result:
- U2Pick's **"Me"** and **"Anyone"** settler rules
  ([bets/U2PickSettler.java:13](backend/app/src/main/java/com/p2picks/app/bets/U2PickSettler.java#L13)) let someone who
  picked call the result in their own favor. The rule is shown before anyone joins.
- A **host who played** a sports bet can override its result
  ([bets/HostOverrideService.java:68](backend/app/src/main/java/com/p2picks/app/bets/HostOverrideService.java#L68)). It's
  recorded and posted in chat.

Among friends, visible and accountable, that's a reasonable trust model. With strangers in production it's a proposer
or host edge. Options:
- keep both as they are (trust model; say so in the mode info);
- in production, allow only callers outside the pot (the existing "Non-participants" rule) and bar hosts from
  overriding bets they're in, unless every other host is in it too;
- add a dispute step: a called result waits a short window during which any participant can flag it to the hosts.

Status: decided 2026-12-03, keep as is. Among friends this is the trust model. U2Pick's (i) now says that with Anyone or
Me the caller can be in the pot and call their own bet (Non-participants or Hosts give a neutral call), and the sports
(i) says a host can override even a bet they're in. Revisit for production with strangers.

## Pass 2 not covered

Bet and settle-up *read* paths beyond the bet projection (pass 1), `BetResolutionWriter` and sports resolution
(`SportsOutcome`, `PlayerOutcome`, `ScorcererOutcome`) line by line, Quick Pick subscriptions (not built), the demo
and dev-data modules (dev only), and client route guards (the server enforces every rule).
