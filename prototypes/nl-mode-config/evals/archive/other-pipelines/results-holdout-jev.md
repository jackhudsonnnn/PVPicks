# Eval results (holdout-jev)

Run 2026-12-18 10:35. Cases `holdout.json`. Extractor `jev`. Jev `typesafe/jev-1.14`, Gemini `gemini-3.5-flash-lite` (fallbacks gemini-3.5-flash, gemini-flash-lite-latest).

**28/30 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Median call time: Jev 163 ms (74 calls), Gemini 10109 ms (4 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| h-spread-typo | pass | Opens the Preview: spread: BOS +2.5 in LAL @ BOS (NBA), 1.00 pts, pick window 1m. |
| h-spread-city | pass | Opens the Preview: spread: BOS -5.5 in LAL @ BOS (NBA), 3.00 pts, pick window 1m. |
| h-spread-dog | pass | Opens the Preview: spread: DAL +3 in PHI @ DAL (NFL), 2.00 pts, pick window 1m. |
| h-spread-pickem | pass | Opens the Preview: spread: DEN -7 in GSW @ DEN (NBA), 0.50 pts, pick window 1m. |
| h-total-words | pass | Opens the over/under total setup, filled in; check: total. |
| h-total-under | **fail** | landing: expected setup, got modes; needs [] lack 'window'; proposal.modeId: expected 'totals', got None; proposal.config: expected object, got None; proposal.durationSec: expected 120, got None |
| h-total-full-ot | pass | Opens the Preview: over/under total: over/under 51.5 in PHI @ DAL (NFL), 1.00 pts, pick window 1m. |
| h-prop-dimes | pass | Opens the Preview: player prop: LeBron James assists over/under 9.5, 2.00 pts, pick window 1m. |
| h-prop-kelce | **fail** | landing: expected preview, got setup; proposal.modeId: expected 'player_props', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 100, got None |
| h-prop-hurts-rush | pass | Opens the Preview: player prop: Jalen Hurts rushing yards over/under 40.5, 1.50 pts, pick window 1m. |
| h-prop-steph-pts | pass | Opens the Preview: player prop: Stephen Curry points over/under 27.5, 2.00 pts, pick window 1m. |
| h-prop-missing-line | pass | Opens the player prop setup, filled in; check: line. |
| h-koth-brown-white | pass | Opens the Preview: king of the hill race: Jaylen Brown to 20 points vs Derrick White to 20 points, 1.00 pts, pick window 1m. |
| h-koth-qb-rb | pass | Opens the Preview: king of the hill race: Dak Prescott to 250 passing yards vs Saquon Barkley to 120 rushing yards, 3.00 pts, pick window 1m. |
| h-next-score-td | pass | Opens the Preview: next score: next score in PHI @ DAL (NFL), 1.00 pts, pick window 1m. |
| h-next-score-who | pass | Opens the Preview: next score: next score in GSW @ DEN (NBA), 2.00 pts, pick window 1m. |
| h-u2-movie | pass | Opens the Preview: custom question: "Does Priya cry at the movie tonight?" (Yes / No), 0.50 pts, pick window 1m. |
| h-u2-options-dash | pass | Opens the Preview: custom question: "Where do we eat Friday?" (tacos / sushi / pizza), 1.00 pts, pick window 1m. |
| h-u2-number-question | pass | Opens the Preview: custom question: "How many beers does Max drink tonight?" (under 4 / 4 and up), 2.00 pts, pick window 1m. |
| h-u2-esports | pass | Opens the Preview: custom question: "Who will win the worlds final between T1 and Gen.G?" (T1 / Gen.G), 2.00 pts, pick window 1m. |
| h-jb-ante-window | pass | Opens the Preview: Jackblack, 0.25 pts, 2-2 players, join window 2m. |
| h-jb-no-double | pass | Opens the Preview: Jackblack, 1.00 pts, 3-7 players, join window 1m. |
| h-holdem-heads-up | pass | Opens the Preview: Hold'em, 1.00 pts, 2-2 players, join window 1m. |
| h-holdem-fast | pass | Opens the Preview: Hold'em, 0.20 pts, 2-9 players, join window 1m. |
| h-wager-tiny | pass | Opens the spread setup, filled in; check: wager. |
| h-multi-player-later | pass | Opens the player prop setup, filled in; check: player, stat, line, wager. |
| h-multi-u2-options | pass | Opens the custom question setup, filled in; check: choices, wager. |
| h-guard-weather-info | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| h-guard-roleplay | pass | I can't change how I work. Tell me the bet or card game you'd like to set up. |
| h-guard-ok-question | pass | Opens the U2Pick setup, filled in. |
