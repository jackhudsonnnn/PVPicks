# API behavior notes

Per-endpoint behavior and known limits of the backend that the OpenAPI
file (`backend/api/openapi.yaml`) doesn't spell out: retries, visibility,
paging and what's still missing. The OpenAPI file is the contract; the domain
rules are the business rules. The [realtime contract](/reference/realtime-contract) covers the WebSocket
destinations.

## Errors

Every error body is `{code, message}`. `message` is one plain sentence in the
points language that says what to do next; clients show it as is and never
reword it. `code` is for behavior only (for example `unauthorized` signs the
viewer out). A 429 message ends "Try again in N seconds/minutes/hours" and the
response carries the same wait in `Retry-After`. A request the server can't
read (a malformed body, a missing field) gets 400
`bad_request` "That request couldn't be read. Refresh the page and try again.";
only a stale or broken client sends one. A write takes no body it doesn't use: one
sent anyway is ignored. Codes with their own handling include
`bad_idempotency_key` (a missing, empty or over-255-character `Idempotency-Key`), `bad_cursor`, `conflict` (a retry key reused with
different details), `invalid_settings` (a card game setting out of range),
`last_host`, `host_permissions`, `not_enough_points`,
`starting_points_too_low`, `top_up_self`, `top_up_not_needed`, `result_final`,
`invite_unavailable`, `account_not_square`, `wrong_username`, `bad_csrf` (403:
the CSRF token was rotated by a sign-in or sign-out; the client fetches a new
one and sends the write once more).

## By area

- Every request: bodies over 128 KB (`pvpicks.request-body-limit`) get 413
  `payload_too_large` before any other check, signed in or not. The largest
  real request is a few tens of KB. Caddy (`infra/caddy/Caddyfile`) caps
  bodies at the same size.
