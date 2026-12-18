# ADR 0004: Abstract sports data behind a canonical feed

- Status: accepted
- Date: 2026-11-11

## Context

Game bets must resolve from a feed, while automated tests must be deterministic.

## Decision

Use a `GameFeed` interface and one versioned canonical event schema.
BallDontLie is the runtime provider in dev and production; a scripted feed
is available only in automated tests. Keep credentials outside source control.

## Consequences

Contract-test both implementations against the canonical schema. Poll within
provider limits with backoff and observable freshness. Verify NBA/NFL coverage,
required statistics, event chronology and access tier before relying on them
for a live event. Do not automatically settle order-dependent modes when the
available feed cannot establish their outcomes.

## Implementation

`sports.GameFeed` returns canonical `FeedGame` snapshots. `BallDontLieGames`
implements it on the shared `BallDontLieClient` (HTTP, key, paging, recording
and error mapping), beside one small class per other dataset (stats, players,
season averages, live box scores, plays, game lines, player prop lines,
injuries), each behind its own feed interface. They follow the provider docs (https://docs.balldontlie.io for NBA,
https://nfl.balldontlie.io for NFL) and reads `PVPICKS_BALLDONTLIE_API_KEY`;
without a key nothing is polled and the ticker reports itself unavailable.
The scoreboard poll (`GamesJob`, run by the feed scheduler) makes one request
per league for yesterday, today and tomorrow in America/New_York, so late
games are found whether the provider dates them by UTC or local time, and
places games by their own start time: at the plan's live cadence while a game
is live or about to start, otherwise every minute. Verified on 2026-11-13: NBA
lists a game under its Eastern date, NFL under its UTC date (a Thursday 8:15 pm
ET kickoff is listed under Friday). A failing league backs off exponentially,
at least a minute when rate limited and at most ten minutes. Snapshots and feed
health (per league and dataset) are stored in `games` and
`sports_feed_status`.

The lifecycle comes from the provider's `status_state`; `delayed` counts as
scheduled, `canceled`, `suspended` and `abandoned` as postponed, and `unknown`
games are skipped. The free-text `status` is only a fallback and the live
label. NBA games use `datetime`, `period` and `time`; observed live, `time`
already includes the quarter (`"Q1 11:26"`), and a scheduled game's `status`
is its start time, so `period` and `status_state`, not text parsing, decide
the lifecycle. NBA's mapping was verified against live games on 2026-11-13.
NFL responses have no
clock or quarter field, so the period is the latest quarter with a score
(overtime is period 5) and the label stands in for the clock; this still needs
checking against live NFL games. Games without a readable start time or teams
are skipped. Whatever the source (this feed, the demo games, dev recordings),
`FeedGame` turns a live game's clock into the one label every reader shows as
is: the quarter and the time left (`"Q3 4:00"`, `"OT 2:10"`, `"OT2 0:45"`),
`"Half"`, `"End Q3"`, or the quarter alone when there's no time (the NFL). Score bets resolve from these games (ADR 0005 and the domain
rules).

When `PVPICKS_SPORTS_RECORDING_DIR` is set, every raw response is saved as its
own pretty-printed file, `<league>/<New York date>/<UTC timestamp>_<endpoint>.json`,
holding the receive time, endpoint, query, HTTP status and body (Compose mounts
the git-ignored top-level `recordings/sports/`). File names sort in receive
order. Recordings omit the API key. They are meant for
debugging and for the dev replay feed proposed in ADR 0005, which would amend
this decision.
