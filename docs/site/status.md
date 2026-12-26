# Project status

What's built today, not the intended final product. The
<a href="/docs/source/openapi.yaml" download>OpenAPI file</a> includes both implemented and
planned operations, so it isn't an inventory of what exists.

## Available

Everything here runs in dev, and in the production stack locally; the production server isn't set up yet.

**Accounts and social**

- HttpOnly cookie sessions with CSRF and same-origin checks. Chat, bets, search, follows, feedback, reports, tables and
  realtime subscriptions are rate limited, and every write counts toward a
  120-a-minute ceiling per account, every read toward 1,200. Request bodies
  over 128 KB are refused. Limit counters live in an unlogged PostgreSQL
  table; there is no Redis.
- Google is the only sign-in; nobody has a password. Continue with
  Google, then a first-visit `/welcome` page to pick a username and confirm
  18+ and the Terms; 30-day player sessions renewed while used, 12-hour admin
  sessions, admins by verified email on the server's list
  ([Backend](/backend#google-sign-in)). Draft Terms and Privacy Policy pages
  are at `/terms` and `/privacy`, awaiting legal review. Without a Google
  client, dev's Continue with Google button signs in the demo admin, and the admin portal's Sign in as switches to any player (see
  [Demo world](/demo-data)). Admins sign in with Google too, and can delete a
  player outright (their open bets wash).
- Two modes, dev and prod, read from the backend's profile and served at
  `GET /config` (see [Architecture](/architecture#two-modes-dev-and-prod)).
- The production stack ([Production](/production)): Caddy with Let's Encrypt,
  an enforced Content-Security-Policy, HSTS and the `www` redirect; a startup
  check that refuses missing or unsafe settings; nightly dumps with a restore
  check and an upload to a bucket; log rotation and memory caps. Tested
  locally; the server, DNS, Google client and bucket aren't set up yet.
- Profile (username, color) and invite preferences.
- Starting points per table (domain rules, "Starting points"): the host sets
  them when creating the table and can change them; everyone's points are
  shown at the table, and nobody can risk more than they have free there.
- Follows, blocks, user search and lookup.
- Share links for one person, for 7 days: a friend link beside Sign out, and
  the host's table invite link in the Host tab (domain rules, "Share links").
- Slurs and hate speech are refused in chat, polls, U2Pick questions and
  options, table names and usernames (swearing and trash talk are fine; see
  the domain rules, "Abusive language filter").
- Reports go to an admin moderation queue (one open report per person;
  reporting again updates it). Admins dismiss or strike them;
  three strikes freeze the account (signed out, can't sign in).
- Account deletion once none of your bets is Active or Pending (standings
  stay, under "Deleted user"). Host recovery: the oldest active
  member takes over, or the table is archived.

**Tables and chat**

- Create (names up to 14 characters), edit, delete (with a 90-day read-only
  chat archive).
- Members, invitations, one host per table (handed over with a confirm, or to
  the most senior player when the host leaves), Leave table, per-member permissions (bets, texts,
  reactions, GIFs, polls), betting settings and the
  polls switch.
- Membership limits: 100 tables per account, 500 members per table, 100
  waiting requests, and requests that expire after 30 days.
- Chat: paged history, text and GIFs, polls (the host can turn them off per
  table or per member), reactions, unread position, bet and standings cards.

**Betting and points**

- U2Pick: propose, pick, lock after the deadline and its 10-second exit
  window (the lock worker), call the result or wash.
- The bet box: type a bet in the Propose sheet's Type a bet tab and it lands on the
  Preview or the mode's setup, filled in. Code reads it first (names, bet
  phrases, numbers; a name typed alone is a bet), and Jev and DeepSeek
  through OpenRouter read what code can't, with the server checking every
  result ([Bet box](/reference/domain-rules#bet-box)).
  Every typed bet goes to the bet entry log, which admins mark and export as
  eval cases.
- Suggested bets: the Propose sheet opens on **For you** (beside **Type a
  bet** and **U2Pick**, whose back leads to every mode), with the card games
  pinned on top, then the table's
  suggested sports bets and card games as ready-to-send tickets, ordered by
  each table's own learned weights on what it bets on (starting from
  hand-set ones), with League, Game and Mode
  filters. A ticket's arrow opens it on Preview to send (wager and window
  editable on the ticket)
  ([Suggested bets](/reference/domain-rules#suggested-bets)). Thumbs up and
  down on every bet you're in, in its ticket footer; the admin's Bet log tab
  shows For you's numbers (scrolls to send first).
- Sports modes on NBA and NFL games, before or during a game: the score modes
  (Spreads, Totals), the player modes (Player Props, King Of The Hill, each
  player with their own stat and target), Next Score (which team scores next and how: NFL
  touchdown or field goal, NBA 3 or 2) and Predict Drive (how the next NFL
  drive ends, on plans with play-by-play). They settle from the feed (most 20
  minutes after Final, King Of The Hill, Next Score and Predict Drive as soon as it's
  decided), and the host can wash or set a result until it's in a standing.
- Jackblack (replaced Blackjack): everyone who joins deals once,
  in a random order, and banks that round against the rest. Players act in
  turn from the dealer's left, as at a card table, each move dealt at once with its
  own timer; the round's dealer flips, hits and stands with one button, and each
  player's worst case is held against their free points. The host chooses who
  can propose it; the proposer sets the rules, splitting (once a round) on or
  off among them. Every seat's
  cards are face up for everyone. It's played on its ticket or from the
  table's felt, which shows the dealer's hand and the hand being played in
  the middle, your own hand above your seat, everyone else's total, and each
  result (see the domain rules, "Jackblack").
- Hold'em: no-limit Texas hold'em, one hand per player, everyone on a fresh 10-big-blind stack every hand, a turn timer,
  server-side pre-moves, and a shuffle audit revealed once the game is over.
  The proposer sets the players range; the host can turn it off for members (see
  the domain rules, "Hold'em"). A finished card game offers "Run it back":
  the same game again with the default 1-minute join window.
- Splitting the pot: winners split the losers' pot and leftover cents go to winners at
  random. Every mode follows the fairness rule (domain rules, "Fairness").
- Wash triggers at lock (nobody picked, everyone on one option, a line or
  target already reached) and at resolution (nobody picked the winner, ties,
  pushes, a player who didn't play), listed in the domain rules.
- Ledger, top-ups and standings: the host tops up a player who is down
  (never themselves), taps Settle table to record everyone's standing on one
  chat card and put them back at the start, and ticks Settled for each player
  once they've gone over the result. Leaving, removal and table deletion record
  standings too. Points are only a score, and the copy says down, up, even,
  Top up, Settle table and Settled.

**Sports data**

- The BallDontLie NBA and NFL feed on GOAT, polled by one budgeted scheduler:
  games, game history and a fetch log, players and per-game player stats with
  history (live NBA stats from box scores every 5 s), play-by-play with
  revisions, consensus spread, total and prop line history, injury reports, a
  current-season backfill, the live ticker (cached in memory), and
  raw-response recordings for replay (see [Player stats](/player-stats)).
  Nothing user-facing reads plays, lines or injuries yet (Phase 2).
- Dev sports data: live-edited scenario files (scores, stats, plays, lines,
  injury tags) and recorded chunks (full NBA and NFL games with live player
  stats), played as DEV games from the Dev page (see
  [Dev sports data](/dev-sports-data)).

**Delivery**

- Committed events over PostgreSQL `NOTIFY` and a STOMP/WebSocket gateway. Members get
  table, bet and chat feeds, everyone gets personal and ticker feeds, and every delivery rechecks the session and membership. Table
  messages are coalesced to about one a second per feed, and Home hears every
  table on the personal feed ([ADR 0006](/adr/0006-realtime-fan-out)).
- Bet lists across tables read one page per table, so their cost doesn't
  grow with history, and unchanged reads come back as `304` with no body
  ([ADR 0007](/adr/0007-home-feed-reads)). A repeatable
  load seed and measurement at the limits: [Performance](/performance).

**Demo world (dev)**

- 250 demo users (including the 50-person Mosh Pit crowd) with play-style
  profiles, played by bots through the real services, Jackblack and Hold'em included. newbie, intermediate and pro are seeded with friends, tables,
  blocks and history, the admin with open reports and feedback. Demo games are always
  live, and the Dev page has a Reset (see [Demo world](/demo-data)).

**Frontend**

- Every feature above, organized by feature folder (see [Frontend](/frontend)).
  Home with table and request cards and a Tickets column, sidebar tables and
  requests, the felt table
  page with chat, Peers and Host panels, the proposal sheet, the game page
  (tap a game in the score strip, pick a table, propose on it), a Tickets page
  (where every ticket lives, with server-side search),
  Friends, profiles, Preferences, the guide with
  feedback, and the admin workspace: player audits with a logged audit
  trail, moderation and a feedback inbox, the bet entry log, API and browser
  performance over 7 days, and a sports data explorer (see
  [Admin dashboard](/admin)).
- Actions whose outcome is unknown keep their retry key in the browser, so
  they can be retried safely.
- The server words every error (`{code, message}`, shown as is), says who can
  join or start a rematch (`viewerCanJoin`, `viewerCanRematch`), and serves
  every proposal limit, default and card-game worst case (`GET /modes`,
  `GET /modes/{mode}/quote`). The client's API types are generated from the
  OpenAPI file and checked against its response schemas.

## Not yet available

- Quick Picks: one table's bets copied to other tables (on the
  [roadmap](/roadmap)).
- The release workflow on GitHub Actions, an uptime check and hosted
  observability (the MVP milestone, with more security hardening; see
  [Production](/production) and the [roadmap](/roadmap)).
- Usage metrics for the admin (the Traction milestone).

Picks are stored in plaintext; operators may not read hidden picks or cards
([Production](/production), "Operator access"). The [roadmap](/roadmap) tracks what's next.
