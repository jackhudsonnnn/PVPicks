# Dev sports data

Test sports bets without waiting for a real game. The dev backend can feed
made-up or replayed games into the same pipeline the live feed uses, so bets
on them lock, resolve, settle and show up in the ticker exactly like real
ones. Dev profile only.

There are two kinds of source:

- **Scenario files:** small hand-written JSON files you edit while they run.
  Change a score, a stat, a line, an injury tag, a play or the status, save,
  and the next tick (every 2 s) picks it up. Steps can also script changes
  over time.
- **Recorded chunks:** short stretches (about 20 minutes) cut from real
  recordings, replayed at 0.5× to 8× with pause and restart. Each has a title
  and a description saying what happens in it.

## Using it

Open **Dev data** with the flask icon beside the logo; it appears only when the
backend has dev data enabled. Each scenario and chunk is listed with its title, description and
league, plus Start, Stop and Restart; chunks also have Pause and speed. A
running source shows its games and players, or what's wrong with the file
(the last good state stays in place).

Running sources add **dev games** next to the real ones:

- Ids are `NBA-DEV-<source>-<game>` or `NFL-DEV-<source>-<game>`.
- They're marked **DEV** in the ticker and the proposal sheet's game picker.
- Start times are relative to when you pressed Start, so they show up today.

Dev runs on these and the demo's games: it polls real games only when started
with `PVPICKS_DEV_REAL_SPORTS=1` (dev shares the key with production; see
Getting started), and then a real bet still settles while you test. Dev games
never mark the real feed healthy, but they still show when the real feed is
off.

Stopping a source leaves its games at their last state. Restart replays it
from the beginning, and run state doesn't survive a backend restart. A
typical check: start a scenario, propose a bet on its game, pick, let it lock,
then edit the file to finish the game and watch the bet resolve (score bets
wait 20 minutes after Final, as live).

## Where the files live

| Path | What | In git |
|---|---|---|
| `dev/sports/scenarios/<name>.json` | Scenario files | Yes |
| `dev/sports/chunks/<name>/chunk.json` and `responses/` | Recorded chunks | No: cut from provider data, like the recordings |
| `dev/sports/samples/<league>/` | One response from each GOAT-only endpoint (play-by-play, odds, props, box scores), sampled once during the trial | No: provider data |
| `recordings/sports/<league>/<New York date>/` | Raw recordings chunks are cut from; a day's folder is removed once its games are cut | No |

Compose mounts `dev/sports` read-only at `/dev-sports` and sets
`PVPICKS_DEV_SPORTS_DIR`. Leave it unset to turn dev data off.
`PVPICKS_DEV_SPORTS_TICK` sets the tick (default `PT2S`). Names are lowercase
letters, digits, `-` and `_`, because they become part of game ids.

## Scenario files

```json
{
  "title": "NFL: late touchdown, then Final",
  "description": "What happens and what it's good for.",
  "league": "NFL",
  "games": [
    {
      "id": "g1",
      "startsInMinutes": -150,
      "status": "LIVE",
      "period": 4,
      "clock": "2:10",
      "home": { "abbreviation": "DET", "name": "Lions", "city": "Detroit",
                "score": 17, "periods": [7, 3, 7, 0] },
      "away": { "abbreviation": "GB", "score": 20, "periods": [0, 14, 3, 3] },
      "lines": { "spread": -2.5, "total": 44.5 }
    }
  ],
  "players": [
    { "id": "wr1", "game": "g1", "team": "DET", "firstName": "Dev",
      "lastName": "Receiver", "position": "WR",
      "stats": { "receiving_yards": 71, "receptions": 6, "touchdowns": 0 },
      "lines": { "receiving_yards": 69.5 },
      "injury": { "status": "QUESTIONABLE", "note": "Ankle" } }
  ],
  "plays": [
    { "id": "p1", "game": "g1", "order": 1, "period": 4, "clock": "2:10",
      "type": "Pass Reception", "text": "Dev Receiver catches it for 12 yards",
      "home": 17, "away": 20, "team": "DET", "players": ["wr1"] }
  ],
  "steps": [
    { "afterSeconds": 60,
      "games": [{ "id": "g1", "home": { "score": 24 } }],
      "players": [{ "id": "wr1", "stats": { "touchdowns": 1 } }],
      "plays": [{ "id": "p2", "game": "g1", "order": 2, "period": 4,
                  "clock": "1:32", "text": "Dev Receiver 14 yard touchdown",
                  "scoreValue": 6, "home": 23, "away": 20, "team": "DET",
                  "players": ["wr1"] }] },
    { "afterSeconds": 120, "games": [{ "id": "g1", "status": "FINAL" }] }
  ]
}
```

- **Games:**
  - `status` is `SCHEDULED`, `LIVE`, `FINAL` or `POSTPONED`.
  - `providerState` is optional, and defaults from the status. Use
    `suspended` or `canceled` to test those washes.
  - `startsInMinutes` is relative to Start; negative means already started.
  - `periods` are points per period; overtime is a fifth period.
