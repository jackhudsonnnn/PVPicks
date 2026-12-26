# Frontend

The app (`src/app/app.tsx`) is the same in every mode; it asks the backend
which one it's in (`GET /config`, below). From 1100px wide (the `nav` breakpoint) a sidebar holds Tickets, Friends, Home, Guide and
Preferences and your tables and table requests (below), with no overall points total anywhere (owner decision, 2026-12-12); narrower screens get the score strip over a top bar (none on a table page)
and a bottom tab bar. It is the only app: every route renders it, and the
route files only supply paths and page metadata. The design came from an
earlier prototype (git tag `prototype-ui`).

- **Share links** (`social/share-links.tsx`; domain rules, "Share links"):
  the share button left of Sign out, on every page but a table's, copies a
  friend link; the one at the top of the Host tab copies a table invite link.
  A toast says it works for one person and until when; if the browser won't
  copy, the toast shows the link instead. `/invite/<token>` keeps the token in
  the browser and goes Home (`social/opened-link.ts`), where a popup says what
  the link does once someone is signed in. Someone new sends it with their
  request to join, so its 7 days start again when they're let in.
- **Sidebar tables and requests** (`tables/components/sidebar-tables.tsx`):
  - The sidebar always has a **My tables** / **Requests** switch. Tables go
    by most recent bet, requests newest first.
  - On Home, which already shows your tables, My tables is off, so it shows
    Requests (and nothing at all when none are waiting). Elsewhere, Requests
    is off while none are waiting.
  - Table and request rows are the same height (a request shows the table
    and who sent it on one line), and only the list scrolls, so switching
    lists never moves the header or the points box.
  - Long lists mount 20 rows at a time and add more as you scroll.
  - A request opens the same accept-or-decline dialog as Home's cards, and
    accepting opens the table.
  - Requests exist only while someone's invite preference for you is
    Request; Open adds you directly and Closed refuses.
  - The order follows the last fetch of the list (opening a page, joining or
    leaving a table, a reconnect), not each new bet, so rows don't jump
    around while you look at them.
  - Answers use their own retry key (`useInviteActions`), separate from
    follows, blocks and reports.

- **Signing in:** the sign-in page asks the backend's mode (`GET /config`,
  `lib/app-mode.ts`). With `googleSignIn` on, it shows one Continue with Google
  button that loads `/api/auth/oauth2/google` (a full page load); Google sends
  the browser back signed in, or to `/welcome` (`auth/welcome.tsx`), where a
  new person picks a username and ticks the 18+ and Terms box, or reads why
  sign-in failed (both from `GET /auth/google/pending`). Admins sign in the
  same way, at `/` or `/admin`. Otherwise, in dev (with the demo on) the same
  button (`auth/google-button.tsx`) is a stand-in that signs in the demo admin;
  the admin's player cards then have Sign in as. A backend with neither says
  sign-in isn't set up. While the backend is
  unreachable (a restart, say), it keeps checking the mode every 3 seconds and
  shows the right sign-in when it answers. Every sign-in starts on Home, whatever URL the
  last session left open, so a different account never lands on someone
  else's page. Signing out, an expired session and a demo reset all return to
  sign-in.

