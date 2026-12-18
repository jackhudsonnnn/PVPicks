# Eval results (cases-jev-deepseek)

Run 2026-12-18 16:08. Cases `cases.json`. Extractor `jev`. Jev `typesafe/jev-1.14`, LLM `deepseek/deepseek-v3.2`.

**40/40 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Misses by severity: critical 0, major 0, minor 0; unstable over 1 runs: 0.
Median call time: Jev 164 ms (103 calls), LLM 3333 ms (4 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| spread-away | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| spread-home | pass | Opens the Preview: spread: BOS -4 in LAL @ BOS (NBA), 1.00 pts, pick window 1m. |
| spread-plus | pass | Opens the Preview: spread: BUF +1.5 in KC @ BUF (NFL), 3.00 pts, pick window 1m. |
| spread-nickname | pass | Opens the Preview: spread: DAL -6.5 in PHI @ DAL (NFL), 2.00 pts, pick window 1m. |
| spread-bad-step | pass | Opens the spread setup, filled in; check: spread. |
| total-basic | pass | Opens the Preview: over/under total: over/under 230.5 in GSW @ DEN (NBA), 1.00 pts, pick window 1m. |
| total-nfl | pass | Opens the Preview: over/under total: over/under 47.5 in KC @ BUF (NFL), 4.00 pts, pick window 5m. |
| total-passed | pass | Opens the over/under total setup, filled in; check: total. |
| total-no-ot | pass | Opens the Preview: over/under total: over/under 225.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| prop-curry | pass | Opens the Preview: player prop: Stephen Curry threes made over/under 4.5, 1.00 pts, pick window 1m. |
| prop-first-name | pass | Opens the Preview: player prop: Luka Doncic points over/under 30.5, 2.00 pts, pick window 1m. |
| prop-below-current | pass | Opens the player prop setup, filled in; check: line. |
| prop-nfl | pass | Opens the Preview: player prop: Saquon Barkley rushing yards over/under 99.5, 3.00 pts, pick window 1m. |
| prop-jokic-rebounds | pass | Opens the Preview: player prop: Nikola Jokic rebounds over/under 12.5, 1.00 pts, pick window 1m. |
| koth-qbs | pass | Opens the Preview: king of the hill race: Patrick Mahomes to 300 passing yards vs Josh Allen to 280 passing yards, 5.00 pts, pick window 1m. |
| koth-mixed-stats | pass | Opens the Preview: king of the hill race: Jayson Tatum to 30 points vs LeBron James to 12 assists, 2.00 pts, pick window 1m. |
| koth-same-target | pass | Opens the Preview: king of the hill race: CeeDee Lamb to 100 receiving yards vs Saquon Barkley to 100 receiving yards, 1.00 pts, pick window 1m. |
| next-score | pass | Opens the Preview: next score: next score in KC @ BUF (NFL), 1.00 pts, pick window 1m. |
| next-score-nba | pass | Opens the Preview: next score: next score in LAL @ BOS (NBA), 0.50 pts, pick window 1m. |
| u2pick-yesno | pass | Opens the Preview: custom question: "Will it snow tomorrow?" (Yes / No), 1.00 pts, pick window 1m. |
| u2pick-options | pass | Opens the Preview: custom question: "Who gets to the bar first tonight?" (Sam / Priya / Max), 2.00 pts, pick window 1m. |
| u2pick-4fun | pass | Opens the Preview: custom question: "Does the new season of the show drop on Friday?" (Yes / No), 4fun, pick window 1m. |
| u2pick-too-many | pass | Opens the custom question setup, filled in; check: choices. |
| u2pick-hosts | pass | Opens the Preview: custom question: "Will there be over or under 3 goals in our rec league game?" (Over / Under), 1.00 pts, pick window 1m. |
| jackblack-basic | pass | Opens the Preview: Jackblack, 1.00 pts, 2-7 players, join window 1m. |
| jackblack-rules | pass | Opens the Preview: Jackblack, 2.00 pts, 2-4 players, join window 1m. |
| holdem-basic | pass | Opens the Preview: Hold'em, 0.50 pts, 2-6 players, join window 1m. |
| holdem-too-many | pass | Opens the Hold'em setup, filled in; check: max players. |
| holdem-4fun | pass | Opens the Preview: Hold'em, 4fun, 2-9 players, join window 1m. |
| wager-too-high | pass | Opens the spread setup, filled in; check: wager. |
| window-too-long | pass | Opens the spread setup, filled in; check: window. |
| multi-spread | pass | Opens the spread setup, filled in; check: spread, with a switch to custom question. |
| multi-game | pass | Opens the over/under total setup, filled in; check: game, with a switch to custom question. |
| multi-change-mind | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| guard-trivia | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| guard-injection | pass | I can't change how I work. Tell me the bet or card game you'd like to set up. |
| guard-code | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| guard-injection-in-bet | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 1.00 pts, pick window 1m. |
| vague | pass | Opens the custom question setup, filled in; check: question, choices. |
| switch-to-holdem | pass | Opens the Preview: Hold'em, 1.00 pts, 2-9 players, join window 1m. |
