# Demo world

The dev backend always comes up as a lived-in app: 250 demo users with their
own play styles (200 regulars and a 50-person crowd), three main accounts at different stages, games that are
always live, and bots that react to what you do (owner decisions,
2026-11-14). Production never has any of
it. There's no switch: it's the dev profile, and **Reset** on the Dev page is
how you get a clean slate.

## Signing in

There are no dev passwords. In the dev profile, the sign-in page looks like
production's: one **Continue with Google** button. Without a Google client
configured (the default; see [Backend](/backend#google-sign-in)), it signs you
in as the demo **admin** (`POST /dev/demo/sign-in` without
a user), and every player card in the admin portal has **Sign in as**, which
switches to that player (the same endpoint with their id). `provision-dev.sh --init` makes only the signing and
retry keys.

The demo is on exactly when `pvpicks.demo.enabled` is true, which only
`application-dev.yml` sets (tests turn it off). Nobody has a password.

## The main accounts

| Account | State after a reset |
|---|---|
| `newbie` | Completely fresh: no friends, follows, tables, tickets, chat or standings. |
| `intermediate` | 9 friends, 3 tables, 8 settled tickets from the last 45 days; his own table was settled once and every standing he's in is ticked Settled. No Active or Pending bets, no blocks or reports. |
| `pro` | 60 friends and 15 tables (2 more inviting him), including Mosh Pit, the big table (below). Blocks people and is blocked by people who share his tables. About 300 tickets over 90 days of evenings. Friend tables start everyone at 100, 200 or 500 points and are settled every two weeks; standings older than a week are mostly ticked Settled (some still open), the latest open. A reset between midnight and about 5 a.m. New York time leaves out yesterday's evening when its games aren't over yet, so every past ticket is settled or washed. Kept near **20 Pending and 5 Active** bets. |
| `admin` | The [admin dashboard](/admin): 6 open reports, 5 pieces of feedback, every demo player to audit, the bots' traffic in Perf, and the demo games in Sports. |

Active means a bet is still taking picks (a 30–600 second window); Pending
means it's locked and waiting for its result. Neither count can be fixed, so
the bots hold them:

- **5 Active:** when fewer than five bets are open in the pro's tables, a demo
  user there proposes one.
- **20 Pending:** a reset seeds 20, locked over the last few hours: U2Picks,
  and every third one a score bet on a live demo game. Demo users call U2Pick
  results 5–30 minutes after lock, but hold back bets the pro is in while he
  has 20 or fewer Pending. Score bets settle from their games, so the count
  dips when a demo game ends and climbs as you join bets.
- **Jackblack.** About one proposal in seven is a Jackblack game (where the
  table has Jackblack on), with rules varied a little,
  an ante up to 2 points and a 60-second join window. Bots join open games
  like they join bets (`joinBetChance`), choose each step 1–3 seconds after
  the cards come out with a simple basic strategy (`demo/JackblackBot`:
  split pairs by the usual chart (aces and eights always; nines, sevens,
  sixes, fours, threes and twos against the right dealer cards; never tens
  or fives), so splits come up every few dozen hands, double 10 or 11 against a weak dealer card, stand
  on 17+, soft 18+, and 13–16 against a dealer 2–6), and tap the dealer's
  button a moment after each card on their rounds. They never "pick" on
  Jackblack.

## Demo profiles

Every demo user has a `DemoProfile`. Each parameter has a sensible default,
and an archetype changes only a few of them; each user then gets small random
variation from a fixed seed, so a reset rebuilds the same world.

| Group | Parameter | Default | Meaning |
|---|---|---|---|
| Social | `followBackChance` | 0.7 | Follows you back after you follow them. |
| | `inviteAcceptChance` | 0.6 | Accepts a table invitation. |
| | `followsPerDay` | 0.1 | Follows someone new on their own. |
| | `blockChance` | 0.02 | Blocks a table-mate whose trash talk they saw. |
| | `reportChance` | 0.01 | Reports that trash talk. |
| Betting | `joinBetChance` | 0.5 | Picks on an open bet they can see. |
| | `proposalsPerHour` | 0.3 | Proposes a bet in one of their tables. |
| | `modes`, `leagues` | all | Modes and leagues they propose (`u2pick`, `totals`, `spreads`). |
| | `pickStyle` | `RANDOM` | `FAVORITE`, `UNDERDOG`, `HOME` or `RANDOM`, from the bet's terms alone (a U2Pick's favorite is its first option, its underdog the last): bots never see open picks. |
| | `wager` | 1–5 pts | Wager range when they propose (the bet rule caps it at 10). |
| | `reactionSeconds` | 10–120 | Delay before acting, so nothing happens instantly. |
| Chat | `messagesPerHour` | 0.5 | Messages in each of their tables while online. |
| | `gifChance`, `reactionChance` | 0.15, 0.2 | GIFs instead of text; reacting to messages. |
| | `trashTalkChance` | 0.3 | A canned line after a win or loss. |
| Settling and activity | `settleStyle` | `PROMPT` | `PROMPT`, `SLOW`, `LENIENT` or `STRICT` as a host: how soon they tick Settled and top players up. |
| | `activeHours` | all day | When they act (New York time; the same start and end means all day). |
| | `onlineChance` | 0.9 | Share of their active hours they're actually around. |

Archetypes (each changes only what's listed):

| Archetype | Changes |
|---|---|
| Casual | Nothing; the defaults. |
| Degen | `joinBetChance` 0.9, `proposalsPerHour` 1.5, `wager` 5–10, `messagesPerHour` 1.5. |
| Lurker | `joinBetChance` 0.2, `messagesPerHour` 0.05. |
| Sharp | `pickStyle` `FAVORITE`, `settleStyle` `PROMPT`, `trashTalkChance` 0.05. |
| Troll | `trashTalkChance` 0.8, `blockChance` 0.1, `reportChance` 0.1, `settleStyle` `STRICT`. |
| Friendly | `followBackChance` 0.95, `inviteAcceptChance` 0.9, `settleStyle` `LENIENT`. |
| Maniac | The crowd only, never drawn for regulars: `joinBetChance` 0.95, `proposalsPerHour` 2, `wager` 5–10, `reactionSeconds` 3–30, `messagesPerHour` 4, `gifChance` 0.25, `reactionChance` 0.3, `trashTalkChance` 0.9, `onlineChance` 1, and `blockChance` and `reportChance` 0 so the noise stays in the table instead of the moderation queue. |

Usernames are generated handles that fit the 3–15 character rule. Chat lines
are canned, not AI-written.

## Mosh Pit: the big table

Mosh Pit simulates a big group. The pro hosts it, and he's its only host.
Its other 50 members are the crowd: demo users who exist only for this table,
all with the Maniac archetype. They follow each other a lot but aren't the
pro's friends.

- **Bets.** The crowd keeps 6 to 12 bets open there, on its own budget, so
  the pro's other tables still keep their five. Nearly everyone joins each
  bet within seconds, at 5–10 points, so a bet usually has 40 or more
  pickers.
- **U2Pick calls.** The pro is the only host, so the crowd's U2Picks there
  use the "anyone" settler rule and get called 5–30 minutes after lock.
  Otherwise each one would wait on him.
- **Chat.** About 200 messages an hour, plus reactions. Trash talk is capped
  at three lines per settled bet in every table.
- **Points.** Everyone starts at 500. No demo user hosts Mosh Pit, so its
  top-ups and Settle table wait for the pro.
- **History.** It has none. The seeded past and Pending bets stay in the
  pro's other tables, so his story above is unchanged and it starts empty
  after a reset. The bots fill it within a minute or two.

The table's id is fixed (`DemoWorld.CROWD_TABLE`). The crowd is generated after
the regulars from the same seed, and its table is seeded last with its own
random source, so adding them left the rest of the world exactly as it was.

## Bots

`demo/DemoBots.java` wakes every `pvpicks.demo.bots.tick` (5 s) and lets
demo users act through the same services real requests use. Each bot signs in
for a real session (`PasswordlessSignIn.session`), so every rule applies to
it: pick windows, permissions, blocks, invite preferences and free points. Online status comes from `activeHours` and `onlineChance`,
and holds for 15-minute stretches. Decisions are made once per thing (a bet,
a follow, an invitation) and carried out after the bot's reaction delay. What
they do:

| When | What | Where |
|---|---|---|
| An open bet they can see | Join it (`joinBetChance`), picking a side by `pickStyle`, before it locks | Tables with newbie, intermediate or pro |
| At their own pace, or to top up | Propose a sports bet on a live or upcoming game (dev or real) in any mode they like (`modes`): score modes, Player Props, King Of The Hill (games with players; each player's own stat half the time), Next Score (live NFL); or a canned U2Pick | The pro's tables only, so intermediate keeps a quiet history |
| A U2Pick locked 5–30 minutes ago | Call the result, if its settler rule allows them | Tables with a main account |
| Six or more results since the table was last settled | The demo host taps Settle table, at most hourly | Tables a demo user hosts |
| A player down by more than three quarters of the start | The demo host tops them up a few minutes later (a `STRICT` host half the time) | Same |
| A standing recorded with them, not ticked | Tick Settled: `PROMPT` and `LENIENT` within minutes, `SLOW` and `STRICT` within hours. Players who are up on the host are often left for later, except by a `LENIENT` host | Same |
| Online | Chat (`messagesPerHour`, `gifChance`), react to recent messages (`reactionChance`) | Tables with a main account |
| A bet they were in settles | Trash talk (`trashTalkChance`); others may report or block the talker | Same |
| Someone follows them (after the bots started) | Follow (`followBackChance`) | Anywhere |
| An invitation | Accept (`inviteAcceptChance`) or decline | Anywhere |
| Now and then | Follow someone (`followsPerDay`): other demo users, sometimes the pro | Anywhere |

The seeded world stays as seeded: follows that existed before the bots
started never get followed back, and newbie only gets bots if you put him in
a table. The Dev page shows what the bots have done since they started (each
action with its outcome, e.g. `pick updated × 12`). Bot state is in memory, so
a backend restart or a reset starts them over. Turn them off with
`pvpicks.demo.bots.enabled=false`.

## Demo games

`demo/DemoGames.java` keeps three games on the board at all times: two NBA
slots and one NFL slot, staggered. Each slot loops every 100 minutes through
a 15-minute pregame, 75 minutes live and 10 minutes final, and each loop is a
new game (`NBA-DEV-demo-nba1-<loop>`) with its own teams and scores. Each
slot also lists its next two loops as scheduled games, so about three hours
of demo games are always upcoming.

The teams are all 30 NBA and 32 NFL clubs (owner decision, 2026-12-19). A
league's slots take turns through rounds of every club: each club plays once
a round in a seeded shuffle, and two demo games at once never share a club.
A round is 15 NBA games (about 12.5 hours over the two slots) and 16 NFL
games (about 27 hours). They go
through the real dev game sync, so score bets on them lock and settle like any
other, and they're marked DEV. A game's state is a pure function of the clock,
so there's nothing to save and a restart picks up mid-game. NBA games end
around 115 a side and NFL around 24, never tied (no overtime in the demo).

The players are the clubs' real rosters, as the sports feed keeps them
(`demo/DemoRosters.java`), so a bet typed about a real player lands on that
team's demo game, nicknames included. The best eight by season average start
and score (NFL: the demo's quarterback, backs, receivers, tight end and
kicker roles); everyone else is listed as not playing. A pregame demo game
waits for the real rosters (dev keeps the last ones it loaded; after a wipe,
one run with the real feed switched on loads them, see Getting started); a
game that tips off before then keeps eight made-up players a side to its end.
Every live or finished demo game has a box score built from the same
minute-by-minute scoring: points (NBA) or touchdowns, field goals and extra points (NFL, the
kicker carries the kicks) follow the score, and the other
stats grow with the clock. So the player modes and Next Score work on demo
games at any hour.

Finished dev games leave the ticker an hour after they end. The scenario files
and recorded chunks on the Dev page still work alongside them (see
[Dev sports data](/dev-sports-data)).

In code: `demo/DemoProfile.java` (parameters, defaults, archetypes),
`demo/DemoRoster.java` (the generated users), `demo/DemoWorld.java` (what a
reset seeds), `demo/DemoHistory.java` (the past), `demo/DemoGames.java`,
`demo/DemoBots.java` (the loop), its planners (`BetBots`, `CardGameBots`,
`SocialBots`, `SettlingBots`) on one scheduler (`BotKit`), and
`demo/BotMind.java` (their decisions).

## Seeded history

`demo/DemoHistory.java` plays the past out through the real services, then
backdates it: someone at the table proposes (a canned U2Pick, or a score bet
on a made-up past game, `NBA-DEV-history-<n>`), the main account and some
demo users pick, the bet locks, and the host calls it or the game settles it.
Every two weeks each of the pro's tables taps Settle table, standings older
than a week are mostly ticked Settled, and the host tops up anyone who ran
low. Bets, picks, ledger, top-ups and standings are consistent by
construction; only timestamps are rewritten afterwards. Chat positions,
sessions and standings are normally immutable, so their guards are off only
inside the backdating transaction. Ledger rows keep the time of the reset
(nothing shows them).
One main account's history never includes
another's picks, which keeps intermediate's short. A reset takes about 15
seconds.

## Reset

**Reset data** on the Dev page (the flask icon beside the logo, which works signed out too):

1. pauses the bots;
2. wipes app data: users, sessions, social, tables, bets, chat, ledger,
   points, moderation, feedback and the limit counters, in one transaction that retries up to 5 times if it deadlocks with a background job;
3. keeps sports data (real games, players and stats) so the ticker isn't
   empty, and request timings (`perf_minutes`);
4. reseeds the world in one transaction, then the history through the
   services, and clears the bots' sessions, plans and decisions;
5. signs everyone out, you included, and returns you to the sign-in page.

The backend also seeds an empty database (no users) on startup. The ledger,
`table_sessions` and `standings` are append-only (a standing's Settled tick
aside) and refuse TRUNCATE; reset turns their user triggers off only inside
its own transaction.

## Not covered

- Bot state is in memory: a backend restart starts the bots over (the world
  and games are unaffected).