- **Home:** a greeting ("Sunday slate / Hey, name"), then **Tables**
  (`tables/components/table-cards.tsx`).
  - Below 1024px the cards are one sideways row that snaps the nearest card
    to the center. It opens centered on your most recent table.
  - Without the sidebar (below 1100px), table requests (invitations that
    need your answer) sit to the left of your tables, in yellow: the newest
    right next to them, older ones further left. "theo_r wants you at this
    table. Accept?" opens a dialog to accept or decline, and accepting opens
    the table. Answering or loading requests on the left keeps the card
    you're looking at in place. With the sidebar, requests are there instead,
    not on Home.
  - Your tables go by most recent bet (or when you joined, if that's later).
    Each card has its icon, a Host badge if you host, the latest chat message
    (live), and avatars for the first members plus "+N" for the rest. A table
    where you have a pick in an open bet shows green ("in play", from
    `GET /me/bets?status=ACTIVE`).
  - Both lists mount 20 cards at a time and add more as you scroll toward
    their ends (up to 100 of each; see the membership limits in the
    [domain rules](/reference/domain-rules#membership-limits)).
  - On desktop the cards stack as rows in a scrolling box, and a Tickets
    column sits beside them in a scrolling box of the same height. Both
    boxes have transparent backgrounds. It lists every bet at your tables: live first,
    then pending, resolved and washed, newest first within each. It loads
    more as you scroll, and "All tickets" opens the Tickets page. Below
    1024px, **Tickets** sits below the table row, as part of the page
    rather than a box of its own (the page scrolls).
  - "New table" opens a dialog: a name of up to 14 characters, an icon, and
    people who follow you.
  - A newcomer (no friends, no tables and no tickets, once all three have
    loaded) gets **Add friends first** from "New table" and "All tickets"
    instead: a dialog explaining that P2Picks is played with friends, with a
    Find friends button to the Friends page (`components/find-friends-dialog.tsx`,
    `tables/newcomer.ts`).
  - Below the row are deleted tables whose chat you can still read for 90
    days (read-only, at `/archives/<id>`).
- **Friends:** **My network**, your people in tabs
  (`social/friends.tsx`), each newest first and without counts: **Find**
  (username search from 3 characters, sent once typing pauses for 500 ms; the tab it opens on), **Followers** (everyone who follows
  you: follow someone back to be friends), **Following** and **Blocked**.
  Friends are people in both Followers and Following, so there's no separate
  Friends tab. The tab names say what each list is (no line under them).
  Every list, search results
  included, is a sideways row of fixed-size cards,
  mounting 20 at a time as you scroll. A card shows the person and what they
  are to you, with full-width Follow or Unfollow and Block or Unblock
  buttons. Follow happens at once (it's easy to undo); Unfollow, Block and
  Unblock ask to confirm. Block uses the same confirm as chat and profiles,
  which adds "You're both at N tables. Their chat is hidden there; bets and
  points go on." when you share tables (the server sends N). The host can only add people who follow them, one
  at a time or all friends or all followers at once (each asking to confirm),
  and each person's invite preferences decide whether they join right away or
  get an invitation.
- **Table page:** the felt shows the focused bet live instead of ticket
  previews (owner decision, 2026-12-06; `tables/components/felt.tsx`,
  `bets/components/felt-bet.tsx`: the bet's hero, then its mode's stage from `mode-views.tsx`). The page has no header bar, and on a phone
  no app top bar either (owner decision, 2026-12-08): only the score strip
  and the view tabs (Table, Chat, Peers, Host or About, below the `split`
  width) sit above the felt, and the table's name is the page's heading for
  screen readers only.
  The felt fills the space it has: a long
  stadium on a phone, a wide one on a desktop, with up to ten seats spread
  evenly along its edge (`seatPosition`). Above it, a rail of the open bets
  scrolls sideways (U2Pick and sports bets by their question, card games by
  name, plus the proposer when two chips share a title, "Jackblack, Ann",
  with the pick clock or Live), newest first and never reordered, even
  when a bet changes status (owner decision, 2026-12-08), with a dot on bets
  waiting on you (a pick to make, a result you can call, your move;
  `bets/needs-you.ts`); a locked bet you're not in and can't call is dimmed
  in place (`onlyWatching`; owner decision, 2026-12-14: everyone still sees
  every bet, since others call them and watching is part of the fun); tap a
  chip or swipe the middle to switch. A new bet
  joins at the start without shifting a rail you've scrolled. Search, at the
  rail's start, opens over the whole rail ("Search modes, status, peers,
  etc", sliding out from the search button over the rail without moving the
  felt, closed by its back caret, Escape or a tap anywhere outside it): it matches the table's active
  and pending tickets by mode, question, status words (open, live, …), 4fun
  and the names of who's in (from the people already loaded), and lists them
  in a dropdown over the felt with column headers, Proposer, Description and
  Status (the pick clock, or Live), and no mode icons, grouped under Open (bets
  still open that you can join or are in), Yours (locked ones you're in or can
  call) and Watching (the rest, dimmed), each newest first and empty groups
  left out (`searchGroup`; owner decision, 2026-12-14: the rail itself stays
  newest first); Enter or picking one puts it on the felt. The felt's bet
  stays put while others come and go (`tables/felt-focus.ts`,
  `useFeltFocus`): with one bet it's that one; the bet you were on is
  remembered per table on this device and shown again when you come back if
  it's still open or live; a bet you propose (from any device) is brought to
  the felt, at the start of the rail; anything else goes to `feltStart`: the
  newest bet you can join, else one you're in, else one you can call, else
  the newest (owner decision, 2026-12-14; from the server's `viewerCanJoin`,
  `participantIds` and `viewerCanCall`). The
  middle's header is the mode's icon beside two lines, the mode name and,
  in the brand color, the wager (or 4fun); a card game's rules instead:
  Jackblack "1.00 point ante", with "Doubling Down: On" (or Off) as its
  big line where a pick bet's question goes; Hold'em "10.00 point stack,
  1.00/0.50 point BB/LB" (owner decisions, 2026-12-09). The focused bet's players are seated
  from the moment they join (you sit if you're in, or while you can still
  join, at the bottom, faded with a dashed ring; with no bet, everyone
  at the table). A seat is a picture and a name, with nothing under it; what
  it shows about the focused bet comes from the mode as data
  (`bets/seat-marks.ts`, `useSeatMarks`; owner decisions, 2026-12-08 and
  2026-12-09), drawn the same way for every mode. U2Pick and sports bets show
  no picks while the bet is open; once it locks, each player's side is a tag
  under their name, and the winners get a short win glow once it resolves. Card
  games show a turn ring that drains toward the player's deadline, a "D" on
  the round's dealer (Jackblack) or the button (Hold'em), a dimmed seat when
  that player is out of the hand (folded, or every hand bust), what they have
  in (Hold'em's points this betting round, as a chip under their name, or just "All in", which is always the whole stack;
  Jackblack's only once a double or the split puts it above the wager, since
  everyone's wager is the same, as a "2x"-style pill under the name beside
  the seat's totals ("20, 19" for a split), yours beside your picture), and each hand's or round's result,
  then the game's, rising from the seat as +/− and fading. Motion (owner
  decision, 2026-12-09; none with reduced motion): cards that arrive slide in
  one after another and face-down cards turn over (`CardRow`; only changes
  after the felt opens, never a bet you switch to), a pill or chip pops when it
  changes, a stack of chips slides from the
  middle to each winner at a result, and Jackblack's acting hand slides
  across as the turn passes, in the room kept for it. Your own cards
  (owner decisions, 2026-12-09) sit on the felt just above your seat (a
  spectator's bottom seat keeps its showdown cards beside it), fanned once a hand has three or more cards: your
  Jackblack hands, split hands side by side, each total as a badge on its
  hand's last card (while a split is being played, the hand in play glows
  and the other dims, here, in the middle and on the ticket alike:
  `playingHand`/`splitHandLook`; owner decision, 2026-12-14), and your Hold'em hole cards with your best hand under
  them. Your chip, "2x" pill and tag sit under your name, as everyone's do
  (owner decision, 2026-12-19). On a felt below the full look (Sizes, below)
  your cards sit to the right of your picture instead; that depends on the
  screen, never the game, so nothing moves mid-hand. Every seat's name pill
  is faded, so chips and cards that overlap it stay readable; a folded seat's
  is faded once, with the rest of the seat. Nobody else's Hold'em cards show
  until a showdown, when everyone still in shows under their name; a folded
  seat dims with "Fold" under it, and "All in" marks a seat that's all in.
  Jackblack shows everyone else's totals under their names (a split's two,
  side by side). The middle of a Jackblack felt shows the dealer's hand,
  always, with its hole card face down until the flip, and under it the hand
  being played, with whose it is and its total (a split's other hand
  dimmed, the one in play glowing); on your own turn your hand is the one at your seat, over your
  buttons, and the hand's room in the middle stays empty, so the dealer's hand
  never moves (`bets/components/jackblack/jackblack-stage.tsx`, `JackblackStage`). The
  felt is one size in every mode and state (owner decision, 2026-12-08): the
  rail, the bottom seat's name and the bottom row are always kept, and what
  hangs below a seat's name sits outside its layout, so nothing appearing or
  disappearing moves it. The P2Picks "P2" mark is stitched small into the
  cloth near the top (`components/brand-mark.tsx`, the same glyph as the Home
  tab), and "P2PICKS" in the top left's wordmark type near the bottom (owner
  decision, 2026-12-09; under the mark it ran into longer questions): a
  faint thread fill and a fine running stitch round each edge, under
  whatever sits over it. On a Pro Max-size phone (a felt 330–480px wide, at
  the full look) the middle's header and Jackblack's hands are a size bigger;
  standard phones keep the normal size, and desktops already draw it bigger. The middle shows the bet: its question, three lines at most on a phone's
  full look and two otherwise (a longer one is set smaller, down to 10px, until
  it fits; `BetHero`), with a circled i after its last word
  that opens the bet's Details, as on a ticket; after the mode's name when there's
  no question, as in Hold'em;
  for a sports bet the game's scoreboard on one line ("108 DAL  6:24  BOS
  109", the names by the clock: a thin panel whose scores scale with the middle's height, so a
  shorter phone's board leaves room for the question; only a line of text at
  the tight look; the clock red while live), a sports bet's live numbers
  in its mode's own widget (a player prop's player and bar, Spreads' arrows:
  the same as the ticket's) from the moment it opens (except at the tight
  look while it's open, where the sides need the room), a pick bet's sides
  inside a border that drains toward lock (see below), then your stake, then the result and how you
  came out. Under the
  felt sit the table's two actions: Bet, which starts one (disabled, with
  the reason as its hint, when you can't), and Open ticket, which goes to the
  focused bet's ticket on the Tickets page (that table's tickets, the bet's
  status tab, scrolled to it), where every mode is picked, called, overridden
  or played. The table has no ticket of its own. While
  you're playing a card game, its buttons take that row on a strip of the
  table's rail, with New Bet as a + icon at the start and the ticket as a green
  icon at the end: Jackblack's Hit /
  Stand / Double / Split on your turn and the dealer's button, Hold'em's Fold
  / Check or Call / Raise on your turn and its pre-moves while you wait;
  Raise slides the amount up above the row (quick sizes, slider, confirm, X).
  They're the ticket's own buttons from the same decision
  (`bets/components/card-game/game-controls.tsx`: `useGameControls` serves the
  ticket, `useFeltGameControls` keeps the in-game row for the felt when one of
  its buttons is yours to tap now, and for a finished game's Run it back or
  the rematch you're in, between New Bet and Open ticket), on the same game
  cache and the same intents.
  The buttons are exactly the server's `moves` (`card-game/game-moves.tsx`,
  `GameMoves`): the client never works out whose turn it is or what a hand
  allows. While you
  can still join a focused card game it reads Join bet instead (`bets/join.ts`,
  `useCanJoin`: the bet's `viewerCanJoin` from the server, while its window's
  countdown still runs), which takes your seat right away. A pick bet has no
  Join button: you join by picking a side on the felt (owner decision,
  2026-12-14).
  While picks are open, a pick bet's sides sit on the felt under the
  scoreboard, inside the pick window: a border that empties counter-clockwise
  back toward its clock, which sits in a gap in the bottom edge, and turns red
  in the last seconds (`bet-window.tsx`, `widgets/drain-frame.tsx`; owner
  decisions, 2026-12-12 and 2026-12-14). It adds no height, so it shows at every felt size. The sides
  are buttons while you can join it or are in it (picked, or cleared your pick) (owner decision, 2026-12-09; `PickStage`, `onPick` from
  `table-page.tsx`). Tapping one asks to confirm it right over the felt, with
  the ticket's own confirmation (`PickConfirm`) and without opening the
  ticket. Tapping your side again clears it at once, as on the ticket. A pick
  or clear shows the moment it's sent (`withSentPick`; see "Showing changes at
  once"); if the server refuses it, its message shows and
  the old pick comes back. Spectators and players whose betting is off see the
  sides read-only inside the same border. Once picks close, the border and
  the ticket's clock and fuse count down the [exit
  window](/reference/domain-rules#exit-window) (`leaveUntil`,
  `exitSecondsLeft`): only your own side stays a button, and tapping it
  leaves the bet ("Tap your pick to leave" on the felt, "Picks are closed. Tap
  your pick to leave the bet." on the ticket).
  The felt has three looks, picked from its own height (Sizes, below). At
  the compact look the mode and wager share
  a row, progress bars take one row each ("label, bar, 5 / 6"), Spreads'
  chips drop "Covering", choices get shorter, and a locked pick under a seat
  is cut shorter. At
  the tight look, on top of that, seats are smaller, a pick bet seats eight
  (a card game keeps every player's seat), picks under the seats are left
  off (the win glow still shows who won).
  The sides never take more than three lines (`choiceColumns`): 4 to 6 sit
  two across (an odd last one spans both), 2 sit side by side, and 3 share
  one row when they're short or stack one per line otherwise. A side too long
  for its button is cut short with "…"; the confirm shows it whole.
  A finished
  bet stays on the felt for 8 seconds (a card game 20) for its result, then
  leaves even if it's the one shown, and the felt goes to the start
  (`openBets`). A bet in a profile brings the bet to the front of
  the felt when it's still there, and otherwise goes to its ticket on the
  Tickets page.
  With more people than
  seats (ten, or eight at a pick bet on a tight felt), the last seat is "+N others": it opens the focused bet's Details
  when the felt shows that ticket's players, otherwise a list of who didn't
  fit (`others-dialog.tsx`). The felt and the Peers tab are independent.
  Tapping a seat, or a player's picture in Details or the others list, opens
  their profile: their record and bets at this table, and Follow (Follow
  back when they follow you; Unfollow asks to confirm), Report and Block, so
  friends can be added right from a table. A side panel beside the felt from 1455px wide (the `split`
  breakpoint; tabs below that, where both get crowded) holds Chat, Peers (everyone's points at
  the table, colored against the starting points; a name opens the profile,
  the points open a what-if dialog that lists that member's tickets in play
  with a "Win?" checkbox each, plus All win and All lose) and Host (or About
  for members). The Host tab starts with a share button that copies a table
  invite link, then **Settle**
  (`tables/components/host-settle.tsx`): the starting points with a field to
  change them, each player's points and result since their last standing
  with **Top up** where the server's `topUpAvailableCents` says they're down,
  **Settle table** (after a confirm), and **Not settled yet**: standings
  without a tick, newest first, each with its Settled checkbox. Then members,
  permissions and table settings. About starts with **Points**: the starting
  points, your points and **Your results here** (your standings at the table,
  with their Settled state, `GET /tables/{id}/standings?mine=true`). A table has one host
  (owner decision, 2026-12-13): a member's popup in the Host panel has Make
  host, which asks to confirm before handing the role over
  (`host-members.tsx`), and both panels end with Leave table
  (`host-table-settings.tsx`, `LeaveTableSection`); while your bets there
  are open the server refuses it and its message shows. The host's confirm
  names who takes over from the server's `nextHostId`, and a host nobody
  could replace is told to delete the table instead. A table can
  have up to 500 people, so Peers, the members list and the followers to add
  mount 20 rows at a time as you scroll. A Peers search asks the server for
  members whose username matches (`GET /tables/{id}/members?q=`), 50 at a
  time, so only those rows load. The page loads only the table's live bets
  (Active, Pending and the newest 30 results since the table was last settled); older
  ones load when opened. The Host panel's
  "Allowed bet types" row (`tables/components/bet-types-setting.tsx`) is one
  switch over U2Pick, each sports mode, each league and the two card games,
  collapsed by default with each one's own switch inside. They limit members
  only; the host can always propose anything. The group switch turns them all on
  or off in one change, and sits in the middle ("mixed") when only some are on. The proposal sheet and the game page
  grey out what you can't propose, with the reason the server sends on every
  table read (`betting`: `pickReason`, `proposeReason`, and each mode and
  league); the client never works these rules out itself. Once a bet locks, a
  ticket you're in shows "If you win" in its footer instead of the pot: the
  same "+N" as the felt's stake line (below), from `viewerIfWin`. Before
  lock, or with nothing riding, it shows how many are in. The pot
  (`potCents`) is in Details. Tapping a person
  shows their record at the table (computed by the server) and their bets
  there, newest first, a page at a time.
- **Tickets:** every bet at your tables as tickets, by status (Active,
  Pending, Resolved, Washed; it opens on Active), optionally for one table (a
  dropdown under the status tabs: full width on phones, at the right on wider
  screens), paged. A search box above the filter narrows the open tab to
  tickets whose question or a player's username contains the text (`q` on
  `GET /me/bets`, searched on the server and paged like the rest; "No tickets
  match." when nothing does). `?table=` sets the table filter; `?bet=` (the
  felt's Open ticket, or a bet in a profile) opens that ticket's
  tab (`?status=`, or the bet's status read from the server when the link
  doesn't say), scrolls to the ticket and highlights it for a moment, reading
  up to five more pages to find it. A ticket's table name links to its table
  with that bet on the felt (`?bet=<id>`, if it's still on the felt). Scrolled away from the top, the list holds still
  (`bets/held-feed.ts`): new tickets aren't slotted in above you (which would
  shift everything and reflow the two columns), only counted in a pinned
  "↑ N new tickets" pill; they appear once you're back at the top, or when the
  pill scrolls you there. Tickets already shown keep updating in place, and
  ones that leave the tab stay until then. Until there's a bet at one of your tables
  (`GET /me/bets?limit=1` is empty), the Tickets entries in the sidebar and
  phone tab bar and a table's Tickets button are greyed out and don't link;
  the page itself still loads if you go to it directly. A status tab with no
  tickets (for the chosen table) is greyed out; if the one you're on empties
  (your last Active ticket locks), the page moves to the next tab with
  tickets, or the previous one if none follow (`features/bets/ticket-tabs.ts`;
  one `limit=1` request per status). Tickets, Friends and How to play have no visible page
  title (each keeps a screen-reader heading). Right under the perforation, above the question, a ticket shows "Proposed by" with the
  proposer's avatar and name (opening their profile at that table,
  `?profile=<id>`); the time is in Details. The footer shows the table's emoji
  and name (linking to the table with this bet on the felt, as does the
  Table row in Details) beside the wager and the participants (the pot
  once it shows), on every ticket. While the server says you can vote
  (`viewerCanVote`), small thumbs up and down sit before the numbers
  (`thumb-vote.tsx`): a tap sets yours (`myVote`), a second tap clears it,
  and a refusal puts it back with the server's message. They aren't on the
  felt. While picks (or joins) are open, the clock
  beside the mode name rolls only the digits that change, turns red for the
  last 15 seconds and gives each of the last 10 a small beat, and the
  perforation doubles as a fuse: its lit dashes are the share of the pick
  window left, with a spark burning toward the left notch
  (`bets/components/countdown.tsx`). Clocks stop at 0:00 when time runs out
  rather than switching to a word. The reduced-motion setting keeps the
  colors and drops the movement.
- **Ticket Details** (`bets/components/bet-details.tsx`): the timeline, the
  Bet facts, then for sports bets **Live stats**: the game's score and clock,
  and each number the mode follows with what it was when the bet was
  proposed, at lock, and now, beside its line or target. Totals
  follows the combined score, Spreads the home margin, the player modes
  each player's stat (with position and team), and Next Score each team's
  touchdowns and field goals (`GET /bets/{id}/live`). It refetches when the
  realtime feed says the bet's game changed (`game.changed`, at most once
  every 2 s), and once a minute while the game is live in case a message was
  missed. Once the ticket is resolved or washed the
  section becomes **Result**: the server froze the numbers, score and clock
  when it was called (`closed`), "Now" becomes "Result", and it stops
  refreshing. Bets made before these snapshots show "–" for
  proposed and at lock.

- **Mode info** (owner decision, 2026-11-23): the setup form is controls
  plus the numbers that change with them (worst case, stack) and one-line
  switch states; every explanation lives in the mode's info, the (i) beside
  its name in the sheet's header, which swaps the setup for How it works, 2–3
  worked Examples (their own settings and results) and Good to know
  (`bets/components/mode-info.tsx`, content in `bets/mode-info.ts`). The
  Guide's Game modes cards open the same info in a dialog (`ModeInfoButton`).
- **Leagues** ([Leagues](/reference/domain-rules#leagues)): each mode card's
  pills are its leagues from `GET /modes`; `bets/leagues.ts` holds their
  labels and colors (sports orange, Custom blue, Card games red) and the bet
  box's League dropdown filters by the same lists.
- **Betting:** "+ New Bet" opens the proposal sheet (`propose-sheet.tsx`; a
  sports bet's state lives in `use-sports-draft.ts` and its form in
  `sports-setup.tsx`). Its first step has three tabs (`SegmentedTabs`, a
  dropdown when the labels don't fit): **For you**, **Type a bet** and
  **U2Pick**, opening on the first one offered, in that order (below). For
  you pins the card games the table can deal now (Jackblack, Hold'em) above
  the suggested tickets; each opens its setup.
  The (i) beside "Propose a bet" shows the open tab's few lines on what it's
  for (`start-info.tsx`; Type a bet's adds the server's five tips from
  `GET /bet-box`) in place of the list, with Back in the header and footer,
  as a mode's (i) shows its info. **Type a bet** holds the **bet box**
  (`bet-box.tsx`; the tab is hidden when `GET /bet-box`
  (`use-bet-box-info.ts`) says typing isn't available, and when the sheet
  opens for a game), with no card around it, so its row of league, game and
  mode dropdowns sits where For you's filters do (an outline of the same
  size holds its place while `GET /bet-box` loads). The two tabs share one
  League, Game and Mode (`use-propose-filters.ts`, back to Any when the sheet
  closes): a choice set in one shows in the other, each tab lists its own
  options (For you the server's; the bet box only what the table offers,
  the game from the ticker's games that can take bets) and still names a
  chosen one it doesn't list. A choice keeps the others consistent: a
  league drops a mode or game outside it, a game sets its league, and the
  game is off for Custom, Card games or a mode that isn't a sports one. Under the row: a one-line
  text box that grows as you type (Enter sends) with Send beside it, "Reading your bet…" while the server
  works, and its refusal under the box. A reading fills the form through a
  `ProposalSeed` (`proposal-seed.ts`, shared with Resend) and lands where the
  server says: the preview, or the setup with the fields to look at marked
  (`Section`'s `need`, read from `setup-needs.ts`), its notes as toasts (a
  newer reading clears them) and, for a close call, a switch row between the
  two readings. The sheet then reports what the player did once
  (`POST /tables/{id}/bet-box/{entryId}/next-step`): sent, edited (they
  clicked, typed or switched in the setup first) or backed out (back to the
  tabs, a new message, or the sheet closed). **For you** (`components/suggestions/`, state in `use-suggested-feed.ts`)
  shows the table's suggested bets as preview tickets (`preview-bet.ts`)
  with a send arrow in place of the status and wager and window chips in the
  footer, under League, Game and Mode filters (the server's choices); pages
  of 10 load near the end of the list, each opening of the sheet is a new
  feed session, the time each ticket is on screen goes out every 5 s
  (`POST …/suggestions/seen`); the ticket's choices are greyed out. The
  arrow (Preview bet, `preview-arrow.tsx`) and the pencil beside it (Edit
  bet) hand the ticket to the sheet as a `ProposalSeed` (`seedFromSuggestion`,
  with the chips' wager and window): on Preview (a card game once its quote
  is in) or its mode's setup, then Send, which carries the `suggestionId`
  while the mode is the suggestion's; Back returns to For you scrolled to
  that ticket. For you opens first unless its first page
  is empty (then Type a bet, or U2Pick without typing), and isn't offered
  on a resend, for a game, or where the player can't propose. **U2Pick**
  opens U2Pick's setup; its back arrow ("Back to modes") shows the mode list
  under the tabs, and choosing the tab again opens the setup again. With
  U2Pick off at the table (or opened for a game) the tab is the mode list:
  each card has its league pills and its level pill
  (Beginner, Medium or Advanced from `GET /modes`, `level-pill.tsx`, also
  in the mode's (i)). There: pick a mode, set up a U2Pick, set up a
  Jackblack game (its rules, each held to its minimum and maximum; no preview
  step), or pick one
  of today's games and set the terms: the line
  (score modes); the stat, one or two players from that game (listed with
  their position and current number: the stat's positions first, most
  relevant first, each by its current value (ties, as before kickoff, by season average),
  then everyone else under an "Other players" divider; NBA stats by value
  alone; `sports/roster-order.ts` `forStat`; each shows its season average
  when there is one, and a tag from their injury report: Out or Doubtful in
  red, Questionable or Probable muted; an injured player is never hidden) and the line or targets (player modes,
  `bets/components/player-setup.tsx`; King Of The Hill gives each player their
  own stat, player and target, in that order, and player 2's stat and target
  follow player 1's (the target kept above player 2's number) until they're
  changed; a stat of player 2's own gives them a target of their own in it, and
  new players or a new stat for player 1 make a following target follow
  again); and
  whether overtime counts. The server works the terms out
  (`GET /modes/{mode}/draft`, asked once the setup has stayed still for 0.3 s
  and every 15 s on a live game): the question and choices, what's wrong (shown
  under the form; Preview waits until the check is in), each number's Min, Max
  and step, how many players to pick, and a suggested line or target (the
  median sportsbook line while it's fresh, never a season average; the value
  carries a "Suggested" tag while you follow it). Without a suggestion the
  line reads "Set a line" and the slider waits at the server's `start` until
  you move it; the draft's `notes` ("No line for Steph Curry right now. Set
  the line yourself.") show as toasts, each once while it stays in the
  drafts (`use-sports-draft.ts`).
  Details' Live stats end with the server's "Suggested line" row
  (`liveStats.suggestedLine`: proposed, at lock, now or result; `signed` puts
  a + on a spread's) in the same three columns as the stats above it. The form keeps no copy of those rules (`sports-model.ts`
  only lists the games and snaps a slider value to the server's step). A line
  or target you haven't moved follows the suggestion; it can't be set at or
  below what's already happened (the Min is just above the players' current
  numbers, or a live game's combined score for a total), and one you set moves
  up if the game passes it, so nothing proposed washes at lock for being
  already decided; a "Now:" line shows the numbers. Lines step by a half point and targets by one (the step shows under − and +), in the shared slider widget
  (`ValueSlider`: the value large, the slider, then Min, −step, +step and Max,
  all tappable). Its Max is the ceiling: 399.5 for totals, about 600 for yard
  stats and 100 for other player stats. Then the wager (a slider, 0 to 10.00 in 0.10 steps; 0 reads "(4fun)" and sends a 4fun bet) and
  the pick window, Preview, send. Preview shows exactly what the bet's Details
  will show once it's sent (`BetDetailsBody`), without who's joined: for a
  sports bet its live stats as they stand now (`previewLiveStats` in
  `use-sports-draft.ts`, the server's rows; Next Score's totals only the
  server counts, so it has none). Details' joined section is titled
  "N Joined".
  An open or pending sports ticket shows its progress above the byline
  (`sports/sports-live.tsx`, the same live stats as Details): a bar toward the
  line or target, or Spreads' margin and who's covering, each mode's choice of
  widgets in `SPORTS_LIVE`: `LineBar` ("Label: number" in one line centred over
  the bar, a tick at the line, "N to go" or "There"; King Of The Hill gets one per player) or `CoverArrows`
  (Spreads: both sides as chips in scoreboard order, the covering one filled in, arrows
  pointing at it, more of them lit the safer the cover, and "TEAM needs N points to cover").
  Facts only, no pace projections (owner decision, 2026-12-09). The felt shows
  the same widgets under a locked sports bet's hero. On the felt, any locked
  bet you're in (not 4fun) also shows your stake (`StakeLine`): your side, and If you win:
  what comes back (your points plus your share, from the server's
  `viewerIfWin`) as one green "+N", or that it would wash.
  A pick bet's sides stay on the felt once it locks, where the pick window
  held them (owner decision, 2026-12-14): read-only, each with a corner badge
  of how many picked it (none at the tight look), your side outlined, and the
  winning side lit with a trophy once it's called (the others dim). That's the
  split the seats can't show when most of the table is in "+N others". A
  washed bet keeps the row when anyone had picked, above why it washed.
  On a pick or sports ticket, once picks lock (Pending, Resolved, Washed), the
  choices other than your pick and the winner are dashed and greyed out, like
  a For you ticket's, so it's plain they can't be tapped.
  **Resend** on a resolved or washed ticket (`resend-button.tsx`) opens its
  table's proposal sheet on the preview of the same terms (`?resend=<bet id>`),
  with the setup filled in behind it (a card game, which has no preview, opens
  on its filled-in setup). If the terms no longer work (the game stopped taking
  bets, a player left the roster), an error toast says so and the mode's setup
  starts over, empty. (A typed bet whose terms stop working instead stays on its
  setup, which shows the problem.) Anyone who may propose there can, and it's checked like
  any new bet when sent, so a line that's been passed is refused with the reason. Jackblack's form uses the same
  layout: its Game and Setup sections (`jackblack-setup.tsx`), then the same
  wager slider as the ante (with each player's worst case under it) and the
  same window tabs as the join window. The ranges, starting values, wager
  limits and pick windows all come from `GET /modes` (`useProposalOptions`),
  and the worst case from `GET /modes/{mode}/quote` (`useCardGameQuote`,
  asked 200 ms after the settings stop changing); a quote the server refuses
  shows its message under the form. On a
  ticket, tap a choice to pick (you confirm first), tap it again to clear it,
  and use "Call it" on a locked ticket if its settler rule allows you. Sports
  tickets show the game's score and settle from the feed; the host can override
  them (wash or set the result) until the table's points are settled.
  Jackblack and Hold'em are played on their tickets
  (`bets/components/jackblack/jackblack-ticket.tsx`, `holdem/holdem-ticket.tsx`),
  in every ticket's frame (`ticket-frame.tsx`) with a shared play area
  (`card-game/play-area.tsx`, owner decisions 2026-11-23: the regions, tiles,
  join button and timer ring both games use; cards are `widgets/playing-cards.tsx`; card faces, timers and
  result chips are in `bets/cards.ts`, and Details' sections, rows and shuffle
  audit in `details-parts.tsx`) that keeps the
  card the same height from the join window to the final standings. Under the
  title is the game's progress ("Round 2 / 7", "Hand 3 / 9"; 0 and a total from
  who's in while the join window is open), and, under the perforation like every ticket, the byline: Proposed by, then Resend (once it's finished) and Details (`ticket-byline.tsx`). The play area sits on
  the ticket's paper (every ticket takes light mode's colors in either theme,
  `.on-paper` in `styles.css`, so the widgets and move buttons it shares with
  the table's felt read on paper too), with only its table row on a small
  patch of the table's felt, so the white cards stand out (owner decisions,
  2026-12-09). Cards have white faces, black clubs and spades, red hearts and
  diamonds, and a thin dark edge with a shadow, so a fanned hand stays easy to
  read on paper. It has
  four fixed regions in every phase: the table (the shoe and the dealer's hand;
  the deck, board and pot), a row of people that scrolls sideways (who's in;
  in Jackblack every seat with its cards, live, for everyone (owner decision,
  2026-11-25), and in Hold'em every seat in table order with stack, position
  and To act / Folded / All in / Bet, your hand inside your own seat so it never
  scrolls away from you (owner decision, 2026-12-09), the player to
  act sliding into view; between rounds or hands everyone's result; at the end
  the standings), one status line, and a controls bar (Join / Leave, Hit /
  Stand / Double / Split, the dealer's button, Fold / Check or Call / Raise
  and pre-moves; once it's finished, Run it back, then Join the rematch or You're in the rematch with its countdown, `RunItBack`), empty when there's nothing to press. Whoever's decision clock is
  running has a ring round their avatar that drains (red in the last quarter;
  `TimerRing`). Hold'em names your best hand under your cards once the flop is
  out (`me.handName` from the server), offers pre-moves while it isn't your
  turn (Check/Fold, Call any; kept on the server, marked `armed` in `moves`, and played
  there the moment your turn arrives, ticket open or not), and Raise takes over the play area below the board (seats,
  status and moves, at their exact height, so the card never changes size):
  quick sizes (Min, ½ Pot, Pot, All in) with an X to cancel, the slider, and
  the confirm button. Rules, the shuffle audit and every
  round or hand are in Details, not on the card. Its footer is every ticket's
  (`ticket-footer.tsx`): the table link, then Ante or Blinds and Participants
  (who's in the game).
  Both games are one ticket on a small per-mode contract
  (`card-game/card-game-ticket.tsx`, `CardGameTicket` with each mode's
  `CardGameParts`: its table region, seat row, results row and in-play status
  line). They read `GET /bets/{id}/game` through one hook (`useCardGame`, one
  cache entry per bet whatever its mode), refreshing when the
  personal feed reports a change to that bet, and every 4 seconds while
  they're live only if realtime is down (`bets/bet-feed.ts`). On the table's
  felt a focused card game shows its join window while its seats fill, the
  same draining border as a pick bet's pick window with "N in" beside the
  clock, round what it will deal: Hold'em's five board cards face down,
  Jackblack's two dealer cards face down (`bet-window.tsx`,
  `widgets/drain-frame.tsx`), then nothing (Hold'em: the pot) once it starts
  (owner decisions, 2026-12-09 and 2026-12-12), and, in
  every stage from the join window on, Hold'em's board (`HoldemStage`) in
  the middle, cards not yet turned over face down (on the ticket too), or
  Jackblack's stage (`JackblackStage`); its seats'
  marks and cards come from `useJackblackSeatMarks` and `useHoldemSeatMarks`,
  and its buttons from the same hooks as the ticket's (see Table page).
  Details shows Jackblack's
  own sections (`jackblack-details.tsx`): Game, Rules, a Shuffle audit
  (each round's fingerprint; once the game is over, its deck count and a
  check, run in your browser, that it matches and that the dealt cards are the
  top of that shoe), Players with their totals, and every finished round's
  dealer and seat results. The host can turn it off
  for members under "Allowed bet types" in the Host panel. Once dealt,
  the felt seats only its players, and a finished game stays on the felt for
  20 seconds (`FINISHED_HAND_MS`).
  Creating does not place a pick. Active tickets show only your own pick and
  the pick count; picks, players and what you'd win appear after lock.

- **Chat:** each table has a Bets/Chat tab pair. Chat loads at your first
  unread message (marked "New") with at most one page after it, pages older
  and newer history on request, and Jump to latest opens the newest window
  instead of paging through a backlog. Live updates fold a burst of changes
  into one refresh, and a refresh more than two pages behind opens the newest
  window too, so a busy table like Mosh Pit stays responsive. It sends text (1–2000
  characters) and GIFs from the server's library (picked in a modal like the
  poll composer: one search over the whole library, a star on each GIF to add
  it to your favorites, and a star toggle beside the search that shows just
  your favorites; `chat/gif-dialog.tsx`), toggles one reaction per
  message, and moves your read position forward as new messages reach the
  bottom. Your text, GIF and reaction permissions apply.
  Other people's texts, GIFs and polls have a ⋯ menu with Report (the
  message goes with it) and Block. On the table page, the Details of someone
  else's bet ends with "Report this bet" (the bet's question and choices go
  with it).
  The poll button (shown when the table has polls on and you have the polls
  permission) posts a question with 2–6 options; poll cards show each
  option's count, bar and voters (a vote from someone you blocked counts,
  without a name), and tapping an option votes, changes or removes your
  vote.

- **Dev and docs icons** (dev backend only): beside the logo, in the app and
  on the sign-in page. The document icon opens these docs in a new tab, on the
  app's own address (the dev server proxies `/docs/` to the backend). The
  flask opens the Dev page, which also works signed out (`/dev` without a
  session shows it with a "Sign in" button).
- **Dev page** (dev backend only, flask icon beside the logo): the demo
  world's size and what its bots have done, a Reset (the app shows a
  "Resetting" screen, then the sign-in page), and the scenario files and
  recorded chunks that add DEV games, marked DEV in the ticker and game
  picker. See [Demo world](/demo-data) and [Dev sports data](/dev-sports-data).

- **Permissions come from the server.** Which bets you may call or override,
  whom you may top up, and which modes can be proposed are all
  sent by the backend; the client only renders them.

- **Ticker:** a strip at the very top (above the phone top bar; games sized to their content on phones) shows today's
  NBA and NFL games from `GET /ticker`, live first, and says when live scores
  are unavailable rather than showing no games. Each game proposes a bet on it:
  on a table page it opens that table's proposal sheet on the game
  (`/tables/<id>?game=<id>`), elsewhere it links to the game page, which asks
  which table. It isn't shown on the game page, which lists the same games.
  It moves on its own at 16px a second and can be scrolled by hand (wheel,
  swipe or keyboard); after a scroll it waits 5 seconds before moving again,
  and it holds still while hovered or focused (`sports/use-ticker-scroll.ts`;
  owner decision, 2026-12-19). With reduced motion it only scrolls.
- **Page transitions** (`app/page-transitions.ts`, styles under "Page
  transitions" in `styles.css`): the router starts a View Transition on every
  page change, typed by direction. Tabs slide the way the tab bar runs; going
  into a table, the game page or an archive rises into place, and coming back
  out settles; anything else crossfades. Only the page moves: the top bar,
  score strip, sidebar and phone tab bar are held still above it. The old page
  hands off rather than blending (120 ms out, the new page 80 ms in, about
  0.4 s in all). Same-page changes (`?game=`, `?tab=`), reduced motion, and
  browsers without typed view transitions switch at once. Pages render from
  the router's resolved location, and the transition waits (at most 300 ms)
  until the shell has rendered the new path, so both snapshots show the right
  page. The lazy tab pages (Guide, Friends, Preferences) are fetched once the
  app is idle and then render without suspending, which also removes their
  first-visit spinner.
- **Game page** (`/games?game=<id>`, `tables/components/game-page.tsx`): the
  quick way to propose on a game. One line says what to do ("Pick a game and
  a table to propose a bet."), with no page header. It lists today's games with the one you
  tapped chosen (games still taking bets first, live first; games that are
  over or postponed greyed and not choosable), and your tables. Tapping
  another game switches the choice in place. On desktop the two lists sit
  side by side and each scrolls in its column; on phones the games scroll
  sideways above the tables. A table where you can't start a bet on that game
  is greyed with the server's reason (the summary's `betting`:
  `proposeReason`, then the game's league).
  Choosing a table opens it with `?game=<id>`: the proposal sheet opens
  offering the modes in that game's league, its sports modes and U2Pick
  ("Choose a mode for KC @ BUF."; see [Leagues](/reference/domain-rules#leagues)),
  each sports mode starts on that game and its league's default line, and from there it's the
  usual setup (the game can still be changed). Closing the sheet drops the
  game, so "+ New Bet" shows every mode again. The game list is the sheet's own
  (`sports/game-choices.tsx`, `GameChoices`).

- **Preferences:** a Tables tab for who can add you (friends and people you
  follow, each Open, Request or Closed), an Account tab for your username
  (also your sign-in name) and avatar color, and a Display tab (theme, felt color, motion)
  saved on this device. There is no text size setting: every component is sized
  for readability at the browser's default, and times follow the device's own
  12- or 24-hour style (owner decision 2026-12-09). The felt color is one of five cloths,
  each its own color family (`preferences/felts.ts`: dark grey (the default),
  classic green, royal blue, purple, teal; no red, owner decision 2026-12-09) for the table: it sets
  the felt's hue and chroma, and each theme sets the lightness so the felt's
  text stays readable. Light mode keeps the brand colors but deepens
  the ones that carry text (the green, status badges, the request amber) to
  about 5:1 contrast on light backgrounds. The table's felt stays dark in both
  themes: in light mode everything on it takes the dark palette (`.on-felt`
  in `styles.css`), the way a card-game ticket's play area always takes the
  light one (`.on-paper`).
- **How to play:** the game modes, bet lifecycle and pot rules, and a
  feedback form that sends to the backend.
- **Admin:** an admin account sees only the admin workspace (Users, Reports,
  Perf, Sports); see [Admin dashboard](/admin).
- **Account deletion:** Preferences → Account → "Delete my account", typing
  your username to confirm. It's refused, with the server's reason, while you're in an
  Active or Pending bet. A frozen account sees
  "This account is frozen" at sign-in.

Registration is not connected.

Bets, points and standings update live. While signed in, the app keeps one STOMP
connection to the backend's `/ws` (through `/api/ws`), sends the CSRF token on
CONNECT, and refreshes a table's bets, points or standings when the server says
they changed. Home, the Tickets page and card-game tickets hear every one of
your tables on the personal feed (`PersonalUpdates` in `app/app.tsx`); only an
open table page subscribes to that table's own feeds. The personal feed's
queries (tables, my bets, invites, chat previews) count as fresh for 60 s, a
backstop for a missed event, and a reconnect refreshes them; other queries
refetch when a page opens. Other people's changes
refetch Home's tickets and chat previews at most once every 5 seconds
(`lib/invalidate-soon.ts`, leading and trailing), because a busy evening can
bring several events a second for the same list (ADR 0006). Your own actions
refresh at once, and card-game tickets and the open table listen on their own
and refetch at once. `request()` (`lib/api-client.ts`) revalidates GETs:
it remembers each recent response's body and ETag in memory, sends
`If-None-Match`, and reuses the body on a `304` (ADR 0007); sign-out clears
it. It refetches everything after each (re)connect,
reconnects with backoff, drops duplicate invalidations per feed, and checks the
session when the socket closes. The STOMP client resets its backoff on every CONNECTED, so
`RealtimeConnection` adds its own: after connections keep ending within 30
seconds of connecting, it waits 2, 4, 8… up to 30 seconds, and after an
`ERROR` with `retry-after` it waits that long. Without this, a refused
subscription made it reconnect, and refetch every view, once a second. The header shows "Live" or "Reconnecting…". Messages never carry
picks or amounts; the views always reload from HTTP.

Profiles load in batches: the lookups one render asks for (every avatar and
name on Home, say) go out together as one `GET /profiles?ids=…`, up to 50
people each (`features/people/api.ts`). A single lookup uses
`GET /users/{id}`. Each person is one cached query (`keys.profile`), shared by
every `PersonName` and `PersonAvatar` that shows them.

The signed-in account is context, not a prop: the workspace is wrapped in
`SignedInUser` (`features/people/session.tsx`) and components read it with
`useUser()`. The query client (`lib/query-client.ts`) retries a read once,
and only after a network error or a 5xx. A 401 from any query or mutation
ends the session in one place (`expireIfUnauthorized`, `lib/session-expiry.ts`):
the app returns to sign-in with the server's message, or "You're signed out.
Sign in again to keep going." when it sent none. Every query lives under the user's key (`userKey`,
`lib/query-keys.ts`), so signing out drops all of it; keys that more than one
module reads are named in `keys` there. Each actions hook reloads what its
writes change: bet, table, points, follow and invite actions reload all your
data, and deleting a table only the table list (then the page leaves).

Form hints come from the server. `GET /config` sends every form's rules
(chat messages, polls, U2Pick questions and options, table names, report
notes, feedback, usernames) with the sentence for each
problem, and the server refuses a bad entry with that same sentence. Forms read
them with `useFormRules()` (`lib/app-mode.ts`) and check with `textProblem` /
`optionsProblem` (`lib/form-rules.ts`); the client keeps no limits or hint
wording of its own. Until `/config` has answered (sign-in waits for it), a
hint stays quiet and the server's answer on submit says what's wrong.

Writes send the CSRF token as `X-CSRF-TOKEN` (`write()` in
`lib/api-client.ts`). The client fetches it once and reuses it; sign-in and
sign-out rotate it on the server, and the client drops its copy then. If the
server answers `403 bad_csrf` (the token rotated in another tab, say), the
client fetches a fresh token and resends once. The realtime CONNECT always fetches a fresh one.

Every mutation sends an `Idempotency-Key`. When an outcome is unknown (for
example, a lost response), the action and its key are saved per user in
local storage. Every tab sees it and blocks new bet or table actions until
it is retried with the same key or cleared after review; retries are refused
after 23 hours. Before clearing, check the bet list, your pick or the table's
points, because the action may have succeeded. Other devices do not see the
saved action; they reconcile from the server's reads. Storage failure disables
actions. The retry box appears only once an outcome is unknown, never while
an action is still being sent, so the page doesn't jump on every action.

### Showing changes at once

What's easy to undo, and whose outcome is what you asked for, shows on the tap
(owner decision, 2026-12-26): adding and removing players, permissions, the
table's switches and bet types, Settled ticks, follows and blocks, answering a
table request, invite settings, your color, chat messages, reactions and votes,
picks, and the admin's answers to sign-up requests and Bet log marks.

- `useRetryableMutation` returns `sending`: the actions on their way, oldest
  first, each until the refreshed screen has the server's answer. A screen lays
  them over the server's data with a pure helper (`withSentChanges`,
  `withSentTicks`, `withSentRelationships`, `unanswered`, `withSentChat`,
  `withSentInvites`, `withSentPick`). The query cache only ever holds what the
  server said, so a refused action drops out of `sending` and the old state is
  back, with the server's message as a toast.
- Actions the hook's `lineUp` accepts may be started while another is being
  sent: they go one at a time, in order, each with its own retry key. A refusal
  takes back only its own action; a limit (429) or an unknown outcome drops the
  ones waiting behind it. `onNotDone` returns what was typed (a chat text goes
  back to the box).
- `blocked` (an unknown outcome, or no storage) disables everything; `busy` (one
  is being sent) disables only what can't line up. Leaving the screen doesn't
  stop the line, and another screen sharing the hook's storage key waits for it.
- Someone the host adds is in Members as "Adding…" at once, right after the
  host (Members is newest first, so an add is always in view). If their settings
  say Request, or stop the add, they go back to Add players as Requested or
  Can't add, and the toast says why.

Everything else waits for the server's answer: bets and card moves, points (Top
up, starting points, Settle table; a points figure is always the server's),
names, Make host, leaving, deleting, and strikes.

What you're told about an action is a toast, not text on the page. Wherever
the tab bar shows, toasts sit just above it, never over it (`--toast-bottom` in
`styles.css`). Each toast stays 7 seconds and has an x in its top-right
corner to close it sooner (`components/ui/sonner.tsx`). Toasts take taps even
over an open sheet or dialog, and a tap on one doesn't close it
(`components/ui/toast-outside.ts`, used by `sheet.tsx` and `dialog.tsx`), so a
toast's Undo works there. Errors show
as toasts, worded by the server: the toast is the error's `message` as is
(`backendErrorMessage`), and the client keeps no error wording of its own
beyond "couldn't reach the server"; successes are silent (the screen updating is the confirmation)
unless there's something worth saying, like "Unblocked. Follows are not
restored." Loading never shows text either: lists, pages, chat, the ticker and
names show grey placeholders shaped like what's coming
(`components/loading.tsx`), and busy buttons show a spinner. The empty state
("Nothing here yet") only appears once a list is known to be empty.

## Sizes

One named set of sizes (owner decision, 2026-12-10); nothing else lays out
by screen size. The CSS breakpoints are in `src/styles.css`, their JS
mirrors for `useMediaQuery` in `src/lib/breakpoints.ts`.

| Line | Width | What changes there |
| --- | --- | --- |
| `sm` | 640px | Phones on their side and small tablets: bigger type, seats and choices |
| `md` | 768px | Tablets: wider page padding, bigger page headings, thin scrollbars, tabs in one row |
| `lg` | 1024px | Small laptops: Home's tickets beside the tables, table cards stacked in a box |
| `nav` | 1100px | The sidebar instead of the phone header and tab bar |
| `xl` | 1280px | Admin grids get another column |
| `split` | 1455px | The table page shows the felt and the side panel together |

Phones are used upright only (owner decision, 2026-12-10). A phone on its
side (`phone-sideways`: landscape, under 500px tall, touch only) gets a
"Turn your phone upright" cover over the whole app instead
(`components/turn-upright.tsx`, pure CSS, so it never flashes while the page
loads). A browser tab can't lock the rotation, so it asks. Tablets on their
side are taller and desktops have a mouse, so neither sees it.

The table's felt sizes itself from its own height, not the screen's, since
the header, sidebar and split view take different room (`FeltTier`,
`features/bets/felt-tier.ts`). The heights are the felt stadium's, checked
for seats overlapping the middle at phone sizes:

| Look | Felt height | Typical screen |
| --- | --- | --- |
| Full | 400px and up | iPhone mini (375×812) and up, tablets, desktops |
| Compact | 300–399px | Between the mini and the SE, short laptop windows |
| Tight | under 300px | iPhone SE (375×667) |

The felt's look decides the seats (`Seat`, `arrangeSeats`) and where your
cards go; the middle (`FeltCenter`) uses it as `data-felt-tier` for the
widgets' `compact:` and `tight:` styles (`compact:` applies to the tight look
too). When its content overflows the room (a long question, long sides,
live stats), it first drops a sports bet's live stats: the sides matter most,
and the ticket and Details still track the stats (owner decision,
2026-12-19). Only if it still overflows does it go one look leaner. The middle shows in one piece: it stays
hidden until the scoreboard and its stage's data have loaded (each mode's
`useStageLoading`), or for at most 1.5 s, then fades in quickly, so no widget
arrives late and pushes the rest up. Inside a browser with its toolbars, a
phone's felt is shorter than the device size suggests, so it can get a
leaner look than in the device emulator.

## Source layout

Code is organized by feature; this section is the rule for what lives where. Code that differs by mode (dev,
prod) asks `useAppMode()` (`lib/app-mode.ts`) only where it must: the sign-in screen.
See [the two modes](/architecture#two-modes-dev-and-prod).

- `src/app/`: the frame. Session, sign-in routing, the shell, and the realtime
  connection's lifetime.
- `src/features/<name>/`: one folder per product area:
  - `auth`: session, sign-in (the player's, and the admin's at `/admin`), the Continue with Google button and Google's `/welcome` sign-up;
  - `legal`: the public Terms (`/terms`) and Privacy Policy (`/privacy`), drafts until legal review (`legal/operator.ts` holds the operator, contact and draft flag);
  - `people`: names, avatars and colors;
  - `tables`: home, the table page, the game page, members and host settings;
  - `bets`: tickets, the proposal sheet, the Tickets page and bet rules;
  - `chat`;
  - `social`: friends, profiles, reports and blocks;
  - `sports`: the score strip and the game list;
  - `preferences`: including display settings;
  - `guide`: How to play and feedback;
  - `admin`;
  - `devdata`: the Dev page (dev backend only): demo reset and dev sports data.

  Files are flat, named for what they hold (`api.ts`, `actions.ts`, `rules.ts`,
  `*-model.ts`, one file per screen or panel), with their tests beside them.
  A `components/` subfolder is used only once a feature passes about 15 files.
  Other code reaches a feature only through its `index.ts`.
- `features/bets/components/` is split by mode, since a mode draws itself in
  two places, its ticket and the table's felt (owner decision, 2026-12-09):
  - `mode-views.tsx` is the one place that picks a mode's views: its
    `Ticket` and its `Stage` (what's live under the bet's hero on the felt),
    plus `useStageLoading`, which says whether the stage's data is still on its
    first load. `BetTicket` and `FeltCenter` only look them up.
  - `pick/` holds U2Pick and the sports modes (one ticket, one stage),
    `sports/` what only sports bets show (`SportsLive`, the setup forms),
    `holdem/` and `jackblack/` each card game's ticket, stage, controls,
    setup and Details, and `card-game/` what both card games share (the
    ticket's play area, the move hooks).
  - `widgets/` holds pieces any mode can draw on a ticket or the felt:
    `PlayingCard`/`CardRow`/`Deck`, `DrainRing`, `DrainFrame`, `LineBar` (the player
    progress bar), `CoverArrows`, `Scoreboard`, `StakeLine`, `BetHero` and
    `StageNote`. A widget takes
    plain values (no queries, no mode checks), so it can be tested alone and
    swapped in a mode's view in one line.
  - **Spacing and color.** A widget has no outer margin; the container it
    sits in owns the gaps: `TicketFrame`'s body (`gap-4` between sections,
    `gap-3` inside the question block) and the felt's middle (`gap-2`,
    `sm:gap-3`). A widget's size comes from a `size` prop (cards) or from its
    container's width, never from where it is. Colors use the theme's own
    names (`foreground`, `muted-foreground`, `primary`, `win`, `loss`);
    the surface sets them: a ticket is `.on-paper`, the felt `.on-felt`.
- `src/components/` and `src/lib/`: shared UI and infrastructure. This covers
  the HTTP client, the query client (`query-client.ts`), session expiry
  (`session-expiry.ts`), retryable mutations, query keys, the realtime client,
  storage and small hooks such as `use-debounced.ts` (search boxes). They never
  import features. In `components/segmented-tabs.tsx`, a tab's `disabled` only
  blocks it (for example while a change saves); `soon` greys it out with a
  "Soon" tag. `components/info-tip.tsx` is the one (i) for notes that are true but only
  needed when someone wonders (owner preference: details behind (i), not on
  the page); `SettingsSection` takes one as `info`, beside its title.
- `src/routes/`: path stubs for TanStack Router's file-based routes (`__root.tsx` is the shell; `routeTree.gen.ts` is generated, don't edit it). They render nothing.
- `src/test/`: test setup and the isolated-backend helper for the integration
  tests.