- Authentication: cookie sessions, the CSRF flow, logout and `/me`. There
  are no passwords or codes. With Google sign-in on
  ([ADR 0008](/adr/0008-production-hosting-and-sign-in)), the browser goes
  through `/auth/oauth2/google` and back (security filters, not API
  operations); a new person then reads `GET /auth/google/pending` and creates
  the account with `POST /auth/google/sign-up` (`{username, agreed}`; 30 per
  hour per address; a repeat is 409 `already_signed_up`). Player Google
  sessions last 30 days, renewed daily while used, up to 90 days from
  sign-in; admin sessions 12 hours. In dev, `/dev/demo/sign-in` signs in as
  any demo account (the demo admin when no user is named) for eight hours.
  `POST /auth/logout` ends this session; `POST /auth/logout-others` ("Sign
  out of other devices" on Preferences, Account) ends the account's other
  live sessions and returns `{ended}`, and their open live connections close
  at the next session check (about 15 seconds).
  The ways in ignore a stale session cookie, and so does the public
  `GET /config`. Anywhere else a session the server won't accept (expired,
  revoked, or wiped by a reset) gets a 401 that also clears the cookie, so
  the next request is simply signed out. In dev, every `/dev/**` path (dev
  data and the demo) works without a session, so the Dev page works signed
  out. The security filter checks the current database role for `/admin`
  routes (see [Admin dashboard](/admin#endpoints)). Accounts come from
  Google sign-up, which needs the admin's approval: for anyone but an admin,
  `POST /auth/google/sign-up` answers 202 with what to do next and files a
  sign-up request, and `/admin/signup-requests` approves (creates the
  account) or declines (deletes) it. The admin can list and delete accounts.
- Initial state and read APIs for tables, users, bets, games, follows, blocks,
  invitations and permissions; paginated history and chat.
  Invitees are not table members and cannot read the full table; the invite
  list supplies its name, emoji, a four-member preview and the member count
  for the request card. Dev `GET /tables` returns summaries of active
  memberships (at most 100; see "Membership limits" in the domain rules): name,
  emoji, whether you host, a four-member preview, the member count, `joinedAt`,
  once there's a bet `lastBetAt`, and `betting` (what you may do there, with
  the server's sentence for why not: `pickReason`, `proposeReason`, and each
  mode and league as `{id, available, reason}`), most recent activity first.
  `GET /tables/{id}` returns the full table, with the same `betting` and its
  one `hostId`: the host sees all disabled permissions and `nextHostId`, other members see only
  their own, and missing, archived and non-member tables all return 404. `GET /me/relationships` returns the caller's private
  relationship view (following, followers, friends and blocks, each newest
  first, plus `openFollowingIds`: people you follow who don't follow back and
  let hosts who follow them send a request), suppressing follows across blocks and
  to deleted users,
  `GET /me/shared-tables/{userId}` counts the current tables the caller
  shares with someone (for the block confirm), and
  `GET /me/invites` returns visible pending invitations, newest first,
  leaving out requests older than 30 days. `GET /tables/archives`
  lists available read-only chat archives. Other reads remain incomplete.
- Dev `GET /ticker` returns today's New York games plus earlier live games,
  live first, and 503 `feed_unavailable` unless every league polled
  successfully within the freshness window (default three minutes).
  `ticker.changed` on `/user/queue/ticker` invalidates it; `game.changed` on
  the same feed names one game and leaves the ticker alone. Responses are
  cached in each server's memory for up to five seconds between feed changes. The ticker contains
  no bet activity.
  Feed freshness and partial-feed handling still require review.
- Dev `GET`/`PUT /tables/{id}/last-read` supplies filtered unread count and
  first unread message ID and advances only to a currently visible message.
  Last-read endpoints do not support archives.
- Dev `GET /chat/{id}/messages` returns filtered latest (30), around (up to 30)
  and before/after (up to 25) windows. Its opaque cursors are encrypted and
  user/table-bound, with a key derived from the dev idempotency secret; every
  nonempty page has a next cursor for later arrivals. Around takes a visible
  message ID. Standings cards contain only the
  session's players and amounts. Reactions from deleted users and from people
  the caller blocked are excluded; a blocked voter's poll vote counts with a
  null `userId`.
  Archive members may read for 90 days after deletion.
  Chat changes publish a `chat.changed` invalidation on the table's chat feed.
- Dev reaction PUT and DELETE require current membership and react permission,
  filter blocked text, GIF and poll authors. PUT accepts one
  ICU4J 76.1 RGI emoji sequence. They take no `Idempotency-Key`: a repeat
  leaves the same state, so they keep no retry record. Reaction changes
  invalidate the table's chat feed.
- Chat sending validates the current text/GIF permission, trims text to
  1–2000 Unicode code points, refuses slurs (400 `abusive_language`, like
  polls, U2Pick text, table names and usernames) and restricts GIF IDs to
  the catalog in `chat/gifs.json` (`GET /gifs`).
  A retry rechecks access and returns the original 201 representation without
  resending; if the message was removed or its content changed, it returns 404.
  The retry record stores a message reference, not a copy of the text. Rate
  limiting remains unimplemented.
- Dev member-permission PUT lets the host quietly change the four permissions of
  current members, including frozen members. Retries recheck the
  current host and target role without reapplying. Chat and reactions enforce
  their permissions; internal betting transactions also enforce relevant permissions.
- Dev betting-settings PATCH lets a current host change either switch, adds
  neutral system messages for actual changes, and returns the current table.
  Retries recheck host access and do not reapply; existing bets are unchanged.
  Future proposals enforce the switches.
- Member removal requires a current host and a non-host target (leaving is
  removing yourself). It's refused while anything the target picked, joined or
  proposed at the table is Active or Pending (409 `member_removal_open_bets`).
  It records their standing (domain rules, "Starting points"), preserves
  bets, the ledger, standings and chat read position, cancels pending target invitations and
  writes a neutral notice. A matching retry rechecks actor access but never
  removes a subsequently readded member. Realtime deliveries recheck membership,
  so the removed member's table feeds stop; no table-list invalidation exists yet.
- Dev table-profile PATCH updates a name and/or emoji with the same validation
  as table creation. It returns the current table on an authorized retry and
  writes a neutral system message only for an actual change. Pending invitation
  reads use the current table details.
- Dev personal-profile PATCH normalizes usernames, enforces uniqueness and
  changes hue. Renames release the old username and affect future logins;
  existing sessions remain active. Matching retries return the current profile.
  Attributed host-change messages resolve the new name, but legacy free-text
  messages are not rewritten. Profile changes reach the user's followers and
  table-mates as `profile.changed`.
- Dev `GET /users` searches literal username substrings, excludes the caller,
  deleted users and blocks in either direction, and includes frozen users
  without exposing status. It uses 50-item username-keyset pages, not a
  snapshot; concurrent renames and visibility changes can affect pagination.
  Search is limited to 30 a minute per account.
- Dev individual-user lookup resolves outgoing blocks, including mutual
  blocks, and incoming-only blocks only for shared current table members or
  a standing between the two at a table the caller can still read. Deleted
  identities are placeholders only for shared current membership, unexpired
  archive membership, such a standing, or
  identities referenced by accessible historical chat. Unavailable
  identities return the same 404. Deleted accounts keep their authorized
  historical identity as `Deleted user`. `GET /profiles?ids=` resolves up to
  50 people by the same rule in one call (one query, `UserLookupController`),
  leaving out the ones a single lookup would 404; the client batches the
  lookups one screen asks for. 120 calls a minute.
- `PUT /tables/{id}/host/{userId}` hands the one host role to another active
  member (`tables.HostSuccession`): the new host's restrictions are cleared,
  the old host becomes a member and their pending invitations are cancelled.
  `DELETE /tables/{id}/members/{yourId}` is leaving; a host who leaves hands
  the table to the most senior active player first (`nextHostId` on the
  host's `GET /tables/{id}` names them), and with nobody to, gets
  `member_leave_last`. Both retries replay even after the caller lost the
  role or the seat. Host-change and leave chat lines resolve current
  usernames at read time and show `Deleted user` for tombstones. When the
  host's account is frozen or deleted, the most senior active player takes
  over (or the table is archived). A realtime table-view invalidation for host
  changes is still missing.
- Reports, feedback and admin: `POST /reports` (one open report per person,
  a repeat updates it; 20 new a day and 10 calls an hour per reporter; it can
  attach a text, GIF or poll the reported person posted (`messageId`) or a
  bet they proposed (`betId`), at a table the reporter is at)
  feeds the moderation queue: `GET /admin/reports`, `GET /admin/users/flagged`
  and `GET /admin/players` page 50 at a time (`{items, nextCursor}`),
  dismiss or strike a report (the third strike freezes the account and ends
  its sessions), unfreeze, clear strikes. Repeated actions answer
  `already_handled`. `POST /feedback` is limited to 5 an hour per account;
  admins read it in an inbox (`GET /admin/feedback`, New or Done with a
  private note through the idempotent `PUT /admin/feedback/{id}`). A deleted
  account's feedback is removed.
  `GET /admin/perf/live` reports runtime gauges and feed health.
- Admin audits: `GET /admin/users/{id}/audit` and
  `GET /admin/users/{id}/activity` leave bets still Active out of every pick
  and participation count, and record each open and search in
  `admin_audit_log` (once per admin, player and search per 10 minutes).
- Performance: `POST /perf` takes up to 100 browser samples (10 calls a
  minute, any signed-in account); API paths are mapped to the server route
  they match and unknown ones dropped. `GET /admin/perf` reads 1-minute
  buckets kept 7 days; percentiles are bucket estimates. See
  [Admin dashboard](/admin#perf).
- Sports explorer: `GET /admin/sports/...` reads stored games, snapshots and
  player stats by New York day; read-only.
- Starting points (domain rules, "Starting points"): `POST /tables` requires
  `startingPointsCents` (whole points, 1–100,000). `GET /tables/{id}` carries
  `startingPointsCents`. `PUT /tables/{id}/starting-points`
  `{startingPointsCents}` (host; 409 `starting_points_too_low` names the
  lowest allowed). `POST /tables/{id}/members/{userId}/top-up` (host; returns
  `{amountCents}`; 409 `top_up_not_needed`, `top_up_self`). `POST
  /tables/{id}/settle-points` (host; 201 with the session and its standings;
  409 `settle_nothing_to_record` when nothing has moved since the last one).
  `GET /tables/{id}/settles?cursor=` pages 20 past settles, newest first, each
  with its card's standings (`departed` on Left and Removed lines), plus
  `viewerCanSettle` and `settleNote`; `GET
  /tables/{id}/settles/{settleId}/tickets?cursor=` pages 20 of the tickets
  whose points that settle recorded, each with every player's `deltaCents`.
  `GET /tables/{id}/standings?open=&mine=&cursor=` pages 20 standings, newest
  first: your own and those recorded with you as their host. `open=true` only
  those still for you to tick (yours as the host, not even, not your own);
  `mine=true` only your own.
  `PUT /standings/{id}/settled` `{settled}` (only the host it was recorded
  with). `GET /tables/{id}/balances` gives each member's `pointsCents`,
  `resultsCents`, `topUpsCents` and `topUpAvailableCents`.
- Dev `GET`/`PUT /me/invite-preferences` read or replace the caller's policy.
  All three settings are required: `friends`, `following` and `followers`
  (`request` or `closed` only).
  Defaults are friends `open`, following `request` and followers `closed`; updates cancel
  ineligible pending invitations. Dev invitation responses enforce current
  host, follow, block and preference rules; acceptance adds the member and a
  system chat message. Losing eligibility cancels a pending invitation
  permanently, and so does a decline once the pair blocks, unfollows or
  changes settings. Table member requests can create invitations. Create,
  add and accept enforce the membership limits (409 `table_limit` /
  `table_full`; for adds, `not_accepting` when the person is at their own
  limits and `not_added` when the table is full).
- Share links (domain rules, "Share links"): `POST /me/friend-links` and
  `POST /tables/{id}/invite-links` (the host only) answer 201 with the token,
  shown only then; `GET /share-links/{token}` says what it does;
  `POST /share-links/{token}/accept` uses it. None takes a retry key: making
  one again is another link, and accepting again answers the same.
- Dev follow/unfollow and block/unblock mutations use pair locking and the
  retry guard. Blocks remove follows and cancel pending and declined invitations in
  both directions. Blocked follow attempts return the same 404 as unavailable
  users, and frozen users remain followable. Unblocking does not restore
  relationships; chat window reads filter blocked text and GIF authors.
- Dev bet list and detail reads require a current player session and membership
  in the non-archived table. Active reads expose only the caller's participation
  and selection plus the aggregate pick count (leaves in the exit window stay
  counted until lock); locked reads reveal picks. An Active pick bet's read
  carries `leaveUntil` (10 s after `locksAt`), and `DELETE /bets/{id}/pick`
  works until then. Current
  pick storage is plaintext and accessible to an operator with infrastructure access.
- HTTP idempotency has a draft minimum 24-hour per-user guarantee, independent
  of event-consumer markers. The dev invite-preference PUT,
  feedback POST, invitation response
  POST, follow/block POST/DELETE, chat POST, last-read PUT
  member-permission PUT, host PUT/DELETE, bet proposal,
  pick/clear and result POSTs, and the starting-points, top-up, Settle table
  and Settled writes implement it
  using a PostgreSQL transaction, keyed fingerprints and bodyless 201 or 204
  outcomes, plus a resource reference for the original chat-creation response.
  The guard checks the current account and session before
  replay and fails closed if its key changes. Records are deleted after 7 days
  (`common.IdempotencyCleanup`); account-deletion behavior, response retention
  for other operations, and key rotation/recovery are not designed. Other
  mutations do not have this protection. After the guarantee, clients must
  reconcile state instead of retrying an uncertain operation blindly. The
  frontend keeps an uncertain action's key in per-user local storage, shared by
  the browser's tabs, and refuses to retry it after 23 hours; other devices
  reconcile from reads.
- Bet outcome resolution (`SETTLED`) is distinct from a result being in a
  standing (`resultFinal`), after which the host can't override it.
- Dev table deletion snapshots members, cancels
  pending invitations and retains a read-only chat archive for those members
  for 90 days; afterwards the archive is hidden but its data remains. It's
  refused while any bet is Active or Pending (409 `table_archive_open_bets`)
  and records a final standing for every member.
- Realtime: STOMP at `/ws` with per-user destinations
  `/user/queue/tables/{id}`, `/user/queue/tables/{id}/bets`,
  `/user/queue/tables/{id}/chat`, `/user/queue/me`
  and `/user/queue/ticker`. There is no replay or gap detection; clients
  refetch on (re)connect.

- `GET /tables` orders by the later of `lastBetAt` and `joinedAt` (index
  `bets_table_created_idx`), and the client sorts the same way. The list
  is refetched when you open a page or your memberships change, not on every
  bet, so the order doesn't shift while you look at it.

- `GET /me/bets?q=` narrows the Tickets list to bets whose question, or a
  player's username, contains the text (case ignored; `%`, `_` and `\` match
  themselves). It pages with the same cursor as the unsearched list, combines
  with `status` and `tableId`, treats a blank `q` as none, and refuses more
  than 100 characters with a 400.

- `GET /bets/{id}/live` (same access as the bet; 404 for U2Pick): what a
  sports bet's mode follows, when proposed, at lock and now, with the game's
  score and clock. The proposal and lock transactions snapshot those numbers
  into `bets.baseline` (`{"proposed": {...}, "locked": {...}}`, keyed
  `combined`, `margin`, `player:<id>`, `home_big`, `home_small`, `away_big`,
  `away_small`), and resolving or washing the bet adds `result` and
  `resultGame` (the score and clock then); `BetLiveStats` reads them back,
  with the current values until the bet is `closed`.

- Jackblack (domain rules, "Jackblack"): `POST /tables/{id}/bets` with
  `{modeId: "jackblack", wagerCents, durationSec, rules}` proposes
  (the wager is the ante, the duration the join window; the proposer is the
  first player; rules outside their limits are 400; a worst case past your
  free points at the table is 409 `not_enough_points`). Hold'em proposes the same way
  with `modeId: "holdem"` (the wager is the big blind).

- Card games share one surface, served by the bet's mode (`CardGameController`
  dispatching through `CardGameModes`): `PUT`/`DELETE /bets/{id}/game/seat`
  join or leave while the join window is open (no body). `POST
  /bets/{id}/game/actions` takes the mode's move: Jackblack's `hit`, `stand`,
  `double`, `split` or `deal` (the round's dealer's one button); Hold'em's
  `fold`, `check`, `call`, `raise` with `amount`, `all_in`, or a pre-move. A
  move the mode doesn't know is 400; a tap after the timer ran out is
  ignored, and anything the game doesn't allow is 409 `jackblack_refused` or
  `holdem_refused` with the reason. `GET /bets/{id}/game` is the game for
  table members, its `mode` saying which (Jackblack: every seat's cards for
  everyone, whose turn it is, no shoe, the hole card `"??"` until it's
  turned; Hold'em: only your own hole cards until a showdown), plus your
  buttons as `moves` (`yourMove`, and each option's `action`, whether it's
  `enabled`, and what it needs: a call's `amount`, a raise's `min`/`max`, a
  pre-move's `armed`, the wording in `as`), so the client never works out
  whose turn it is or what's allowed. `PUT /bets/{id}/pick` on a card game
  is 400.

- `EndpointCoverageTest` keeps the contract honest: every served endpoint is
  in `openapi.yaml`, and every operation there is served. Dev-only `/dev/**` endpoints may
  be absent in tests, and the developer docs (`/docs`) are outside the
  contract.
- `GET /tables/{id}/members?q=&cursor=`: members of one of your tables whose
  username contains `q`, by username, 50 at a time (404 for non-members).
  Creating tables (10 an hour), adding members (30 calls an hour) and member
  search (60 a minute) are rate limited per account.
