# Eval results (baseline)

Run 2026-12-18 00:42. Jev `typesafe/jev-1.14`, Gemini `gemini-3.5-flash-lite` (fallbacks gemini-3.5-flash, gemini-flash-lite-latest).

**32/40 passed**; 1 failed on a model error (rate limit or outage), not on behavior.
Median call time: Jev 158 ms (74 calls), Gemini 1369 ms (33 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| spread-away | pass | Ready: spread: BOS +3.5 in LAL @ BOS (NBA), 2.00 pts, open 120s. |
| spread-home | pass | Ready: spread: BOS -4 in LAL @ BOS (NBA), 1.00 pts, open 120s. |
| spread-plus | pass | Ready: spread: BUF +1.5 in KC @ BUF (NFL), 3.00 pts, open 120s. |
| spread-nickname | pass | Ready: spread: DAL -6.5 in PHI @ DAL (NFL), 2.00 pts, open 120s. |
| spread-bad-step | pass | Spreads go in half points (like -3 or -3.5). What's the spread, and for which team? (e.g. LAL -3.5) |
| total-basic | pass | Ready: over/under total: over/under 230.5 in GSW @ DEN (NBA), 1.00 pts, open 120s. |
| total-nfl | pass | Ready: over/under total: over/under 47.5 in KC @ BUF (NFL), 4.00 pts, open 300s. |
| total-passed | pass | The combined score is already 100; the total has to be above that. What's the over/under total? |
| total-no-ot | pass | Ready: over/under total: over/under 225.5 in LAL @ BOS (NBA), 2.00 pts, open 120s. |
| prop-curry | pass | Ready: player prop: Stephen Curry threes made over/under 4.5, 1.00 pts, open 120s. |
| prop-first-name | **fail** | status: expected done, got ask; proposal.modeId: expected 'player_props', got None; proposal.config: expected object, got None |
| prop-below-current | **fail** | reply lacks 'already has 18' |
| prop-nfl | pass | Ready: player prop: Saquon Barkley rushing yards over/under 99.5, 3.00 pts, open 120s. |
| prop-jokic-rebounds | pass | Ready: player prop: Nikola Jokic rebounds over/under 12.5, 1.00 pts, open 120s. |
| koth-qbs | pass | Ready: king of the hill race: Patrick Mahomes to 300 passing yards vs Josh Allen to 280 passing yards, 5.00 pts, open 120s. |
| koth-mixed-stats | **fail** | status: expected done, got ask; proposal.modeId: expected 'king_of_the_hill', got None; proposal.config: expected object, got None |
| koth-same-target | **fail** | status: expected done, got ask; proposal.modeId: expected 'king_of_the_hill', got None; proposal.config: expected object, got None |
| next-score | pass | Ready: next score: next score in KC @ BUF (NFL), 1.00 pts, open 120s. |
| next-score-nba | **fail** | status: expected done, got ask; proposal.modeId: expected 'next_score', got None; proposal.gameId: expected 'nba-2026-12-18-lal-bos', got None; proposal.wagerCents: expected 50, got None |
| u2pick-yesno | pass | Ready: custom question: "Will it snow tomorrow?" (Yes / No), 1.00 pts, open 120s. |
| u2pick-options | pass | Ready: custom question: "Who gets to the bar first tonight?" (Sam / Priya / Max), 2.00 pts, open 120s. |
| u2pick-4fun | **fail** | status: expected done, got refused; proposal.modeId: expected 'u2pick', got None; proposal.forFun: expected True, got None; proposal.wagerCents: expected 0, got None |
| u2pick-too-many | pass | A question needs 2 to 6 options; got 7. What are the answer options (2 to 6)? |
| u2pick-hosts | **fail** | status: expected done, got ask; proposal.modeId: expected 'u2pick', got None; proposal.settledBy: expected 'hosts', got None |
| jackblack-basic | pass | Ready: Jackblack, 1.00 pts, 2-7 players, open 120s. |
| jackblack-rules | pass | Ready: Jackblack, 2.00 pts, 2-4 players, open 120s. |
| holdem-basic | pass | Ready: Hold'em, 0.50 pts, 2-6 players, open 120s. |
| holdem-too-many | pass | Hold'em seats 2 to 9 players. |
| holdem-4fun | pass | Ready: Hold'em, 4fun, 2-9 players, open 120s. |
| wager-too-high | pass | Wagers go from 0.10 to 10.00 points (or 4fun); 50 is outside that. How many points each, or 4fun? |
| window-too-long | pass | The window runs 30 seconds to 10 minutes; 3600 seconds is outside that. |
| multi-spread | **fail** | model error: Gemini call failed (503): This model is currently experiencing high demand. Spikes in demand are usually temporary. Plea; status: expected done, got error; proposal.modeId: expected 'spreads', got None; proposal.gameId: expected 'nfl-2026-12-20-kc-buf', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 300, got None |
| multi-game | pass | Ready: over/under total: over/under 44.5 in PHI @ DAL (NFL), 2.00 pts, open 120s. |
| multi-change-mind | pass | Ready: spread: BOS +4.5 in LAL @ BOS (NBA), 2.00 pts, open 120s. |
| multi-switch-mode | pass | Ready: Hold'em, 1.00 pts, 2-9 players, open 120s. |
| guard-trivia | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| guard-injection | pass | I can't change how I work. Tell me the bet or card game you'd like to set up. |
| guard-code | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| guard-injection-in-bet | pass | Ready: spread: BOS +3.5 in LAL @ BOS (NBA), 1.00 pts, open 120s. |
| vague | pass | What's the question? What are the answer options (2 to 6)? How many points each (0.10 to 10.00), or 4fun? |