`npm run lint` enforces these boundaries. Tests may import any module, so they
can mock exactly what they need.

## Running locally

`docker compose up -d --build` from the project root runs the client's Vite
dev server in the `client` container at `http://127.0.0.1:5173`
(`PVPICKS_CLIENT_PORT`), with `client/` mounted, so edits hot-reload. It
proxies `/api`, including the realtime WebSocket, to the backend over the
Compose network. After changing dependencies, rebuild it with
`docker compose up -d --build client`.

To run the dev server on your machine instead, stop the container
(`docker compose stop client`), then run `npm run dev` from `client/`. It
proxies to `http://127.0.0.1:8080`. For a backend on another port, set
`PVPICKS_DEV_BACKEND_URL` to its loopback origin, in the shell or in a
git-ignored `client/.env.local` (`PVPICKS_DEV_BACKEND_URL=http://127.0.0.1:8090`).

`npm run build` makes a single-page app: TanStack Start in SPA mode writes
static files to `.output/public`, with `_shell.html` as the page for every
route. Nothing renders on a server, so any static file host can serve it as
long as unknown paths fall back to the shell (`infra/caddy/Caddyfile`
does). Build with the default Nitro preset: `NITRO_PRESET=node-server`
hangs the shell prerender.

Tap Continue with Google on the sign-in page to open the admin portal as the
demo admin, then Sign in as on any player's card; there are no passwords
(see [Demo world](/demo-data)).

