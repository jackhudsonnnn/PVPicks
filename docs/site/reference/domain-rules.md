# Domain rules and test inventory, a working reference

Current guides, the roadmap, and accepted decisions describe the design.
The table lists the client and backend tests that cover each area (most rules
are server-only, so the backend tests are authoritative).

| Area | Invariants to preserve | Client tests | Backend tests |
|---|---|---|---|
| Splitting the pot | Integer cents; losers fund winners; zero sum; No guess excluded; wash for insufficient pot, same side, unpicked winner or invalid outcome. Leftover cents go one each to winners at random ([Splitting the pot](#splitting-the-pot)). | None (server only) | `PayoutCalculatorTest`, `BetResolutionIntegrationTest`, `LedgerStorageTest` |
| Lifecycle | ACTIVE accepts picks (and card-game joins and leaves) right up to the pick deadline, with no late-entry cutoff (owner decision, 2026-11-24); a pick bet then has a 10-second [exit window](#exit-window) in which anyone in can only leave, before it locks; a resolved or washed bet can be resent: a new proposal with the same terms, validated like any other (owner decision, 2026-11-24); who's in is public from the start (owner decision, 2026-11-24), but until lock only the caller's own pick and aggregate counts are visible, never anyone else's pick. Lock moves to PENDING. Game outcomes come from the feed unless the host overrides them; authorized people settle U2Pick. | `bets/ticket-model.test.ts`, `bets/u2pick.test.ts` | `BetLifecycleIntegrationTest`, `BetPickIntegrationTest`, `BetLockIntegrationTest`, `BetReadModelIntegrationTest` |
| Bets | Wagers are 0.10–10.00 points, or 0 for a 4fun bet (no separate flag: the server derives 4fun from the wager); validate each mode and overtime behavior; 4fun creates no tracked pot. | `bets/wager.test.ts`, `bets/sports-model.test.ts`, `bets/betting.test.tsx` | `BetProposalIntegrationTest`, `SportsBetIntegrationTest`, `SportsOutcomeTest`, `PlayerModeTest`, `NextScoreOutcomeTest`, `SportsModesTest`, `U2PickDefinitionTest` |
| Starting points | Each table's host-set starting points. Points = start + top-ups + results not yet in a standing − what's in play, shown to everyone at the table. Nobody risks more than their free points (checked on propose, pick, join and deal, not again at lock; open picks count by who's in; 4fun exempt). The host tops up what a member is down (never what's in play, never themselves). Settle table records a zero-sum standing per member and puts everyone back at the start; only the host a standing is with ticks Settled; leaving, removal and table deletion record standings; a result in a standing is final ([Starting points](#starting-points)). | `tables/api.test.ts`, `tables/management.test.tsx`, `tables/table-page.test.tsx` (what-if), `chat/chat.test.tsx` (standings card) | `PointsIntegrationTest`, `MyBetsAndBalancesIntegrationTest`, `TableMembershipIntegrationTest`, `JackblackIntegrationTest` |
| Identity and deletion | Case-insensitive unique username, 3–15 lowercase alphanumeric/underscore characters; deletion removes personal data, preserves ledger identity as Deleted user and hands off hosted tables. | `preferences/profile-rules.test.ts`, `auth/api.test.ts` | `UserIntegrationTest`, `AccountLifecycleIntegrationTest`, `AdminDeletionIntegrationTest` |
| Social and safety | Mutual follows are friends (account-wide; table members are peers, see [Terms](/domain#terms)); enforce invite preferences and blocks; reports reach admin; three strikes freeze the account. | `tables/management.test.tsx`, `tables/table-page.test.tsx` (reports) | `SocialIntegrationTest`, `ReportsIntegrationTest`, `AccountLifecycleIntegrationTest` |
| Membership limits | 100 open tables per account (deleted tables don't count), 500 members per table, 100 waiting requests per account; requests expire after 30 days. Enforced on create, on every add (open or request) and on accept. List reads carry summaries and member previews, never whole member lists. | `tables/api.test.ts`, `tables/management.test.tsx`, `tables/table-order.test.ts`, `tables/can-bet.test.ts` | `MembershipLimitsIntegrationTest`, `TableMembershipIntegrationTest` |
| Share links | A copied link adds one person as a friend, or (the host's) lets one person join a table; it works once, for 7 days, and only while its maker could still share it. Nothing happens until they accept ([Share links](#share-links)). | `social/share-links.test.tsx`, `app/app.test.tsx`, `tables/management.test.tsx` | `ShareLinksIntegrationTest` |
| Bet box | Typing a bet never creates one: it fills the propose form, landing on the Preview only when every field is known and the proposal's own rules accept it; modes and leagues the hosts turned off are never offered; the models only choose among values code found, and code checks every result; 6 a minute and 60 a day per account ([Bet box](#bet-box)). | `bets/betting.test.tsx` (Typing a bet), `admin/dashboard.test.tsx` (bet entry log) | `BetBoxPipelineTest`, `BetBoxTextTest`, `NicknamesTest`, `BetBoxIntegrationTest`, `BetBoxEvalTest` (opt-in, real models) |
| Chat | Authorize table access, filter blocked users, preserve message ordering and cursor paging; one reaction per user/message; one changeable vote per user/poll, polls gated by the table switch and the polls permission. | `chat/model.test.ts`, `chat/reactions.test.ts`, `chat/chat.test.tsx` | `ChatIntegrationTest`, `ChatStorageTest`, `PollIntegrationTest`, `GifFavoritesIntegrationTest` |

Paths in the table are relative to `client/src/features/`. Review the
backend test guidance before declaring the contract complete.
Some frontend tests exercise presentation rather than backend rules and should
remain frontend tests rather than being artificially ported.

## Moderation and account lifecycle

**Joining needs the admin's approval** (owner decision, 2026-12-23). A Google
account with no P2Picks account picks a username and accepts the Terms as
usual, but that sends the admin a **sign-up request** (Admin, Users) instead of
creating the account. The admin lets them in (the account is created with that
username) or declines (the request is deleted; they may ask again). They find
out by signing in again: no email or notification is sent. One request per
Google account; a waiting request holds its username; at most 200 wait at once.
A request is deleted once decided or after 30 days, so nothing is kept about
someone who never joined. Admins (`PVPICKS_GOOGLE_ADMINS`) sign up directly,
and accounts that exist sign in as usual. Deleting an account removes its email
everywhere: it's kept only on the account (and in backups, gone within 60 days).

Owner decisions, 2026-11-14:

- **Reports.** A player has at most one open report per person. Reporting
  someone again while it's open updates it (reason and note, and the attached
  message when one is given) instead of filing another, so one player can't
  flood the queue about one person. New reports are capped at 20 a rolling
  day per reporter, and report calls at 10 an hour (owner decision,
  2026-11-17).
- **Moderation queue.** Admins see reports (`GET /admin/reports`, 50 a page)
  with the reported message as it was when reported. A report can attach a
  text, GIF or poll the reported person posted, or a bet they proposed
  (reported from its Details; the report keeps its question and choices,
  since custom questions are free text). They dismiss each one, or resolve
  it with a strike against the reported player. Strikes stop at three, and
  reaching three freezes the account (again after an unfreeze). Clearing
  strikes doesn't unfreeze, and unfreezing doesn't clear strikes. Admin
  actions are one-shot: repeating one answers `already_handled`.
- **Player audits** (owner decision, 2026-11-17). Admins can see everything a
  player did and wrote: tables, record, points, reports, and a keyword
  search over their messages, polls and proposed bets. Bets still Active are
  left out of every pick and participation count until they lock. Every audit
  opened and every search run is recorded in `admin_audit_log` with the admin,
  and the audit log is visible to every admin
  ([Admin dashboard](/admin#users)).
- **Feedback inbox.** Admins mark player feedback Done or New with a private
  note; Done records who and when.
- **Frozen accounts can't sign in.** Freezing ends every session at once.
- **Sign out of other devices** (Preferences, Account): ends every session of
  the account except the current one, and says how many it ended. There's no
  list of devices: sessions store no device details (owner decision,
  2026-12-19). Tests: `AuthIntegrationTest`, `preferences.test.tsx`.
- **Google accounts** (production; owner decisions, 2026-12-17, ADR 0008).
  Anyone with a Google account can join. An account is linked to its Google
  subject id, never its email. The account is created only after the person
  picks a username and confirms "I'm 18 or older and agree to the Terms and
  Privacy Policy"; the time is stored. The verified email is kept to contact
  the account and is never shown to other players. Admins are the Google
  accounts whose verified email is on the server's list, checked at every
  sign-in, and an admin stays tied to the first Google account that claimed
  the email. Player sessions last 30 days and renew while used, up to 90 days
  from sign-in; admin sessions last 12 hours. Deleting the account removes its
  Google id and email.
  Signing in answers 403 `account_frozen`. Bets, picks
  and standings are untouched. Hosted tables follow host recovery.
- **Account deletion** (`POST /me/delete`, confirmed by typing your own
  username):
  - It's blocked until your bets are done: no Active or Pending bet you
    proposed or joined (409 `account_not_square`, "Finish your bets first:
    you're in an Active or Pending bet."). Settled boxes and standings don't
    hold it up.
  - You leave every table, which records your standing at each
    ([Starting points](#starting-points)).
  - It then removes personal data: profile, relationships, invite
    preferences, chat text, GIFs and polls, reactions, poll votes, read positions, starred GIFs, feedback,
    memberships and archive access, invitations, and share links made or used.
  - The account becomes "Deleted user", which bets, the ledger and standings
    keep referencing. Moderation records (reports, strikes) are kept.
  - Hosted tables follow host recovery. Every session ends.
- `accounts` coordinates freezing and deletion. Each module removes its own
  data through its own API (`TableAccountChanges`, `ChatAccountCleanup`,
  `SocialAccountCleanup`, `FeedbackAccountCleanup`, `BetBoxAccountCleanup`,
  `SuggestionAccountCleanup`; the checks are in `BetAccountChecks`).

### Abusive language filter

Owner decision, 2026-11-20. Slurs and hate speech are refused in everything
people write for others to see: chat messages, poll questions and options,
U2Pick questions and options, table names (new and renamed), usernames (your
own and players an admin creates). Swearing and trash talk stay allowed. A
match is refused with 400 `abusive_language`, "That has language that isn't
allowed here."; nothing is posted, no strike is given, and the chat box keeps
the text so it can be edited.

The terms are in `moderation/abusive-terms.txt` (backend resources), checked
by `common/AbusiveLanguage`. Before matching, text loses accents and invisible
characters, look-alike letters and symbol swaps become letters (n1gg@), and
runs of single letters are joined (f a g, n.i.g.g.e.r). Terms match whole
words, stretched (never with fewer letters, so "Niger" isn't caught) and with
a plural s or z; terms marked `*` also match inside run-together words.
Ordinary words that contain a term (raccoon, spiced, retardant, fagioli) pass.
Tests: `AbusiveLanguageTest`, `AbusiveLanguageIntegrationTest`.

### Admin account deletion

Owner decisions, 2026-11-18. The admin can delete any player outright
(`DELETE /admin/players/{playerId}`, **Delete account** on their card after
a warning), in every mode, without waiting for their bets:

- Every Active or Pending bet they proposed or picked in, at a current table,
  washes for everyone: "A player's account was deleted", with a chat line in
  that table naming the bet. Active bets lock first, so one that locking
  already washes (nobody picked, one side only) keeps that reason. Wagers
  come back; no points move. The count of washed bets is returned.
  (`bets.AccountBetWashes` locks every affected user in UUID order, then each
  bet's table and bet, like every other bet write.)
- Then the account is deleted exactly as above: personal data removed,
  memberships ended with host recovery, sessions revoked, code forgotten, and
  the username freed.
- Points already won or lost and their standings stay, under "Deleted user"
  (tested in `AdminDeletionIntegrationTest`). The disruption the warning means
  is the washed bets and the player vanishing from their tables mid-game.

## What the client may decide

The server owns every rule, and it tells the client what the viewer may do, so
the client never re-derives permissions:

- Bets carry `viewerCanCall` (call a Pending U2Pick's result under its settler
  rule, using the same `U2PickSettler` the result call enforces),
  `viewerCanOverride` (the host, a sports bet, the result not yet in a
  standing, and a result that could move points: not 4fun, picks on two or
  more choices, or still taking picks),
  `viewerCanJoin` (picks or the join window open, betting not off for you, and
  a card game not full) and `viewerCanRematch` (a finished card game whose
  rematch you can start or join).
- Points: each balance row carries `topUpAvailableCents` (what the host's Top
  up would add now, 0 when there's nothing to give back or for the host), so
  the client offers Top up only where the server says; standings carry
  `settled` and only reach the host they're with and their player.
- `GET /modes` says which bet modes accept proposals and holds every proposal
  limit and starting value: the wager range, the pick windows, each card
  game's setup ranges, stack and default rules, and each sports mode's
  `leagues`: those whose data plan can settle it. The player modes and Next
  Score need player stats, so a league on Free (the NFL in its off-season,
  owner decision 2026-12-19) offers only Spreads and Totals; the propose form
  hides its games for the others and a proposal on one is refused ("NFL games
  don't offer this mode right now. Pick another game or mode."). `GET /modes/{mode}/quote` works
  out a card game's worst case for a set of settings. The client keeps no copy
  of a limit, a default or the worst-case math; it only describes modes.
- Error messages: every error is `{code, message}`, and `message` is the
  server's one sentence for the player, shown as is. The client has no error
  wording of its own beyond "couldn't reach the server".
- `GET /gifs` serves the GIF library; sending accepts only its ids.

Reads are bounded: `GET /tables/{id}/bets` returns the live set (Active,
Pending, and the newest 30 resolved non-4fun bets since the table was last
settled), older bets are read one at a time, standings are paged 20 at
a time (`GET /tables/{id}/standings`), and a member's bets at a table are paged
(`GET /tables/{id}/members/{userId}/bets`) with their record computed by the
server (`.../record`: resolved, non-4fun bets with a pick; washed and 4fun
bets don't count).
Points outside the 64-bit range fail with `points_out_of_range`; there is no
separate fallback.

"No guess" is the only reserved choice text.

## Wash triggers

A wash ends a bet with no points moving. Triggers run at two moments, general
ones first, then the bet's mode. The host can still override a sports bet's
outcome (including a wash) until the result is in a standing.

**At lock** (when picks close; the bet goes straight to Washed, never Pending).
Picks from accounts that can't bet (frozen, betting permission off) are
dropped first; free points aren't checked again. "No guess" isn't a pick.

| Trigger | Modes | Wash reason | Status |
|---|---|---|---|
| Nobody picked | All | "Nobody picked" | Implemented |
| Every pick is on one option (including a single picker) | All | "Everyone picked the same option" | Implemented |
| The player already passed the line before lock | Player Props | "Line reached before picks locked" | Implemented |
| Either player already reached their target (in their own stat) before lock | King Of The Hill | "Target reached before picks locked" | Implemented |
| The combined score already passed the line before lock (proposals at or below the live combined score are rejected) | Totals | "Line reached before picks locked" | Implemented |
| The feed shows the line already reached by the bet's start, a moment after lock (it may have been reached just before lock; see [Live bets start after lock](#live-bets-start-after-lock)) | Totals, Player Props | "Line reached around lock" | Implemented |
| The feed shows either player's target already reached by the bet's start | King Of The Hill | "Target reached around lock" | Implemented |
| No stats fetch within two minutes of the bet's start adds up to the scoreboard's score, so the stats can't show the picture at lock | Player Props, King Of The Hill | "Stats didn't match the score around lock" | Implemented |
| No plays fetch within two minutes of the bet's start shows the scoreboard's score, so the plays can't show which drive was under way at lock | Predict Drive | "Plays didn't match the score around lock" | Implemented |
| The feed shows the game over by the bet's start (with Overtime counts off, regulation over), whether it ended while picks were open or in the moment after lock: the result may have been known before lock. "Over" includes a clock run out before the feed says Final: the fourth quarter or an overtime ended with one side ahead, or, with Overtime counts off, regulation ended at all (tied included) | Sports | "Game ended around lock" | Implemented |

**At resolution** (when the result is known).

| Trigger | Modes | Wash reason | Status |
|---|---|---|---|
| Nobody picked the winning option (only possible with 3+ options, since a 2-option bet with both sides picked always has a winner) | All | "Nobody picked the winning choice" | Implemented |
| Push (the final number lands exactly on a whole-number line) | Totals, Spreads, Player Props | "Push" | Implemented |
| Both players first reach their targets in the same stats update, and the play-by-play can't order them: a stat other than NBA points or threes, no play-by-play on the league's plan, or plays that still don't cover that update two minutes later | King Of The Hill | "Both reached it in the same update" | Implemented |
| A player in the bet didn't play | Player Props, King Of The Hill | "A player in the bet didn't play" | Implemented |
| Game canceled or postponed | Sports | "Game canceled or postponed" | Implemented |
| Game suspended more than 48 hours | Sports | "Game suspended for more than 48 hours" | Implemented |
| A tie on a 0-point spread (a moneyline) | Spreads | "Push" | Implemented (the push rule) |
| On team totals (no play to read, below): stats behind the score at the bet's start (a moment after lock), and the score moves again before they catch up | Next Score | "Couldn't tell the scoring play" | Implemented |
| No automatic result 48 hours after the game's scheduled start (game stuck, or player stats never delivered; suspended games keep their own rule) | Sports | "No result from the feed" | Implemented |
| On team totals (no play to read: a score's play still missing two minutes after the scoreboard showed it, a play that doesn't read as one score, or no play-by-play on the league's plan): team scoring totals still disagree with the score once the grace period has passed, or two different scores (either team's touchdown or field goal, or 3 or 2) first appear in the same update | Next Score | "Couldn't tell the scoring play" | Implemented |
| A kickoff (the next half or overtime starting) or the game's end comes during the covered drive | Predict Drive | "The half or game ended mid-drive" | Implemented |
| The game ends before the covered drive starts | Predict Drive | "The game ended before the drive" | Implemented |
| The drive's ending can't be read from the plays (a play moving both scores or by an amount no ending scores, points on a play that doesn't count for possession or for the kicking team on a kickoff, the other team's play with nothing showing the change), still two minutes later. Plays behind the scoreboard aren't a wash: the bet waits for them, as it does for an unscored ending (only a scoring ending moves the scoreboard, so washing there would cancel only Touchdown and Field goal wins; owner decision, 2026-12-21), up to the no-result limit | Predict Drive | "Couldn't tell how the drive ended" | Implemented |
| Nobody called the result 7 days after lock (checked every ten minutes) | U2Pick | "Nobody called the result" | Implemented |
| The admin deleted a player who proposed or picked in it ([Admin account deletion](#admin-account-deletion)) | All | "A player's account was deleted" | Implemented |
| Fewer than two players at the deal (after dropping anyone who can't bet here or cover their worst case) | Jackblack | "Not enough players" | Implemented |
| Safety net: a finished game's results don't add up to zero, or take more from someone than the worst case held for them (an engine bug; logged as an error) | Jackblack, Hold'em | "The game's results didn't add up" | Implemented |

Every wash trigger above is implemented and tested (owner
decisions, 2026-11-15). The host can override an automatic wash when a
result could move points: not a 4fun bet, with picks on at least two
choices. Nobody picked, one player, or everyone on one option washes
whatever happens, so no Change result is offered (owner decision,
2026-12-22; 409 `result_cannot_change_points`). Washing a bet still taking
picks stays the host's call. A result set on a bet still taking picks is
never refused on how the table picked (picks are hidden until lock): it
locks the bet first, and a lock that washes stands.

Next Score bets on which team scores next and how, away team first: in the
NFL a touchdown or a field goal (safeties and every other 2-point play don't
count), in the NBA a 3 or a 2 (free throws don't count), or No more scores.
Where the league's plan has play-by-play, the plays give the exact order of
scores; a score whose play hasn't come within two minutes, or a play that
doesn't read as one score, falls back to team totals of player stats, the
only source on plans without plays (see
[Player stats](/player-stats#next-score-from-plays)). A result settles when
its play is seen and stands if the provider later revises the play; the host
can override (owner decisions, 2026-12-19).

Predict Drive (NFL only, on plans with play-by-play) bets on how the next
drive ends: Touchdown, Field goal, Punt or Turnover. It covers the first drive
to start after lock, whichever team has the ball: before kickoff, the opening
drive; at halftime, the second half's first; between drives, the next to
start; during a drive, the one after (owner decision, 2026-12-21). Kickoffs
are the only boundary: one that comes mid-drive cuts the drive short (wash),
so halves and every kind of overtime need no rules of their own (owner
decision, 2026-12-21). Its Live stats are one line on that drive, the same for
everyone (also on the proposal form). Drives and
their endings come only from the plays: a punt is Punt even if blocked or returned for a
score (owner decision, 2026-12-19); the other team scoring, or a play that
leaves them with the ball (an interception, a lost fumble, a missed or blocked
field goal, a turnover on downs), is Turnover; an onside kick the kicking team
recovers makes it their drive (see [Player stats](/player-stats#predict-drive-from-plays); owner
decisions, 2026-12-19).

Add any further mode-specific trigger to these tables, at lock or at
resolution, with its reason and tests.

In code: the general lock washes are in `bets/BetLockService`; mode lock rules
implement `bets/LockWashRule` (`PlayerLockRules`, `ScoreLockRules`); the
no-result wash is `SportsOutcome.orNoResult`, and uncalled U2Picks wash in
`bets/U2PickExpiry`; resolution washes are in
`bets/PayoutCalculator` (general) and the mode's resolver.

### Live bets start after lock

The live feed trails the real game by up to a poll, so a score made just
before lock can first show up just after it, and someone watching a faster
picture could bet on it (owner decisions, 2026-12-03). What happens while a
bet is open is fine; the seconds around lock are what matter. So nothing about
a sports bet is decided before its **start**: lock plus how far the stored
scores and stats can trail a live game in the bet's league (its live cadence
on its plan, or its request budget when that is slower) times
`PVPICKS_SPORTS_LOCK_DELAY_MULTIPLIER` (production 3: 5 s × 3 = 15 seconds on
GOAT, 45 on All-Star, 3 minutes on Free; dev 1: 24 seconds at its 5 requests a
minute). Everyone on a bet gets the same window.

- The bet counts from the **first feed fetch at or after the start**, not the
  start itself: the first scoreboard fetch, and for modes judged on player
  stats (Player Props, King Of The Hill, Next Score) the first stats fetch too,
  whichever comes later. For Player Props and King Of The Hill, that stats
  fetch must add up to the scoreboard's score at the time (each team's
  players' baskets, or NFL scoring plays, explain its score): a box score
  behind the scoreboard would let a play made just before lock count after
  it. A later fetch that adds up is used instead, and with none within two
  minutes of the start the bet washes. Next Score lets lagging stats catch up
  in its own way (below). What that fetch shows counts as before lock. A feed
  that stalled across lock (rate limited, backing off, a provider outage)
  would otherwise show a play made before lock as if it came after the start.
  A scoreboard fetch showing the game not yet started, or already over, needs
  no stats fetch, nor does a league whose plan has no stats. Until the fetch
  comes the bet waits; with none it washes under the no-result rule, 48 hours
  after the game's scheduled start (so a bet locked before the game can wait
  longer than 48 hours after lock). Below, "the start" means this point.
- Nothing is decided before the start. A canceled or postponed game still
  washes at once, fetch or not; a suspended one follows the suspension rule.
- Next Score's baseline is taken at the start, so a score the feed first shows
  between lock and the start doesn't count; the next one decides.
- New bets are refused once the stored clock shows the result settled (the
  fourth quarter or an overtime run out with one side ahead), and, with
  Overtime counts off, once regulation's clock has run out (tied included):
  in the break before overtime the regulation result is already known. The
  end of a period is read from the clock ("0:00", "0.0" or an "End …" label);
  the provider's exact wording at a break is still to be confirmed with a key.
- A game the feed shows over by the start washes, whatever the mode or side
  ("Game ended around lock"; with Overtime counts off, regulation over). That
  includes a game that ended while picks were still open: a known final is a
  sure thing.
- A line or target the feed shows reached by the start washes ("Line reached
  around lock", "Target reached around lock").
- Predict Drive also waits for a plays fetch whose plays show the scoreboard's
  score (or washes after two minutes, "Plays didn't match the score around
  lock"), and covers the first drive that starts after that point.
- Every sports mode's (i) says a game over by then washes; Next Score, Totals,
  Player Props and King Of The Hill also say what the start means for them.
  Spreads counts the whole game's margin, so a score made before lock belongs
  in it anyway.

The provider adds its own delay on top of polling, so this narrows the gap
rather than closing it for every play. If plays that arrive late still decide
tickets, raise the multiplier.

In code: `bets/LiveBetWindow` (the delay and the line and target check),
`SportsResolutionService.decide` and `countedFrom` (the first fetch, from
`game_observations` via `GameLookup.firstObservation`); tests in `LiveBetWindowTest`,
`NextScoreOutcomeTest` and `SportsBetIntegrationTest`.

## Proposal, pick and lock

### Exit window

A pick bet (U2Pick and every sports mode) gives everyone a way out after
picks close (owner decision, 2026-12-19). At the pick deadline (`locksAt`)
nobody can join or change sides, but for the next 10 seconds
(`BetLockService.EXIT_SECONDS`, until the bet read's `leaveUntil`) anyone in
can still leave by clearing their pick. Then the bet locks and picks show.

- Picks stay hidden through the exit window: the bet is still Active, so
  only who's in and the count are public, as while picks are open. Nobody
  can leave because of what others picked.
- Leaves show together at lock, not one by one: a leave in the window stays
  in the public count (`bet_participants.left_in_exit`) and sends no count
  event, so waiting tells nobody who already left (fairness audit,
  2026-12-19).
- Leaving is the same clear as while picks are open (`DELETE
  /bets/{id}/pick`): it clears the pick, so the player is out of the bet
  at lock. The ticket and the felt count the exit window down, and only
  your own side stays tappable.
- A pregame sports bet's picks close 10 seconds before the game's scheduled
  start, so its exit window ends by the start and no live play happens
  during it. The lock itself follows within one lock worker poll (5
  seconds), when nobody can act. A bet proposed less than 10 seconds before
  the start is a live bet: its full pick window runs into the game.
- On a live game, play during the exit window counts as it does while picks
  are open (sports bets start counting after lock, [Live bets start after
  lock](#live-bets-start-after-lock)). Leaving is the only move left, and
  everyone in has it.
- Host overrides and account washes lock at once, without the exit window.
  Card games join and lock on their own clock and have none.

Tests: `BetPickIntegrationTest.theExitWindowLetsPlayersLeaveWithPicksHidden`,
`BetLockWorkerTest`, `SportsBetIntegrationTest` (the pregame close),
`bets/ticket-model.test.ts`, `bets/betting.test.tsx`.

U2Pick, the first bet mode, is available end to end over HTTP and in the
frontend: proposal, pick/clear, deadline locking by the dev lock worker,
member-called resolution, and the table's points and standings
([Starting points](#starting-points)).
The score modes are covered under "Sports outcomes and host overrides".

Both mode families use the same pick, privacy, points, lock and pot-splitting
invariants. U2Pick validates custom questions and choices and uses
an authorized member-called result. Sports modes validate game-specific data,
baselines and applicable overtime rules; their outcomes come from the feed,
and only the host may override them (see Sports outcomes and host overrides).
Neither mode may bypass the shared transactional lifecycle.
Every mode proposes through one shared transaction (`bets/BetProposalWriter`):
authorization, the retry key, the table's betting switches (a mode gate for
U2Pick and Jackblack), the free-points check and the deadline. Modes supply only the
validated bet row; U2Pick's custom definition and settler rules stay
U2Pick's.
A table's starting points are the only limit on wagers beyond the wager
range: nobody risks more than their free points there.

- **Propose:** authenticate a player, lock and recheck the account, session,
  table, membership and applicable betting settings. Validate the mode, wager,
  duration and free points, then atomically create an Active bet and its outbox
  event. The server assigns the deadline using database time and the requested
  whole-second window of 30–600 seconds. The proposer does not join automatically.
  For U2Pick, top-level question and choices are authoritative: the server
  normalizes `config.question` and `config.options` to those values, preserving
  other valid config fields. A retry requires current membership and betting
  permission, but changing host-only or U2Pick settings after creation does not
  prevent replay of a previously accepted proposal.
- **Pick or clear:** authorize the current member and betting permission;
  accept valid choices only while Active and before the server-side deadline,
  and a clear until the [exit window](#exit-window) ends.
  Serialize updates per bet, check free points and preserve first
  participation order. Clearing after joining keeps a No guess participant
  while the bet is open; clearing before joining does not create one. Retry claims and changes must
  commit together. The internal transaction emits an aggregate-count
  invalidation only when the count changes; it does not emit another player's
  identity or selection, or signal a selection-only change.
- **Lock:** due once the deadline and the exit window have passed. Serialize with picks, membership and table-setting changes. Free
  points aren't checked again ([Starting points](#starting-points)). If a participant is frozen
  or lacks betting permission at lock, remove their pick. Everyone without a
  pick at lock (No guess, or a removed pick) is then out of the bet: not in
  its counts, its players or their tickets (owner decision, 2026-11-24). Commit the Pending transition and outbox event
  together. A delayed lock worker must not extend the pick deadline.
  Participant eligibility is evaluated at actual lock processing time, not
  reconstructed at the deadline.
  The dev worker scans overdue Active bets on startup and after each
  five-second delay, ordered by deadline and ID in pages of 100 using a
  database-clock scan horizon. It continues past individual failures and
  retries overdue bets on later scans, including when a new picker appeared
  while locks were acquired. Each attempt has its own transaction and a
  two-second database lock timeout; competing workers use the same shared
  lock transaction and cannot commit the transition twice. Item failures are
  logged, while a scan-level failure is logged by the scheduler and retried.
  The dev profile enables the worker by default
  (`PVPICKS_BET_LOCK_WORKER_ENABLED=false` disables it), so starting the
  backend changes existing overdue bets in the connected database. It locks
  U2Pick and sports bets alike, once the deadline and the [exit
  window](#exit-window) have passed; card games lock on their own clock. A scan is not a
  deadline guarantee; the pick transaction still rejects late changes.
- **Reads and recovery:** who's in (`participantIds`) is public in every
  status (owner decision, 2026-11-24); Active views expose only the caller's
  own pick and aggregate counts, never anyone else's pick. Admin audit views follow
  the same pre-lock restrictions. After lock, authorized views may reveal
  picks. Failed transactions leave no partial transition; an unavailable
  database must not be interpreted as an empty set of picks.
- **Resolve:** an eligible table member calls a Pending U2Pick according to
  its stored settler rule. With "Anyone" or "Me" the caller can be in the pot
  and call their own bet; that's the table's trust model (owner decision,
  2026-12-03), stated in the mode's (i) info, and "Non-participants" or "Host"
  give a neutral call. Validate the outcome and atomically write the
  resulting Settled or Washed state, zero-sum ledger deltas and outbox event.
  4fun bets produce no ledger entries. An authorized retry must not resolve
  the bet twice. For the non-participants rule, only active player members
  count when deciding whether everyone is in the pot and the host may call it.
  Frozen accounts do not prevent that fallback; No guess is outside the pot.
  The internal resolver locks and rechecks eligible membership and picked
  users before calling `U2PickSettler`. A null winning
  choice explicitly washes; a non-null choice must match an available option.
- **Settle table:** a current host records a standing for every current
  member in one session, posts the standings card and puts everyone back at
  the starting points; pending bets keep running. A matching retry returns
  the same session ([Starting points](#starting-points)).

Affected user rows must be locked in PostgreSQL UUID order before table and bet
rows, with fresh checks after locking. Integration tests need to cover deadline,
permission and cap boundaries, concurrent pick/lock and setting changes,
idempotent retries, privacy, permission revocation and frozen accounts, and
lock-time snapshot persistence. Resolution and points tests must cover
settler authorization, zero-sum ledger writes, duplicate requests and
zero-sum standings. The worker has log-based error
visibility but no operational dashboard or alerting.

Table and bet reads never send another table's ids (owner decision,
2026-11-22: no other table's ids, and no raw ids on screen, Details included). The host can see all disabled member permissions; other members can see
only their own. Current, non-archived table membership is required even for an
administrator or invitee. The dev read endpoints trust `JwtCookieFilter`'s
per-request session check and use one PostgreSQL statement to check membership
while retrieving the view;
they return the same not-found response for absent, archived or inaccessible
tables. They do not expose bet participation or picks.

Table names are 1–14 Unicode code points after trimming, so they fit a table
card. The API rejects longer names on creation and profile changes, and the
database enforces the same limit (`tables_name_length`).

Pending invitation reads include the table's name, emoji, up to four member
ids (in join order) and the member count, for the request card. The preview
leaves out deleted accounts and members who block the invitee, so every
listed profile is readable; the count includes everyone. An invitation still
grants no access to the table's code, chat or bets.

For member-permission changes, lock actor and target user rows in PostgreSQL
UUID order, then the actor's session, table and membership rows; check current
host authorization and the target's current non-host membership before retry
replay. Frozen targets are eligible, deleted targets are not. The host can't be
limited. A retry never restores an earlier permission value after a later
change. Changes do not create system chat messages. The internal outbox event
contains only table and target IDs; future delivery must not expose the target
or permission change to other members. Text, GIF and reaction writers
serialize on the target user and table before checking permission. Future
membership, host-role, archive and bet writers must use compatible user-before-
table locking and recheck fresh state. Internal proposal and pick transactions
enforce the bets permission.

**One host** (owner decision, 2026-12-13). A table has exactly one host
(`table_members_one_host_idx`), who keeps every permission. The host hands the
role to another member whose account is active (`PUT /tables/{id}/host/{userId}`,
which the client confirms first): the new host's restrictions are cleared, and
the old host becomes a member who keeps every permission, with their pending
invitations for the table cancelled in the same transaction (accepted ones stay).
Standings stay with the table: the old host keeps ticking Settled on the ones
recorded with them, and the next Settle table records standings with the new
host. The ledger is never rewritten. A handover locks the actor and target user rows in
PostgreSQL UUID order, then the actor's session, the active table and both
memberships; the table lock serializes it with every other host change. A
matching retry replays even though the caller is no longer the host. Freeze,
unfreeze, deletion and membership writers take their user locks first and then
lock every affected table in a consistent order before changing status or
membership, with fresh READ COMMITTED checks.

**Seniority** decides who takes over when the host goes: the most senior active
player, the earliest-joined member (`joined_at`, then user id) whose account is
active (`tables.HostSuccession`). It applies when the host leaves (see Leaving
below), and when the host's account is frozen or deleted (owner decision,
2026-11-14): a frozen host becomes a member, and unfreezing doesn't restore
hosting. If no active member is left after a freeze or deletion, the table is
archived like a host deletion (former members keep read-only chat for 90 days),
even with open bets, since nobody could settle them. `tables.TableAccountChanges`
does this, locking each affected table after the account's user lock.

Host-change, leave and add system messages ("{name} is now the host", "{name}
left", "alex, sam and 3 others were added") store a constrained event and
subject IDs, not usernames; chat reads render the current username or `Deleted
user` from the tombstone. An add names up to two of the people added (the
first two, as asked) and counts the rest, which the stored text keeps ("3
members were added"). Host and chat
invalidations are internal events only.

Bet creation and status writers must acquire their required user locks,
then the same table lock before inspecting or writing bet state, using a fresh
READ COMMITTED statement snapshot after that lock. The schema alone does not
enforce this coordination; the internal U2Pick proposal and lock transactions
take the table lock, but their public workflow is not implemented.

For table betting-setting changes, lock the actor and session, active table,
and membership in that order. Only hosts can set `hostsOnlyBets`, `pollsEnabled`
and the bet types: `u2pickEnabled`, `jackblackEnabled`, `holdemEnabled`,
`sportsModesOff` (sports modes turned off) and `leaguesOff` (NBA and/or NFL
games turned off for sports bets). Each one is on or off and limits members
only: the host can always propose any bet type (owner decision, 2026-12-12). A
member's proposal in a type, mode or league that's off answers 403.
`common.ProposeRules` decides who may pick and propose which mode or league
and words why not ("The host turned off Spreads at this table."); the proposal writer
refuses with those sentences and every table read sends them as `betting`. A matching retry rechecks host access and returns the
current table without reapplying old values. An unchanged value is a no-op;
each actual change posts a neutral system chat notice ("Player Props turned off",
"NBA bets turned off", "Jackblack turned on"); a change that turns every bet
type on or off from a mix posts one ("All bet types turned on/off"), with table and chat outbox
events in the same transaction. Existing bets are unchanged, including Active
and Pending bets. Internal U2Pick proposal locks the table and rechecks these
switches.

For table profile changes, a current host may update name and/or emoji using
the same validation as creation. Lock the actor and session, active table, and
membership in that order. Matching retries recheck host access and return the
current table without reapplying. Unchanged values produce no events. An actual
change writes a neutral system chat notice without embedding the table name,
plus table and chat outbox events. Pending invitation reads reflect the current
name and emoji; future delivery must privately invalidate eligible invitees'
views while rechecking their access.

Dev personal-profile updates accept a username and/or hue. The username is
trimmed using ECMAScript whitespace and lowercased before applying the 3–15
ASCII letter, digit and underscore rule and database-backed uniqueness.
A rename releases the old username, changes future login and keeps existing
sessions active. An authenticated matching retry returns the current profile
without reapplying; a username conflict does not reserve the retry key. Actual
changes write an internal profile invalidation but no client delivery. Attributed
host-change messages use the current username; legacy free-text messages are
not rewritten. Login uses the same whitespace normalization.

For member removal, the host may remove another member, including a frozen
member. **Leaving** (owner decision, 2026-12-13) is removing yourself, open to
every member: `DELETE /tables/{id}/members/{yourId}`, confirmed in the client. A
host who leaves hands the table to the most senior active player first (the
host's table read names them as `nextHostId`, for the confirm); with nobody to,
the host deletes the table instead (`member_leave_last`). Both wait while
anything the person picked, joined or proposed at the table is Active or
Pending (`member_removal_open_bets`, `member_leave_open_bets`); other people's
bets don't hold them. Both record the person's standing, even when it's all
even, so every result they were in is final ([Starting points](#starting-points)).
Cancel pending invitations involving the person, retain their chat read
position and existing bets, ledger and standings, and post a chat notice (neutral for a removal,
"{name} left" for a leave). An authorized matching retry replays (a leave's
even once you're gone) and never removes a subsequently readded member.
Every writer of bets and points follows the user, then table, locking
protocol, so the gate can't race those changes.

Ledger deltas for a bet must be inserted in one database transaction whose
entries balance to zero. Corrections append compensating entries instead of changing or deleting old entries.
The schema serializes ledger writers by bet (`ledger_entries_lock_bet`) and checks the sum at commit; transactions
touching multiple bets must lock them in a consistent order and retry deadlocks.
This storage check does not implement resolution authorization, idempotency
or the required transactional outbox producer. The internal shared resolution
writer invokes the bets module's pure pot calculator (`PayoutCalculator`) and posts its results;
`POST /bets/{id}/settle` exposes it.

The calculator accepts participants in first-participation order, with no choice
for No guess. Leftover cents go to winners in the order of a deterministic
shuffle seeded by the bet ID ([Splitting the pot](#splitting-the-pot)): pseudorandom, the same on
every replay, and the same information for everyone. It returns nonzero ledger deltas in
integer cents, or a wash reason; 4fun produces no ledger deltas. A future
caller must provide validated, authoritative picks, protect the
bet ID and inputs from manipulation, and authorize the result. The internal
writer atomically persists the outcome, ledger and outbox event. The calculator
does not validate authorization.

Points storage: `tables.starting_points_cents`, `top_ups`, `standings` and
`table_sessions` ([Starting points](#starting-points)). A member's points are
computed from them and the ledger on every read (`points/TablePoints`); no
column holds a running total.

Table deletion is the host's action, blocked while any bet is Active or
Pending (`table_archive_open_bets`). It records a final standing for every
member (reason `closed`, one session) before the table is archived.

Dev deletion removes the table from normal active-table views and disables
normal mutations. `GET /tables/archives` lists it for the active users who
were members at deletion; the existing chat window endpoint grants them
read-only access with current block filtering. Former members cannot access it.
Listing and chat access expire 90 days (2160 hours) after deletion. Expiry
hides the archive but does not delete retained data; a separate deletion
policy and account-deletion implementation remain future work. Retained points history is not a promise of indefinite
personal-data retention.

Deletion preserves financial records. It cancels pending invitations
and snapshots membership atomically. The service locks member users in UUID
order before locking the table, and rejects a concurrent membership change.
Future bet, points, subscription and event writers must use compatible
locking and preserve committed source-result propagation. Account deletion
("Moderation and account lifecycle") requires the user's bets to be done first.

`GET /me/chat/latest` returns, for each current table, the newest message the
viewer would see in its chat window (the same block and deleted-author
filtering and system text), or null when there is none. Home's table cards
show it and refetch when the personal feed reports a chat change at any of
your tables (at most about once a second).

Chat order is assigned after locking the table, so concurrent committed
messages have stable per-table order even if creation timestamps coincide or
the clock changes. Read positions store that order independently of message
rows, so deleting a read message does not incorrectly mark newer messages as
read. Dev last-read GET uses a single snapshot to enforce current membership
and visibility and exclude own and blocked text/GIF messages from unread
calculations. PUT requires a currently visible message and moves the position
forward only. Sequence values are internal, not cursors to expose directly to
clients. Dev chat window reads use the same visibility predicate and one
snapshot, returning up to 30 latest messages, up to 30 around a visible message
ID (five before and 25 from it onward), or up to 25 before/after an opaque
cursor. Every nonempty window provides a next cursor even at the current end,
so clients can retain it for later arrivals; empty windows return null cursors.
Cursors are encrypted, scoped to user and table and remain valid if a boundary
message is deleted. They use a domain-separated key derived from the dev
idempotency secret, so replacing that secret invalidates them. Bet projections
contain no picks; standings cards contain only the session's players and
amounts. Reactions from deleted users are hidden, and so are reactions from
people the viewer blocked, on any message (block audit, 2026-12-22). Archive
members can read these windows for 90 days after deletion; last-read endpoints
remain restricted to active tables. A year after archiving, the table's chat
is deleted (`ArchiveRetention`, owner decision 2026-12-20); its points records
stay.

Dev reaction PUT replaces the caller's single reaction on a visible text, GIF
or poll message; DELETE removes it if present. A current, non-archived table
membership and react permission are required. The caller's outgoing blocks hide
the blocked author's text, GIF and poll messages. System and
standings-card messages are not reactable. PUT accepts exactly one RGI emoji
sequence according to ICU4J 76.1 (Emoji 16.0), not arbitrary text or newer
sequences. Reactions keep no retry record: repeating a request leaves the same
state and announces nothing. Changed rows write a table-only invalidation, delivered as `chat.changed` on the
table's chat feed.

Dev chat sending requires current table membership and the corresponding text
or GIF permission. The user delegated the text limit; it is 1–2000 Unicode
code points after trimming. GIFs come only from the catalog in
`chat/gifs.json`; its IDs are the accepted ones. IDs are never reused or
removed, since sent messages look their GIF up by ID. The picker's search
covers the whole library (there are no category tabs) and needs every word to
appear in a GIF's caption, tags or category. Categories are Hype, Pain, React
and Roast (the old fourth category merged into Hype, owner decision, 2026-11-23). Each player can
have up to 100 favorite library GIFs (`gif_favorites`; `GET /me/gif-favorites`,
`PUT`/`DELETE /me/gif-favorites/{gifId}`, which set the favorite so repeating
either changes nothing); a star beside the search shows just your favorites,
and the search then covers only them. Favorites are personal data, deleted
with the account.
A send atomically stores a message, internal outbox event and retry claim.
Matching retries recheck current access, permission and unchanged message content,
then return the original 201 message without later reactions. If the message
was removed or changed, replay returns 404 and does not recreate it. The retry record
stores its UUID, not a duplicate message body, and reconstructs the original
response from the matching request and immutable creation time. Future message
editing, moderation and deletion must preserve authorization and replay
semantics; a redacted or inaccessible message must not be exposed by replay.
Sending is rate limited (30 messages a minute per account); it does not yet enforce a request size or deliver events.

Reaction mutations lock the actor and session before the table, membership and
message; blocking also locks the actor, serializing the visibility check.
Future membership, archive, message, author-deletion and moderation writers
must coordinate compatible user-before-table locking and recheck state after
locking; deletion must also prevent a visible author from becoming deleted
concurrently with the reaction. Storage does not enforce this protocol.

### Polls

A poll is a chat message (`kind = 'poll'`): a question (the message text, 1–200
code points) and 2–6 options (1–80 code points each, different ignoring case),
all trimmed like text. Owner decisions (2026-11-15):

- **Who can start one.** A member with the polls permission (`can_poll`, on by
  default; the host always has it), while the table has polls on
  (`tables.polls_enabled`, on by default). The host switches both: the permission per
  member (`PUT /tables/{id}/members/{userId}/permissions`, `polls`) and the
  table switch (`PATCH /tables/{id}/settings`, `pollsEnabled`, which posts a
  system message). Polls off answers 403 `polls_off`; the permission off, 403
  `forbidden`.
- **Voting.** Every current member can vote, one option each, and change or
  remove the vote at any time (`PUT`/`DELETE /messages/{id}/vote`). Polls
  never close. Turning polls off or taking the permission stops new polls
  only; existing polls keep taking votes.
- **Visibility.** Results and voter names are visible to everyone at the
  table, always, except that a vote from someone the viewer blocked counts
  without their name (`userId` null). A blocked author's polls are hidden like
  their texts; deleted users' votes are hidden like reactions, and account
  deletion removes their polls and votes. Polls can be reacted to and
  reported.
- A changed vote writes `chat.poll.voted.v1`, delivered as `chat.changed` on
  the table's chat feed.

Chat read positions advance monotonically to visible messages. Matching
retries recheck access and visibility without reapplying the update.

The per-user idempotency guard protects table creation and membership requests,
table profile/host/permission/betting-setting changes, settings updates,
feedback, invitation responses, chat sending, polls and votes, last-read,
and follow/block mutations. It rechecks active account and session, serializes
the update and retry claim, and fingerprints canonical requests using a separate
keyed HMAC. Matching retries do not reapply the update;
changed requests conflict. It stores
neither raw keys nor request bodies. Records are not pruned; commit-relative
pruning, account-deletion cleanup, key rotation and recovery require design.
The guard also stores resource references and, for membership operations,
the original per-person outcomes.

Feedback accepts the five prototype categories, text of 10–1000 UTF-16 code
units after trimming and an optional HTTP(S) link without whitespace, matching
the prototype's JavaScript length check. A blank trimmed link is absent. The database
checks 5–1000 database characters to avoid rejecting valid supplementary
characters. The dev submission endpoint normalizes JavaScript whitespace,
rejects NUL and unpaired surrogates that PostgreSQL cannot safely store, and
atomically commits feedback with its 201 retry outcome. The link
constraint matches JavaScript whitespace. Feedback may contain personal
information, so account deletion removes it (`FeedbackAccountCleanup`) rather
than tombstoning the author. Sending is limited to 5 an hour per account.
Admins read it in the feedback inbox; a retention period for kept feedback is
not decided yet.

Admin flag and strike rows default to unflagged and zero strikes; an absent row
means the same. Strikes are 0–3. The moderation rules are above;
reports, strikes, feedback notes and the admin audit log are personal
moderation data, readable only by admins, and their retention period is not
decided yet.

Clearing an existing pick keeps that player in as a No guess participant
(outside the pot) while the bet is open, shown as joined to everyone; at lock
they're out of the bet (owner decision, 2026-11-24). Clearing before joining
does not create a participant. Because the backend stores No guess as no pick
row, participation is kept separately from picks. Bet reads list everyone in
(`participantIds`) in every status; the caller can always tell their own
`not_joined`, `no_guess` and `picked` states. Card games have no No guess:
leaving before the deal (anyone may, the proposer included) takes you out
completely.
Admin audit views must also hide Active participation and picks, including
user-specific participation-derived counts, until the bet locks. Admin
accounts cannot use player APIs or participate in bets. The existing schema
stores picks in plaintext; an operator with infrastructure access can inspect
or modify stored data. Pick authorization and lifecycle services do not yet
exist.
The proposer is visible as the bet's author but is not automatically a
participant.
A participant keeps their position when changing or clearing a guess and
choosing again. Future pick transactions must serialize per bet so concurrent first picks
have a well-defined order; database sequence values alone do not establish
commit order.

The lock worker locks U2Pick and sports bets at
their deadline; Jackblack has its own worker that deals and times out
decisions (see Jackblack).

The dev relationships read returns only the caller's outgoing blocks, never
the list of people who blocked them. It filters follow rows across blocks in
either direction and excludes deleted identities; existing frozen-user
relations remain visible without exposing account status (an add answers a frozen
follower like a Closed setting). Blocking serializes
both users, removes follows in both directions and cancels their pending
invitations atomically. Unblocking removes only the caller's block and cannot
restore old follows or invitations. The block confirm says how many current
tables the two share (`GET /me/shared-tables/{userId}`, counting only tables
the caller is at, so it reveals nothing): their chat is hidden there, while
bets and points go on (block audit, 2026-12-22). The user chose to allow following frozen
users and to return the same not-found response for a blocked follow and an
unavailable user. A follow retry rechecks the block before replay.

Dev individual-user lookup allows a caller to resolve people they blocked,
even for mutual blocks, so a private block list can display names. If only the
other person blocked the caller, lookup returns the identity only when they
share a current, non-archived table or a standing (one was the other's host
when it was recorded) at a table the caller can still read: a current one, or
a deleted one within its 90 days. Frozen
identities are returned without status. Deleted-user placeholders require
shared current membership, shared unexpired archive membership, such a
standing, or a reference in accessible bet, system-attribution or
standings-card chat. The same 404 covers other deleted users, hidden blocks and missing IDs.
Deleted identities referenced only by future history APIs will need their own
authorization design.
Social transactions lock both user rows in PostgreSQL UUID order before the
session and relationship rows; future follow, block, invitation, deletion and
moderation writers must use compatible ordering. Account deletion cleans up
follows, blocks and invitations (`social/SocialAccountCleanup`), and other
sessions learn of changes through committed events and the personal feed (see
the [realtime contract](/reference/realtime-contract)).

The dev invitation read returns eligible pending invitations with the table
name and emoji, not full table access. It excludes archived tables, deleted
senders, existing memberships, blocks and invitations failing host, follow or
preference requirements. Frozen senders remain eligible. One of them must
follow the other, the sender must still be a host, and the recipient's
current setting for that follow must not be `closed`: friends (both follow),
following (the recipient follows the host) or followers (the host follows the
recipient, who doesn't follow back; owner decision, 2026-12-23). Both `open`
and `request` permit responding to an existing request. Defaults are friends
`open`, following `request` and followers `closed`, so a host who follows you
can't add you until you change it. Followers has no `open`, only `request` and
`closed`: someone you don't follow can never put you straight into a table
(owner decision, 2026-12-23, after the security review). A decline outlives
the host's own unfollow or block, so it isn't asked again in its 30 days. The database function `table_invite_mode`
(`V5__followers_invites.sql`) is the one place this rule lives.

Losing eligibility permanently cancels a pending invitation; it is no longer
available to decline or restored when eligibility returns. Dev follow and
preference mutations cancel affected requests atomically. Acceptance revalidates the policy and
atomically creates a membership, system chat line and internal outbox records;
decline only updates the invitation. Retries recheck visibility, and acceptance
replay requires current membership. The system chat line reaches members
like any table message, through the table's chat feed. Member removal cancels pending invitations involving the target;
table deletion cancels all pending invitations. Handing over hosting cancels the
old host's pending invitations. Account deletion and freezing cancel the account's
invitations, waiting or declined, using compatible locks, so a freeze ends
them the way a Closed setting does.

Dev table creation and host member requests accept at most 100 unique IDs.
The creator is the host. Mutual follows use the recipient's friends setting,
a recipient who follows the host their following setting, and a host who
follows the recipient their followers setting; `open` adds
immediately, `request` creates a pending invitation, and `closed` does neither.
The host is told which: `added`, `invited` ("Request sent: their settings say
Request.") or `not_accepting` ("Not added: they aren't taking table adds right
now."). A follower who could otherwise be asked also gets `not_accepting` when
their account is frozen, when they're at their table limit, or (for a request)
when their request list is full, so a freeze or a limit reads like a Closed
setting (owner decision, 2026-12-22). Deleted, missing, blocked, already-member
and already-asked recipients (a waiting request, or one they declined from this
host in its 30 days: a decline isn't asked again or told apart), anyone with
no follow either way, and adds to a full table all yield `not_added`
("couldn't be added"). Neither creates a request. Add players shows someone
with a request from the host as Requested (`invitedIds` on the host's table
read: waiting or declined within the request's 30 days) and someone an add was
just refused for as Can't add (for that visit); neither is in the All buttons.
Every path that cancels a waiting request (a block, a setting or follow change,
a handover, leaving or removal, archiving, account deletion) cancels a decline
too, so neither outlives the relationship it came from.
A toast with no one added or asked has no success check. Each request is atomic but processes
eligibility per person. Pending invitations are private to the invite flow and
are not announced in table chat; direct additions produce a neutral notice.
Transactions lock all existing requested users and the actor in PostgreSQL UUID
order before the session and table. Matching add-member retries recheck host
access and return original outcomes without repeating actions. Creation retries
return the original outcomes and current authorized table view; lost table
access returns 404. Retry records store the submitted IDs and outcomes
and are deleted after 7 days, like other retry records. The committed events arrive as realtime invalidations
(`invitations.changed` to the invitee); clients refetch, so an invitation
cancelled after its event was written is simply absent from the next read.

## Leagues

Owner decision, 2026-12-19. Every mode is in one or more of four leagues,
which the mode cards show as pills and the bet box's League dropdown filters
by (`GET /modes` sends each mode's, `bets.BetLeague`):

| League | Modes |
|---|---|
| NBA, NFL | The sports modes whose games the league's data plan can settle (Predict Drive is NFL only), and U2Pick |
| Custom | U2Pick |
| Card games | Jackblack, Hold'em |

U2Pick is in NBA and NFL because a custom question can be about a game: the
sheet opened from a game offers it beside that league's sports modes, still
with no game attached. A mode with no league its table has on isn't offered.

## Mode levels

Owner decisions, 2026-12-22. Every mode has a level, how much a player needs
to know to play it, which `GET /modes` sends (`level`) and the mode cards
and the mode's (i) show as a neutral pill. It changes nothing about how a
mode plays.

| Level | Modes |
|---|---|
| Beginner | U2Pick, Totals, Next Score |
| Medium | Spreads, Player Props, Jackblack, Predict Drive |
| Advanced | King Of The Hill, Hold'em |
Hosts turn only NBA and NFL off as leagues (Bet types, Leagues); U2Pick and
the card games keep their own switches.

## Bet box

Owner decisions, 2026-12-18 and 2026-12-19; the reading was rebuilt around the
owner's principles on 2026-12-20, from the first beta day's marked messages. A
player types a bet ("Curry over
4.5 threes, 2 pts") in the Propose sheet's Type a bet tab, and the server
(`POST /tables/{tableId}/bet-box`, `betbox.BetBoxService`) reads it into the
form's terms. It never creates a bet: nothing goes out until the player taps
Send, so the Preview or the setup is the check.

- **Where it lands.** The **Preview** when every field is known and the
  proposal's own rules accept it. The mode's **setup**, filled in, when
  something is missing, refused or unsure, with the fields to look at marked
  and short notes as toasts ("Using the suggested line."). A filled-in
  **U2Pick** when no mode fits, which the hosts settle. When two modes are
  close, the setup opens on the likelier one with a one-row switch to the
  other, both filled in, never the Preview. Card games always land on their
  setup (they have no Preview). There are no follow-up questions: a vague
  message lands on a setup, and the form is the question. A sports bet that
  names exactly one player whose team has no game on the slate lands on the
  setup with "Jayson Tatum has no game today, so pick a game." (owner
  decision, 2026-12-19): by full name, nickname, or a name part no other
  player has, never a close spelling (`Names.absentPlayer`).
- **The table's rules.** Modes and leagues the hosts turned off are never
  offered or read into. A member who can't propose at the table can't type a
  bet either, with the same reason. The terms are checked by the rules a
  proposal is (`bets.ProposalDrafts`: wager and window limits, U2Pick's
  question and options, card settings, the sports draft), and a problem opens
  the setup with the proposal's own message.
- **Who decides what.** Code reads first (`BetBoxReading`): the slate players
  and teams the message names (exact full names,
  [nicknames](/player-stats#nicknames), a name part only one slate player
  has, or a city only one slate team has), the
  [phrases](/player-stats#bet-box-phrases) it says, its numbers, durations
  and wager words. When those and the ignore list account for every word,
  code decides alone, with no model call: the phrases' mode, else the mode
  dropdown's, else a name typed alone. Otherwise Jev (TypeSafe, through
  OpenRouter) chooses among code's candidates: the guard, the mode and the
  game (the game only when no name or dropdown gives it), in one request,
  then each field. When code read every word but the numbers and the wager,
  the phrases still fix the mode and values over Jev's reading ("under 44.5
  Niners Seahawks" is the total); a phrase in a message code didn't read in
  full fixes nothing ("who wins the coin toss" isn't a moneyline). DeepSeek V3.2 (through OpenRouter, with
  providers that don't keep prompts) only writes a custom question and its
  options when code can't parse them; it retries once, then Mistral Small 3.2
  is the fallback. A written question must share a word with the message,
  else the setup asks for it. A custom question reaches the Preview only with
  Yes/No or with options all taken from the message.
- **A name typed alone is a bet.** A player is Player Props on their
  position's headline stat (`sports/headline-stats.json`: QB passing yards,
  RB rushing yards, WR and TE receiving yards, NBA points; the first stat in
  the position's list with a published line, else the first)
  at the suggested line, with "Assumed receiving yards." A team is the
  moneyline: Spreads at 0, with "Assumed the moneyline: a 0-point spread, so
  a tie washes." Both teams of a game are its total at the suggested line.
- **The words beat the suggested line.** A phrase fixes what it means
  ("moneyline" is a 0-point spread; "TD" or "to score" is touchdowns over
  0.5), and a number the message states beats the phrase. The suggested line
  only fills what the words leave open.
- **Precedence, every field.** The words, then the dropdowns, then the game's
  state (the only game on), then code's defaults, then the last wager
  (`BetBoxPipeline.resolve`). Each guess adds a note to the Preview; a field
  with no value at all opens the setup.
- **Defaults.** No wager said: the player's last wager with points at this
  table, else 1 point. "4fun" is a wager of 0. A wager the message states but
  nobody could read opens the setup instead of a default. Typed amounts always
  read as points ("$5", "5 bucks"). A spoken window snaps to the nearest offered
  tab; none said leaves the form's default. A whole-number line stays whole
  ("over 225" is 225, and a total of exactly 225 washes); a spread, total or
  prop with no line takes the suggested line and can still open the Preview.
  "vs", "against" or "@" naming a team that isn't in the picked game opens
  the setup; giving or getting points with no over/under word is a spread.
  Ambiguous names and cities ("Brown", "LA") take the likeliest.
- **Steering.** Three dropdowns above the box, each "any" by default: the
  [league](#leagues) (only the modes in it, and for NBA or NFL only its
  games), the game (one of today's games that can take bets; it sets its
  league, gives way to a game the message names, and is off for Custom, Card
  games or a mode that isn't a sports one) and the mode (wins over a league
  it isn't in, an unsure reading and a custom question; the words win over
  it: a phrase's mode, or a confident reading of another sports mode). They list
  only what the table offers. The pick window comes from the message, or the
  default.
- **Refusals.** Prompt injection and abuse are refused with a one-line
  message under the box; the mode list still works. Off-topic refuses only a
  message that names no slate player or team (a city alone doesn't count),
  sent with no dropdown set, when Jev is fairly sure (60%): a bare name is a
  bet attempt. English
  only; at most 1,000 characters.
- **Limits.** 6 messages a minute and 60 a day per account, with the retry
  time ([Limits and events](/limits-and-events)).
- **Fairness.** The box only fills in what anyone could set in the form, from
  the same suggested lines, so it gives no information advantage. A custom
  question about a live game is like a hand-typed U2Pick: the hosts settle it
  (owner decision, 2026-12-19).
- **The bet entry log.** Each message (email addresses replaced), its hints,
  landing and reading, and what the player did next (sent as is, edited then
  sent, backed out) go to `bet_box_entries`, kept 90 days and deleted with
  the account. Admins read and mark it on the [Bet log](/admin#bet-log) tab.
- **Without a model key** (`PVPICKS_OPENROUTER_API_KEY`), `GET /bet-box` says
  typing isn't available and the box is hidden.
- **Known limits** (accepted, not bugs to chase): readings aren't
  deterministic (about 1 case in 10 changed over 3 tries), so a misread costs
  a tap, never a bet. It leans toward making a bet, so players must read the
  Preview, and toward real modes over U2Pick for near fits (revisit the
  routing prompt when modes are added). Bets on games off the slate become
  custom questions the hosts settle. Custom questions take 3 to 5 seconds,
  sports bets about half a second, and a message code reads in full a few
  milliseconds. "Who is CeeDee Lamb?" opens a Lamb prop (accepted: back out). The guard can over-refuse a message that
  quotes an instruction. Nicknames go stale between refreshes of the
  nickname table. Jev is early access (rate limits, SLA and data retention
  undocumented); it sits behind `BetBoxModels`, so the model can be swapped.

## Suggested bets

Owner decisions, 2026-12-21 and 2026-12-22. The
Propose sheet has three tabs: **For you**, the table's suggested bets as
ready-to-send tickets, with the card games the table can deal (Jackblack,
Hold'em) pinned above them; **Type a bet**, the bet box; and **U2Pick**, which
opens U2Pick's setup, and back from it the mode grid (owner decision,
2026-12-23: writing your own comes after suggested and typed bets; a game
tapped on the scoreboard still opens its league's modes). With U2Pick off at
the table, the U2Pick tab is the mode grid. For you comes first and is where
the sheet opens.
The server builds, filters and orders the suggestions
(`suggestions.SuggestionService`); the client draws what it's sent.

- **Where it shows.** For you opens first; when its first page is empty (and
  the player hasn't picked a tab) the sheet moves to Type a bet, or to U2Pick
  where typing isn't offered. It isn't
  offered on a resend or when the sheet was opened for a game, and players
  who can't propose at the table (Hosts only bets for a member) don't get
  the tab: the server answers `canSend: false` with the reason.
- **What's suggested.** Sports bets on today's slate games that still take
  bets, in the leagues and modes the table's Bet types allow (for hosts
  too): Spreads and Totals at the suggested line, Player Props for each
  team's top two players on their headline stat, King Of The Hill, Next
  Score and Predict Drive; and Jackblack and Hold'em where the table has them
  on, with the table's last rules (else the starting rules). Every
  suggestion passes the same draft a hand-set proposal does. A kind the
  table already has open (same mode, game, players and stat) isn't
  suggested until it closes. No custom questions.
- **The ticket.** The mode's own ticket as a preview, with a send arrow
  where the status and clock sit, and the wager and window as chips in the
  footer. Its choices are greyed out and can't be tapped: it isn't a bet
  until it's sent. The chips start at the table's usual ones (the most
  common over its newest 30 bets that aren't card games, or for a card game
  its newest 30 of that game; the window snapped to the offered choices;
  else the starting values) and change with the form's own controls and
  limits (`GET /modes`). A pencil beside the arrow (**Edit bet**) opens the
  bet's mode on its setup, filled in from the ticket (its chips' wager and
  window too), then the usual Preview and Send; Back returns to For you at
  that ticket.
- **Sending.** The arrow opens the ticket as shown on Preview (owner
  decision, 2026-12-22: no one-tap send), and Send there proposes it like
  any other bet (`POST /tables/{tableId}/bets` with `suggestionId`), by the
  sender, under every proposal rule (free points, Bet types, the game's
  state). Terms that no longer work (a game that stopped taking bets)
  start the mode over with a toast instead. The server refuses a
  suggestion from another table or viewer, one sent in
  another mode, and one already sent ("That suggested bet was
  already sent to this table."), with its message on Preview. A bet sent
  from an edited ticket's setup stays linked to its suggestion when it keeps
  the mode (owner decision, 2026-12-22), and the server marks the suggestion
  edited when the game, line, players, stats, targets, card rules or
  overtime changed (`suggestions.edited`; the wager and window are the
  chips, not edits); another mode set up from the mode grid isn't linked.
- **Order.** Each suggestion is scored on what the
  table did lately (its newest 200 bets, fading with each newer one): the
  modes, teams, players and leagues it bets on, a shift in its recent modes,
  the game it's focused on, live and close games, games about to start, and
  a sportsbook line being available; a bet of the same kind in the last 6 hours
  scores lower. Each table learns its own weights for these (below); every
  table starts from the same hand-set weights. The first ticket is always
  the best mean score. Two quick skips
  (on screen under 1.5 seconds, not sent) of one mode or game push it down
  for the rest of that feed session. No third ticket in a row of one mode or
  one game unless it clearly outscores the rest.
- **Learning (per table; owner decision, 2026-12-22).** Each table has its
  own Bayesian linear model over those features (`suggestion_models`),
  starting from the hand-set weights, and learns only from its own play.
  Rewards (`Learner`): a ticket on screen at least 1 second and not sent
  counts 0; a send counts 1 (0.75 when its setup was edited first); each
  participant's thumb on a bet sent from For you counts +0.5 up or −0.5
  down; at lock, the bet adds 0.5 × the share of the table's members who
  joined. A send, thumb or lock refines the same ticket's observation
  rather than counting it again. Before each update the model fades
  toward the starting weights (factor 0.99, so roughly the last hundred
  events lead) and never fades below them; an idle table keeps what it
  learned. One account's sends and thumbs teach a table at most 30 times a
  day, and its skipped tickets at most 300, counted per event; taking back
  what a thumb taught is always allowed, so flipping or re-voting can't teach
  past the cap. Bets proposed by hand don't train it directly; they shape
  the features (what the table bets on). Ranking samples from the model
  (Thompson sampling) with a seed per table, viewer and feed session, so
  the order holds while scrolling and differs a little per viewer; the
  first ticket uses the mean, not a sample. Each served ticket keeps its
  sampled and mean scores, so another ranking can be replayed offline
  (`scripts/suggestions-replay.py`).
- **Thumbs (owner decision, 2026-12-22).** Every bet's participants see a
  thumbs up and down in its ticket footer (not on the felt) from joining
  until 7 days after it ends (`viewerCanVote`, `myVote`; `PUT
  /bets/{betId}/vote`). Tapping a thumb sets it, tapping it again clears
  it. You see only your own vote; totals are only in the admin's For you
  numbers. Votes stay with the bet.
- **Filters.** League, Game and Mode, each Any by default, listing only
  what has suggestions now (games within the chosen league, modes within
  both). They're the same choice as the bet box's dropdowns (Type a bet):
  one set in either tab is set in the other, and a value this feed has no
  suggestions for (Custom, U2Pick) gives "Nothing to suggest for these
  filters." A filter change starts a new feed session; filters reset when
  the sheet closes.
- **Feed sessions and logging.** Each opening of the sheet is a new feed
  session. The server records each suggestion it serves (its terms, score
  and the features behind it) and leaves served ones out of the session's
  later pages; the client reports how long each ticket was on screen
  (most of the ticket showing, while the page is in view). Unsent
  suggestions are deleted after 30 days; a sent one stays linked to its bet.
  A player's suggestions are deleted with their account.
- **Fairness.** Suggestions use the same suggested lines anyone sees in the
  form, the sender proposes like anyone else, and nothing about other
  players' picks goes into them.
- **Measuring it.** The admin's Bet log tab opens with For you's numbers
  over the last 14 days, overall, by day (with sends by mode) and per
  table: scrolls to send (the median position of each feed session's first
  send; lower is better), send rate (sends per ticket seen 1 second),
  sessions with a send, thumbs up share and votes per send.
- **Limits.** 30 feed pages a minute, 200 an hour and 500 a day, 60
  seen reports a minute, and 60 thumbs a minute, per account ([Limits and events](/limits-and-events)); sends count
  as proposals.

## Starting points

Owner decisions, 2026-12-22, replacing settle-ups, receipts and the three
points limits. Every table has **starting points**, which the host enters when
creating it, and everyone at the table starts with that many. Bets and card games move points between players, and nobody can
risk more than they have. **Settle table** records how far each player ended
up or down and puts everyone back at the start. What happens outside the app
stays outside it: the app records results and a Settled tick, never an amount
anyone hands over. Internal names (`ledger_entries`, the `settle-points` path,
the `settlement` chat kind and report reason) predate that wording.

- **Points** at a table = starting points + top-ups + results not yet in a
  standing − what's in play.
  - Results come from each bet's ledger entries. A member's unrecorded result
    is their ledger sum at the table minus the net of their standings, so
    nothing ever marks the ledger. Top-ups work the same way. Both are kept
    as running totals per member (`member_points`), updated by a database
    trigger on every ledger entry, top-up and standing, so reads never sum
    the history; the integration tests check after every test that the
    totals equal those sums.
  - In play is the wager in every locked (Pending) non-4fun pot they picked
    in, plus each card game's worst case ([Jackblack](#jackblack),
    [Hold'em](#hold-em)). It assumes every pending ticket loses.
  - Everyone at the table sees everyone's points (seats, Peers). Active picks
    are never in them.
- **Nobody risks more than their free points**: their points minus what they
  hold in Active bets.
  - Checked when proposing, picking (the bet's own pick is replaced, not
    added), joining a card game and at its deal (409 `not_enough_points`:
    "You have 2 points free here; this needs 3 points."). 4fun bets never
    count and are never refused.
  - An Active pick bet counts its wager for everyone in it, by who's in
    (public), never by pick rows. So free points, and the refusals and deals
    that use them, never show who cleared to No guess or left in the exit
    window (fairness audit, 2026-12-22).
  - Not checked again at lock: every pick was checked when it went in, so a
    check then could only drop picks because of something else (a Settle
    table, another bet's result).
  - Points can go below 0: after a host's override, or when Settle table
    finds someone with more in play than the starting points (a big card
    game). It's the same for everyone, host included; they just can't add
    risk until their bets land, a top-up gives back what they're down, or the
    host raises the starting points.
- **Starting points** are required when creating a table, in whole points from
  1 to 100,000, with no default. The host changes them at any time in the Host
  tab (`PUT /tables/{id}/starting-points`), and everyone's points move by the
  same amount at once.
  - They can't go below the lowest value that keeps everyone's free points at
    0 or more, counting results, top-ups and what's held. The refusal (409
    `starting_points_too_low`) names it in whole points, rounded up.
- **Top up** (host only, `POST /tables/{id}/members/{userId}/top-up`): gives a
  member back what they're down since their last standing, less the top-ups
  they've had since.
  - What's in play doesn't count, so once their bets land they're at most at
    the start plus what they win. The one exception: if the host later
    overrides a result the top-up covered, the extra room lasts until the next
    Settle table (overrides are posted in chat too).
  - The balance read carries the amount (`topUpAvailableCents`), and the Host
    tab offers Top up only when it's above 0.
  - It's posted in table chat ("fadequin20 was topped up by 4 points") and
    adds to their top-ups. Results don't change, so they still add up to zero.
  - The host can't top themselves up (409 `top_up_self`): they'd be the one
    player who can't run out, so their way back is Settle table (fairness
    audit, 2026-12-22). Nothing to give back: 409 `top_up_not_needed`.
- **Settle table** (host only, whenever there's something to record;
  `POST /tables/{id}/settle-points`):
  - It records a **standing** for every current member: their net result
    since their last standing (up, down or even) and their top-ups. One
    session (`table_sessions`) holds them. Together with the Left and Removed
    standings recorded since the previous session, they add up to zero.
  - Table chat shows one card ("Table settled", each player's up, down or
    even and their top-ups), which everyone at the table sees. Under them it
    lists the standings recorded as players left or were removed since the
    previous card, each marked Left or Removed, so the card alone adds up to
    zero (owner decision, 2026-12-22: a leaver's result is shown to the
    whole table on that card).
  - Results and top-ups start again, so everyone is back at the starting
    points minus what they still have in play. Pending bets keep running and
    land in the next standings, so a host can't time a settle to cut a bet
    short.
  - It needs something to record (owner decision, 2026-12-23): a current
    member's result or top-ups since their last standing aren't zero, a bet
    since the last settle moved someone's points (results that cancel out
    still count, so they become final), or someone left or was removed
    since then. Otherwise it's
    refused (409 `settle_nothing_to_record`, "No points have moved since the
    last settle, so settle once a bet with points ends."), and the Host tab shows
    the button off with that reason (`viewerCanSettle` and `settleNote` on
    `GET /tables/{id}/settles`). 4fun bets and washes record nothing. A
    matching retry returns the same session.
- **Past settles** (owner decision, 2026-12-23). The Host tab's Settle
  section and About list every settle at the table, newest first, 20 at a
  time (`GET /tables/{id}/settles`), for everyone at the table, as everyone
  saw the cards. Tapping one opens it over the page with a back button: its
  standings as the card showed them, then the tickets it covered
  (`GET /tables/{id}/settles/{settleId}/tickets`, 20 at a time): each bet
  whose points were recorded after the previous settle and up to this one,
  with each player's result in that period. A result the host changed after
  a settle lands in the next one, as it does in the standings.
- **Settled.** Each standing except a host's own has a Settled box for the
  host it was recorded with (`standings.host_id`).
  - Only that host ticks or unticks it (`PUT /standings/{id}/settled`),
    while they're at the table, whether or not they still host, and only they
    and that player see it. So
    a new host can't tick the old host's standings (fairness audit,
    2026-12-22).
  - It never blocks anything: leaving, deleting an account and a handover all
    ignore it.
- **Results become final.** A bet's result is final once one of its players
  has a standing recorded after it resolved (`TablePoints.RESULT_FINAL`). The
  host's override is refused from then on
  ([Sports outcomes and host overrides](#sports-outcomes-and-host-overrides)).
- **Leaving and Remove** work once nothing the person picked, joined or
  proposed at the table is Active or Pending; other people's bets don't hold
  them. Either one records their standing, even when it's all even, so every
  result they were in is final ("Left" or "Removed"). A host who leaves hands
  over first, so their standing is recorded with the new host.
- **Deleting a table** needs no Active or Pending bet. It records a final
  standing for every member ("Table deleted"), and the History stays readable
  to the members for 90 days.
- **Account deletion** needs no Active or Pending bet you're in. You leave
  every table, which records your standing at each. A host hands over first,
  as leaving does; with nobody active to take over, the table closes as a
  host's delete would ("Table deleted").
- **Handover**: standings stay with the table. The old host keeps the ticks on
  standings recorded with them; standings after the handover are the new
  host's.
- **Where it shows.** Seats and Peers show each member's points. The Host
  tab's Settle section has the starting points, each player's points and
  result with Top up, Settle table, "Not settled yet" (standings without
  a tick, newest first) and Past settles. About shows the starting points,
  your points, "Your results here" (your standings at the table, each with
  its Settled state) and Past settles. Amounts are exact to the cent ("up 4.37"), so a card (which lists
  the Left and Removed standings since the previous one) adds up to exactly
  zero.
- **What-if** (Peers tab: tap a member's points, yours or a peer's): that
  member's tickets in play, each with a "Win?" checkbox, plus All win (best
  case) and All lose (their points). A checked pot adds its winnings if the
  member's pick wins, from the resolution calculator (leftover cents
  included); a checked card game adds its best case. Only locked tickets are
  listed, so it shows nothing a member couldn't already read. Nothing is
  saved.
- **No overall total.** Points are per table, never one number across tables
  (owner decision, 2026-12-12).
- **Storage.** `tables.starting_points_cents` (a multiple of 100, from 100 to
  10,000,000); `top_ups` (append-only); `standings` (reason `settle`, `left`,
  `removed` or `closed`; net, top-ups, `settled_at` and `settled_by`);
  `table_sessions` (one per Settle table or table deletion; the chat card
  points at it). Only a standing's Settled tick changes after it's written.
- **Realtime.** A top-up, Settle table or a starting-points change sends
  `bets.changed` and `table.changed` to the table; leaving or a removal sends
  `table.changed` (nobody else's points move). A Settled
  tick sends `table.changed` only to that player and the host it's with.

In code: `points/` (`TablePoints`, `Standings`, `PointsHostService`,
`PointsController`) and `bets/TableBalanceController` (`GET
/tables/{id}/balances`, `GET /tables/{id}/members/{userId}/balance`). Tests:
`PointsIntegrationTest`, `MyBetsAndBalancesIntegrationTest`,
`TableMembershipIntegrationTest`, `tables/management.test.tsx`,
`tables/table-page.test.tsx`, `chat/chat.test.tsx`.

## Fairness

Owner rule, 2026-11-21: every mode is fair to everyone in it.

- **No information advantage.** Nobody sees anything that bears on their
  choice before anyone else: picks stay hidden until lock (who's in is
  public; which side they took isn't), and where players
  act in turns, choices are made together and revealed together (no
  sequential, visible turns).
- **No structural edge.** Proposing a bet, dealing or going first gives no
  better odds or a bigger share.
- **Neutral ties.** A tie or an amount that doesn't divide is settled the
  same way for everyone: an exact tie washes or pushes, and leftover cents go
  to winners at random (see Splitting the pot).
- **Exception: Hold'em's turns** (owner decision, 2026-11-22). Poker betting
  is in turn, so later players see earlier bets, and position is an edge. It's
  allowed because a game is whole cycles: everyone holds every position
  (button, blinds) equally often, so nobody keeps the edge.
- **Exception: Jackblack's turns** (owner decision, 2026-11-26: classic blackjack turns,
  except the dealer is rotated). Players act one at a time from the
  dealer's left and see earlier players' cards. It's allowed for the same
  reason: the dealer moves one seat a round and everyone deals once, so each
  player sits in every position (first to act through last) exactly once a
  game.

## Splitting the pot

Owner decision, 2026-11-21: winners split the losers' pot evenly, in whole
cents; the cents that don't divide go one each to winners in a random order
(seeded by the bet, so a replay splits the same way). There is no table setting for
it. Ledger entries are zero-sum, No guess is outside the pot, and a winner
whose share rounds to nothing has no ledger entry. From lock, each player's
bet read carries `viewerIfWin`: their share if their pick wins, from the same
calculator, or that it would wash. Tickets show it (with their wager, as what
comes back) instead of the pot (owner decision, 2026-12-12). Picks are public
from lock, so it reveals nothing new. In code:
`bets/PayoutCalculator`; test `PayoutCalculatorTest`.

## Jackblack

Owner decisions, 2026-11-21. Jackblack replaces Blackjack, where the
proposer banked every hand (an edge against the fairness rule). One ticket is
one game of several rounds:

- **Everyone deals.** The players' order is shuffled at the deal; each round
  the next player in it is the **dealer** and banks that round against
  everyone else (each seat's hand is against the dealer, not a pot). Each
  player deals once: a game is as many rounds as players (owner decision,
  2026-11-24: no rotations setting; "Run it back" plays another).
- **Who can propose:** anyone, unless the host turned Jackblack off for members
  (`jackblackEnabled`, on by default; the host can always propose it). "Only
  the host starts bets" applies too. The
  proposer is the first player; like anyone in, they can leave before the
  deal, which takes them out completely (owner decision, 2026-11-24).
- **Ante and join window** are the shared wager slider (0.10–10 points a
  hand, or 0 for a 4fun game: hands still win, lose or push, but totals stay
  at 0) and the shared window
  tabs (default 1 minute, every mode; owner decision, 2026-12-14). Players join or leave until the deal, within the proposer's
  players range (the dealer counts); fewer than its minimum at the deal
  washes the game.
- **Rules**, set by the proposer, each held to a minimum and maximum (the
  server refuses anything outside them; missing ones take the default):

  | Rule | Range | Default |
  |---|---|---|
  | Doubling | on/off (any two cards, after splits too) | on |
  | Splitting | on/off (one split a round at most; owner decision, 2026-12-09) | on |
  | A natural wins | 3:2 or 6:5 | 3:2 |
  | Decision timer | 10–60 s | 30 s |
  | Players (min–max, one slider) | 2–7 | 2–7 |

- **A round**: a fresh shoe of 1–8 decks, its size drawn at random for that
  round (owner decision, 2026-11-22; there's no Decks rule), shuffled on the
  server and never sent (see "Shuffle audit"); two cards to every seat and the dealer, the
  dealer's second face down. On an ace or ten the dealer peeks: a dealer
  natural ends the round (seat naturals push, the rest lose). A seat's
  natural is done at once.
- **Turns, as at a card table** (owner decision, 2026-11-26; replaces lockstep
  steps, see the fairness rule's exception): starting with the seat after the
  dealer and going round, one player at a time plays every hand of theirs
  (splits included) to the end before the next goes: hit, stand, double (one
  card, stake doubled) or split (equal values, once a round when splitting is on; split aces get
  one card each and can't be re-split; a split 21 isn't a natural). Each move
  is dealt at once and everyone sees it. Each decision has its own timer;
  running out stands that hand and play moves on. Reaching 21 stands
  automatically, and a seat whose hands are all done (a natural, say) is
  skipped.
- **Dealer's turn**: when no seat has a hand left, the round's dealer taps
  one button that does what the rules require: **Flip**, then **Hit** while
  under 17, then **Stand** (soft 17 stands). A bust settles by itself; an
  idle dealer's turn plays itself out when the timer runs out. No dealer turn
  when every seat hand is bust or a natural already counted.
- **Results** per hand against the round's dealer: win 1:1, natural 3:2 or
  6:5 (rounded down to the cent), push 0, lose or bust −stake. Each player's
  results add up over the game; the ledger gets each player's total at the
  end (zero-sum).
- **Free points** (owner: assume the worst): each player's worst case is
  held as pending while the game is on: every round they sit, a hand split
  (when splitting is on) and both hands doubled and lost; every round they deal, every other seat
  winning the most a seat can (that worst case, or a natural). That is
  (hand worst case + dealer's worst per seat) × (players − 1).
  It's checked against the joiner's free points when they join (and when
  proposing, for two players). At the deal, players are seated first come,
  first served for the final count: each joiner in turn is dealt in only if
  they and everyone already seated can cover the worst case for the larger
  game, so a later joiner never pushes out an earlier one (fairness audit,
  2026-12-22).
- **Between rounds** (owner decision, 2026-11-22): the finished round stays up
  for 4 seconds (phase `results`): the dealer's final hand and every player's
  result for that round, no seat's cards, then the next round deals. The
  last round pauses the same way (owner decision, 2026-11-26), so everyone sees
  the final dealer's hand or bust, then the final standings and Run it back.
- 4fun games play the same with no points moving.
- Jackblack is never picked: `PUT /bets/{id}/pick` on a Jackblack bet is 400
  `invalid_choice` (joining is the only way in).

**Who sees what (owner decision, 2026-11-25; replaces 2026-11-22's "own seat
only").** Every seat's cards are face up for everyone, players, the dealer and
members not playing alike, as at a real table: each round's shoe is fresh and of
a random size, so seeing them doesn't help counting, and everyone sees the same.
Whose turn it is is public too (`turnId`). Only the dealer's hole card stays
hidden until it's turned over. The server enforces this in
`GET /bets/{id}/game`, so it can't be read from the network.

**Shuffle audit (owner decision, 2026-11-22).** Shared by the card games
(Jackblack's shoe each round, Hold'em's deck each hand). At the deal the server
draws every round's secret: a deck count (Jackblack: 1–8 at random; Hold'em:
one) and a 32-byte seed. The ticket shows
each round's commitment from the start, the SHA-256 hex of
`cards-v1|<round>|<decks>|<seed hex>`; the deck count and seed are
revealed only once the game is over. The shoe is a fixed function of the
secret, so anyone can replay it: cards in order (per deck, suits S H D C, ranks
A 2–9 T J Q K); a word stream where block k is the SHA-256 of
`cards-v1|<seed hex>|<pass>|<k>`, eight 32-bit big-endian words per
block; a uniform number below b by drawing words until one is below
2^32 − (2^32 mod b), then taking it mod b; Fisher–Yates from the last card down
(swap card i with uniform(i + 1)). The first card is the top. Pass 0 is the
shoe; a round that runs through it continues with pass 1, 2…. Details checks
each finished round in the browser: the secret matches its commitment, and the
cards dealt are exactly the top of that shoe. In code: `bets/CardShuffle` and
`features/bets/card-audit.ts` (the same steps; tests pin the same values on
both sides).

In code: `bets/JackblackRules` (limits and worst case), `bets/JackblackGame`
(the pure game), `bets/JackblackService` (propose, join, deal, steps, the
dealer, timeouts, results), `bets/CardGameWorker` (deals and timeouts every
second, for both card games), on the shared plumbing in `bets/CardGames` (seats, storage, locking, the
move frame and the results; tables `card_games` and `card_players`). Tests: `JackblackGameTest` (including 400 random games checked
zero-sum and inside the worst case), `JackblackIntegrationTest`; client
`features/bets/jackblack.ts` and its test.

## Run it back

Owner decision, 2026-11-24. A finished Jackblack or Hold'em game (resolved or
washed) offers **Run it back**: the first tap proposes the same game again,
same rules and stakes, with the default 1-minute join window and the tapper in it
(`POST /bets/{id}/rematch`, which needs the same proposal permission and
free points as proposing). Later taps join that one rematch, so a game has at
most one (`bets.rematch_of`, unique). It deals like any game: with fewer than
its minimum players when the window closes, it's called off. The finished
game's reads carry `rematch` (its id, status, join deadline and whether you're
in). In code: `bets/CardGameRematch`; test `JackblackIntegrationTest`.

## Hold'em

Owner decisions, 2026-11-22. No-limit Texas hold'em, played on its ticket
like Jackblack:

- **One cycle.** A game is one hand per player at the deal (owner decision,
  2026-11-24: no rotations setting; "Run it back" plays another). Seating is
  shuffled at the deal; the button starts on the first seat and moves one seat
  each hand, and everyone plays every hand. Heads-up the button is the small
  blind and acts first before the flop only; otherwise the two after the
  button post the blinds and the player after the big blind acts first.
- **Stakes.** The shared wager slider is the big blind (0.10–10 points; the
  small blind is half), or 0 for a 4fun game, which plays with chips worth
  nothing (1.00 a big blind).
- **Stacks** (owner decision, 2026-11-26; replaces 100-big-blind buy-ins and
  the rebuy). Every hand starts everyone on the same stack of 10 big blinds.
  Chips that carried from hand to hand gave some seats an edge (who you sat
  after, who could run out first); with a fresh stack each hand nobody busts
  out, nobody is short-stacked by earlier luck, and each hand is fair on its
  own.
- **Who can propose:** anyone, unless the host turned Hold'em off for members
  (`holdemEnabled`, on by default; the host can always propose it); "Only the host
  starts bets" applies too. Players
  join during the join window, within the proposer's players range (2–9 on one
  slider, default 2–9; fewer than its minimum at the deal washes the game);
  anyone, the proposer included, can leave before the deal.
- **Betting.** No-limit, in turn: fold, check, call, raise (at least the
  current bet plus the last full raise) or all in (offered only when it's more
  than a call; otherwise Call already puts your stack in). An all-in for less than a
  full raise doesn't reopen raising to players who already acted (they may
  call or fold). The turn timer is the proposer's (10–60 s, default 30); when
  it runs out you check if you can, otherwise fold. While it isn't your turn
  you can arm a pre-move, Check/Fold (check if you can, otherwise fold) or
  Call any (check or call whatever the bet is); the server keeps it, only you
  see it, and it's played the moment the action reaches you, for that one
  decision. When at most one player
  can still bet, the rest of the board comes out with no more betting.
- **Pots.** One pot each hand: everyone starts on the same stack, so all-ins
  are always equal and no side pot forms (the engine still builds side pots
  from what everyone put in, should stacks ever differ). Folded chips stay in
  but folded players can't win. A pot splits evenly between the best hands;
  chips that don't divide go one each to its winners in a random order (fixed
  by the hand's secret, so it replays the same). An uncalled bet comes back.
- **Showdown.** Everyone still in shows their cards; there's no mucking,
  since the audit reveals every hand once the game is over anyway (owner
  decision, 2026-11-23). Folded hands are never shown during the game. A
  finished hand stays up for 5 seconds before the next deal.
- **Result.** What each player won or lost over the hands (each hand's end
  stack minus the starting stack), shown as it adds up (`totals`); the ledger
  gets everyone's total at the end (zero-sum).
- **Free points.** Losing the whole stack every hand is the worst case:
  10 big blinds × the number of players (one hand each). It's held while the
  game is on: checked when proposing (for the fewest players) and when
  joining, and at the deal players are seated first come, first served, as in
  Jackblack. The balance what-if shows a Hold'em game's best case as every
  other player's worst case.
- **Who sees what.** Never the deck; only your own hole cards while a hand is
  on. Stacks, bets, the board, the pot and whose turn it is are public, as at
  a real table. Members not playing see everything public and no hole cards.
- **Shuffle audit.** Each hand's deck is one 52-card deck from its own secret
  (see "Shuffle audit" above). Once the game is over every secret is revealed,
  and with it every hand, folded ones included; Details says so up front and
  checks each deck in the browser.
- Hold'em is never picked: `PUT /bets/{id}/pick` on it is 400.

In code: `bets/HoldemRules`, `bets/HoldemGame` (the pure game),
`bets/HandEvaluator`, `bets/HoldemService`, `bets/CardGameController`,
`bets/CardGameWorker`, `bets/CardGames`. Demo bots play it with `demo/HoldemBot`. Tests:
`HoldemGameTest` (including 500 random games checked zero-sum, no negative
stacks, every hand played and nobody down more than a stack a hand),
`HandEvaluatorTest`,
`HoldemIntegrationTest`, `HoldemBotTest`; client `features/bets/holdem.test.tsx`
and `card-audit.test.ts`.

## Share links

Implemented 2026-12-25 (owner decisions). Two links to copy and send, each
for **one person** and for **7 days**:

| Link | Who makes it | Accepting it |
|---|---|---|
| Friend link | Anyone, from the share button beside Sign out (every page but a table's) | The two follow each other, so they're friends |
| Table invite link | Only the table's host, from the share button at the top of the Host tab | The person joins the table, with the usual chat line; it doesn't make anyone friends |

- Every tap makes a new link, so inviting five people takes five.
- Opening a link shows what it does and who it's from. Nothing changes, and
  the link isn't used up, until they accept.
- Accepting is the person's own choice, so their invite settings don't apply.
  Joining cancels a request they had waiting for that table. The
  [membership limits](#membership-limits) do apply: at one, joining is refused
  and the link still works afterwards.
- Someone already friends, or already at the table, doesn't use it up.
- A link stops working when it's used or 7 days old, while there's a block
  between the two, while its maker is frozen, and when its maker's account is
  deleted. A table link also stops when the table is deleted or its maker is
  no longer the host. Every reason gets the same answer (404), so it tells
  nobody which. Your own link says it's yours (409 `own_link`).
- Removing someone doesn't cancel links the host sent that nobody has used, so
  a removed player holding an unused one could join again.
- A link never skips sign-up: someone new still needs the admin's approval.
  Their browser keeps the link until someone signed in has been shown it, or
  signs out.
- Waiting for the admin doesn't use up the link's time (owner decision,
  2026-12-26): the sign-up request remembers the link they opened, if it still
  worked then, and letting them in starts its 7 days again. It isn't reserved
  for them, so someone else can still use it first. Opened after they asked to
  join, or in another browser, a link just runs its own 7 days.
- The address is `/invite/<token>`, a random UUID. Only its SHA-256 is stored
  (`share_links`), and rows are deleted hourly once 7 days old, used or not
  (`social/InvitationExpiry`; one a sign-up request came from is kept until
  the admin decides), or with either person's account.

In code: `social/ShareLinks`, `social/TableJoin` (joining a table, shared with
accepting a request), `social/SignupShareLinks` (sign-up's side), client
`features/social/share-links.tsx`.

## Membership limits

Implemented 2026-11-16 (owner decisions). Every list one person or table can
grow is capped, so no one can flood someone else's tables, requests or a
table's member list. The numbers live in `common/MembershipLimits`; each is
counted under the lock the writer already holds (the user row for a person's
counts, the table row for a table's).

| Limit | Value | When it's reached |
|---|---|---|
| Open tables per account | 100, hosting or not; deleted (archived) tables don't count | Creating a table returns 409 `table_limit` ("You're at 100 tables. Leave one first."). Accepting a request returns the same and the request stays waiting. The host's add (open or request) is `not_added`, and no request is sent. |
| Members per table | 500, the host included | Adds are `not_added`. Accepting a request returns 409 `table_full`, and the request stays waiting. |
| Waiting requests per account | 100 | A new request is `not_added` (none is created). |
| Request lifetime | 30 days from sending | The request no longer appears, can't be answered (409, like a cancelled one), doesn't count toward the 100, and doesn't block a new request to the same table. Reads check the age directly; an hourly job (`social/InvitationExpiry`) and new requests mark old rows `EXPIRED`. |

Matching retries of a successful create or accept still replay after a limit
is reached. The caps also bound reads: `GET /tables` returns at most 100
summaries (name, emoji, your role and permissions, a four-member preview and
the member count, never whole member lists), and `GET /me/invites` at most
100 requests with the same kind of preview. `GET /tables/{id}` still returns
the full table (up to 500 member ids). The client mounts long lists 20 at a
time as you scroll (tables, requests, peers, members, followers to add).

The pace is limited too, per account (rate limits, see
[Limits and events](/limits-and-events)): 10 new tables an hour, 30 add-member calls an
hour (each up to 100 people), 60 friend links and 60 table invite links an
hour, and 30 follows or unfollows a minute. Followers
have no cap: a follow is the follower's own choice, and following is already
rate limited. A table's members can be searched by username on the server
(`GET /tables/{id}/members?q=`, 50 at a time), so a 500-person table is never
loaded profile by profile to find someone.

## Sports outcomes and host overrides

Implemented (dev) for the score modes (2026-11-14), and for the player modes
and Next Score (2026-11-15): proposals on a stored game, locking, automatic
results and washes from the feed, and the host override; Predict Drive (NFL
only, on plans with play-by-play) since 2026-12-19. Sports bets resolve from the
feed (ADR 0004, ADR 0005); [Player stats](/player-stats) has how each player
mode, Next Score and Predict Drive decides.

Implementation notes:

- The server builds a score-mode bet's question and choices from the stored
  game: Totals "AWY + HOM combined: over or under L?" with Over and
  Under; Spreads "HOM ±S, who covers?" (a 0 spread: "Who wins, AWY or
  HOM?") with the team abbreviations as choices, away then home, in the scoreboard's and the cover widget's order (owner decision, 2026-12-22). Choices never carry the line or a target; the question
  does (owner decision, 2026-12-09). Lines
  go in steps of 0.5 (owner decision, 2026-12-18; they ended in .5 before), so
  a whole-number line can push, which washes; the form steps a half point at
  a time. King Of The Hill targets are whole numbers,
  one per player (`config.targets`, in `config.players` order). One shared
  target reads "First to N stat: A or B?"; different targets read "First to
  their stat target: A (30) or B (25)?". Either way the choices are the two
  names and Neither.
- A pregame bet's picks close at its window's end or 10 seconds before the
  game's scheduled start, whichever is first, so its [exit
  window](#exit-window) ends by the start. Proposed less than 10 seconds
  before the start, it's a live bet. A delayed start never reopens picks.
- The resolution worker checks a game's Pending sports bets as soon as the
  feed changes that game, and every Pending sports bet every 2 minutes for
  results that come due with time, without locking anything until a result is due, then settles them in their own
  transaction. Feed results have no `called_by`. The grace period after Final
  is 20 minutes. Wash reasons: "Push", "Game canceled or postponed", "Game
  suspended for more than 48 hours".
- Overrides: `POST /bets/{id}/override` (current host; sports modes only). An
  Active bet locks first. A correction appends compensating ledger entries so
  each user's sum is the new result. The bet records `overriddenBy` and
  `overriddenAt`, and chat shows `<host> set “<question>” to <choice>` or
  `<host> washed “<question>”`.

**The host has the final say.** The host is the person the table trusts to be fair
and to run the table's points, so the host may override any sports bet
outcome until the result is in a standing, including on bets they are part
of (owner decision, 2026-12-03; the sports modes' (i) info says so). A result
is final once one of the bet's players has a standing recorded after it
resolved (`TablePoints.RESULT_FINAL`; 409 `result_final`): Settle table, or
one of them leaving or being removed, which always records a standing.

Automatic resolution, before any override:

| Situation | Automatic outcome |
|---|---|
| Game canceled, postponed or abandoned while the bet is Active or Pending | Wash |
| Game delayed or rescheduled | Stays Active; locks at the actual start, the first time the feed reports it live |
| Game suspended | Settles normally if it finishes within 48 hours; otherwise washes |
| Tie on a bet with no tie choice (for example an NFL moneyline) | Wash |
| Feed reports Final | Settles after a grace period of about 15–30 minutes, so quick stat corrections land first |
| Score corrected after the bet resolved | No automatic re-settlement |
| Feed outage or `unknown` status | Never settles automatically; waits, and washes if there's still no result 48 hours after the scheduled start |
| Player prop whose player did not play | Wash |
| Proposal after the game is Final, canceled or postponed | Rejected |

Sports bet rules (decided 2026-11-14):

- **Live and pregame:** a sports bet can be proposed any time until its game is
  Final, canceled or postponed, with the usual 30–600 second pick window. Picks
  lock when the window ends, or when the game starts if that comes first.
- **Whole-game totals:** player and score modes count the whole game's totals,
  whenever the bet was made. No baseline is snapshotted.
- **Overtime:** stat and score modes have an "Overtime counts" setting chosen
  by the proposer, on by default. Off means the result is decided at the end of
  regulation.
- **King Of The Hill:** each player has their own stat and their own target (the
  proposer can set them apart, as a handicap or to race different stats, such
  as one player's points against another's rebounds; by default player 2's
  stat and target follow player 1's). Each target must be above that player's
  current number in their stat when proposed. The first player to reach their
  own target in their own stat wins. If either player reaches their target before
  picks lock, the bet washes. If both first reach their targets in the same feed
  update, the play-by-play tells who got there first, for NBA points and threes
  counted from scoring plays (owner decision, 2026-12-19); otherwise, or when
  the plays don't cover that update within two minutes, the bet washes. If neither reaches theirs by the end, Neither wins.
  Every picker sees both stats and targets before choosing, so different ones
  give no one an edge.
- **Lines:** Totals, Spreads and Player Props lines go in steps of 0.5 (the
  server refuses anything between). A whole-number line can push: the bet
  washes with every pick's points back, so nobody gains from it. A live total
  starts above the combined score, and a player's line above their number,
  since a line at the current number would already rule out Under.
- **Suggested and projected lines** (owner decisions, 2026-12-18, 2026-12-19
  and 2026-12-23). The form starts a Totals or Spreads line at the median
  sportsbook line (prediction markets left out), and a Player Props line at the
  median prop line. A season average never starts a line: players read the
  number as a market line, and a player who's out has no line at all (owner
  decision, 2026-12-23). Without a prop line the line starts at its lowest and
  the form shows the draft's note as a toast ("No line for Steph Curry right
  now. Set the line yourself."); NFL touchdowns never have one. A line
  is only used while it's fresh: its newest source changed within 2 minutes in
  a live game, or within an hour before the game. A median between two
  half-points goes to the nearest one, and halfway to the one ending in .5. A
  live line below what's already happened is raised to the lowest allowed.
  Without a suggestion the proposer sets the line ("Set a line"; the slider
  waits at a typical line for the league). The form tags a followed
  suggestion "Suggested". For Spreads,
  Totals and Player Props, the bet's Live stats end with a "Suggested line"
  row: the fresh median line when proposed, at lock and now (stored beside the
  live-stats numbers in `bets.baseline` as `suggestedLine`; "–" when none is
  fresh). Once the bet is called, its Result is the last line recorded then,
  however old. A spread's is the home team's. It shows only in Details, never
  on game cards or tickets, and plays no part in the result. User-facing text never names a book or shows
  odds, prices or links. A King Of The Hill target starts at the next whole
  number above the player's prop line (24.5 makes 25), never under their
  current number; with one stat for both, the shared target is the higher of
  the two, and only when both players have a line. Without a line the target
  starts at a floor per stat (owner, 2026-12-22), so an early-game or bench
  pick isn't "First to 1 point": NBA points 10, rebounds 5, assists 5, threes
  2, steals + blocks 2; NFL passing yards 150, rushing and receiving yards 40,
  receptions 3, touchdowns 1 (`KingOfTheHillMode.TARGET_FLOORS`), with the
  same toast naming the player. It's tagged "Suggested" only when lines set
  it. The proposer can still set any target above the current number.
- **One check for the form and the proposal.** `bets.SportsDraftService` works
  out a sports proposal's terms: the question and choices, every problem (one
  sentence each, with its field), each number's range and step, and the
  suggested line or targets. The propose form reads it from
  `GET /modes/{mode}/draft` and shows what it says; `POST /tables/{id}/bets`
  runs the same code and refuses the first problem (409 `invalid_terms`).

Host override:

- A host may **wash** a bet or **set its result** to any of its choices at any
  time while it is Active, Pending or resolved with points not yet settled. The
  server does not ask for or judge a reason.
- An override may replace an automatic outcome, including an automatic wash,
  and may correct an earlier resolution. Corrections append compensating,
  zero-sum ledger entries; they never edit or delete earlier entries.
- Overrides apply immediately, are recorded with the acting host and time, and
  post an attributed system chat message naming the bet and the new outcome.
- Overrides are part of the shared transactional lifecycle: they recheck that
  the actor is a current host, lock affected users before bets, and are
  idempotent like other mutations.

Interface: the host override is the ticket's outcome menu (the bet's choices
plus a wash). In dev, scenario files and recorded chunks drive sports results
(see Dev sports data).

Open:

- A table setting for whether the host may override bets they're in may be
  added later.
- Showing host-modified outcomes on the standings card (for example a
  details popup) may be added later.
- Whether the same host override applies to U2Pick results is not decided;
  U2Pick follows its settler rule.