- **Players:**
  - `stats` use the canonical keys (see [Player stats](/player-stats)),
    plus `field_goals` and `extra_points` for NFL kickers;
    missing keys are 0, and unknown keys are an error.
  - `played: false` is a player who didn't play.
  - `lines` are prop lines by the same stat keys (one consensus line each).
  - `injury` is `{status, note}` with status `OUT`, `DOUBTFUL`,
    `QUESTIONABLE` or `PROBABLE`; remove it (or set `null`) to clear the tag.
    A scenario sets only its own players' tags.
- **Game lines:** `lines` on a game is `{spread, total}`: the home spread and
  the combined total. A changed value is a new row in the line history.
- **Plays** are a top-level list merged by `id`, each on a `game` with an
  `order` (required; the feed's play number). Optional: `period`, `clock`,
  `type`, `text`, `scoreValue` (points scored; `scoring` defaults to
  `scoreValue > 0`), `home` and `away` (the score after it), `team` and
  `players` (player ids). Editing a play counts as a revision, as when the
  feed corrects one.
- **Steps** merge into games and players by `id` once `afterSeconds` have
  passed since Start. Nested objects merge; other values replace them, and
  `null` clears a value.

Included scenarios:

| File | What it's for |
|---|---|
| `edit-me.json` | A live NFL game with no script, for editing by hand. |
| `nfl-late-touchdown.json` | A late touchdown by a named receiver, then Final: player touchdowns, spread, total. |
| `nba-total-on-the-line.json` | Ends on exactly 224 combined: a 224 total pushes, 224.5 goes Under; plus a player who didn't play. |
| `nfl-drives.json` | Several NFL drives from plays (a punt, a touchdown, an interception, a drive cut off by the half): Predict Drive. |

## Recorded chunks

`scripts/cut-sports-chunk.py` lists what's recorded and cuts chunks:

```sh
# Each game's live window and number of score changes on a recording day.
scripts/cut-sports-chunk.py --list --league nba --date 2026-11-13

# Cut 25 minutes (UTC start; folders are New York dates, file names are UTC).
scripts/cut-sports-chunk.py --league nba --from 2026-11-14T03:23:00Z --minutes 25 \
  --games 21718098 --name atl-chi-overtime --title "ATL @ CHI: tied, then overtime" \
  --description "Tied at the end of regulation, CHI wins in OT; good for 'overtime counts'."
```

A chunk keeps the recorded responses. Replay parses them with the live
mapping and uses, at each point, the latest games response and each game's
latest player lines (a stats response or, for live NBA games, the game's
part of the live box scores, whichever is newer), plays, odds and player
props. The cutter splits responses that cover several games into one file
per game, and merges the pages of one paged request into one file. Chunks
leave injury reports alone: recorded reports belong to real players at
another time.

The backend skips writing a recording when the response is identical to the
last one for the same request, so quiet stretches (an unchanged injury list,
a game between plays) don't fill the disk.

Every finished game recorded since stats recording started is cut twice, with
live player stats (these were cut before play-by-play and lines were
recorded, so they have neither): a **full game** chunk (tip-off to 25 minutes after Final, so
bets settle inside the replay; play it at 8×) and a **fourth-quarter** chunk.
Names are `<league>-<New York date MMDD>-<away>-<home>-full` or `-q4`:

| Games | Notes |
|---|---|
| NBA Nov 14: DEN @ NOP 116-108, DAL @ CLE 117-127, DET @ MIA 117-137, BKN @ MEM 110-129, CHI @ MIN 117-106 | About a stats response a minute. |
| NBA Nov 15: IND @ PHI 124-131 | Stats every few minutes (a busy NFL Sunday shared the budget). |
| NFL Nov 15: NE @ DET 10-35 | The only early game, so stats nearly every 30 seconds: the best one for player props. |
| NFL Nov 15: KC @ ATL 35-13, HOU @ CLE 24-27, MIN @ GB 30-10, JAX @ TEN 40-23, MIA @ IND 22-24, CAR @ NO 20-17, BUF @ NYJ 31-12 | Eight games at once, so stats every 1–2 minutes. HOU @ CLE, MIA @ IND and CAR @ NO are close finishes. |

The NFL fourth-quarter chunks are the last ~50 minutes before Final (NFL
responses carry no period). The two older chunks, `atl-chi-overtime` (tied
110-110 late, overtime, CHI 125-117) and `uta-hou-close-finish` (HOU wins
125-118), have scores only.

## Limits

- Predict Drive reads only plays, so a scenario needs NFL plays with a
  `type` and `team` for each (`nfl-drives` scripts several drives). Next Score
  reads team totals of player stats, so a scenario must keep each team's
  `touchdowns` and its kicker's `field_goals` and `extra_points` in step with
  its score, or Next Score bets wash. Recorded chunks are real data and
  already do.
- Dev games stay in the database. Delete them by hand
  (`DELETE ... WHERE provider_id LIKE 'DEV-%'`) only if no bets reference them.