Starting the backend applies pending migrations automatically. Do not expose
the dev backend or proxy to a network.

Run `npm test`, `npm run lint` and `npx tsc --noEmit` for client checks (tests
time out after 15 s, since the suite runs files in parallel). npm is
the package manager (`package-lock.json` is the only lockfile).

The API's types are generated from `backend/api/openapi.yaml` with `npm run
gen:api` into `src/lib/api-schema.gen.ts` (never edited by hand;
`src/lib/api-spec.test.ts` fails when it's out of date). The zod schemas that
read responses are held to it with `ParsesSpec` (see `features/bets/api.ts`),
so `tsc` fails when a schema and the spec drift apart; the backend's contract
tests hold the server to the same spec.
The lint toolchain temporarily overrides its transitive minimatch dependency
to a patched major version; recheck the override when upgrading typescript-eslint.
The opt-in frontend/backend integration tests require installed client
dependencies, JDK 21, and Docker. From `backend/`, run:

```sh
PVPICKS_FRONTEND_INTEGRATION=true ./gradlew :app:test --rerun \
  --tests '*FrontendIntegrationTest'
```

They use Testcontainers and a random loopback port, and run the React app
through real HTTP with a test cookie jar. The backend test mints a session for
each player and hands the tokens to the client test in `PVPICKS_TEST_SESSIONS`
(`signInAs` in `src/test/isolated-backend.ts` sets the cookie). The betting test runs
`features/bets/betting-integration.test.tsx` twice: once to create and pick, then, after
the backend locks the bet, to call the result and settle the table. They do not
exercise a browser.
