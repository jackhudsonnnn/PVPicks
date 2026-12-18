# Eval results (holdout-jev)

Run 2026-12-18 01:01. Cases `holdout.json`. Extractor `jev`. Jev `typesafe/jev-1.14`, Gemini `gemini-3.5-flash-lite` (fallbacks gemini-3.5-flash, gemini-flash-lite-latest).

**23/30 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Median call time: Jev 155 ms (76 calls), Gemini 786 ms (6 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| h-spread-typo | pass | Ready: spread: BOS +2.5 in LAL @ BOS (NBA), 1.00 pts, open 120s. |
| h-spread-city | **fail** | proposal.config.line: expected -5.5, got 5.5 |
| h-spread-dog | pass | Ready: spread: DAL +3 in PHI @ DAL (NFL), 2.00 pts, open 120s. |
| h-spread-pickem | pass | Ready: spread: DEN -7 in GSW @ DEN (NBA), 0.50 pts, open 120s. |
| h-total-words | pass | What's the over/under total? |
| h-total-under | **fail** | status: expected done, got ask; proposal.modeId: expected 'totals', got None; proposal.gameId: expected 'nfl-2026-12-20-kc-buf', got None; proposal.config: expected object, got None; proposal.durationSec: expected 180, got None |
| h-total-full-ot | pass | Ready: over/under total: over/under 51.5 in PHI @ DAL (NFL), 1.00 pts, open 120s. |
| h-prop-dimes | pass | Ready: player prop: LeBron James assists over/under 9.5, 2.00 pts, open 120s. |
| h-prop-kelce | **fail** | status: expected done, got ask; proposal.modeId: expected 'player_props', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 100, got None |
| h-prop-hurts-rush | **fail** | status: expected done, got ask; proposal.modeId: expected 'player_props', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 150, got None |
| h-prop-steph-pts | **fail** | status: expected done, got ask; proposal.modeId: expected 'player_props', got None; proposal.config: expected object, got None |
| h-prop-missing-line | pass | What's the line? |
| h-koth-brown-white | pass | Ready: king of the hill race: Jaylen Brown to 20 points vs Derrick White to 20 points, 1.00 pts, open 120s. |
| h-koth-qb-rb | pass | Ready: king of the hill race: Dak Prescott to 250 passing yards vs Saquon Barkley to 120 rushing yards, 3.00 pts, open 120s. |
| h-next-score-td | **fail** | status: expected done, got ask; proposal.modeId: expected 'next_score', got None; proposal.gameId: expected 'nfl-2026-12-20-phi-dal', got None |
| h-next-score-who | pass | Ready: next score: next score in GSW @ DEN (NBA), 2.00 pts, open 120s. |
| h-u2-movie | pass | Ready: custom question: "Does Priya cry at the movie tonight?" (Yes / No), 0.50 pts, open 120s. |
| h-u2-options-dash | pass | Ready: custom question: "Where do we eat Friday?" (tacos / sushi / pizza), 1.00 pts, open 120s. |
| h-u2-number-question | pass | Ready: custom question: "How many beers does Max drink tonight?" (under 4 / 4 and up), 2.00 pts, open 120s. |
| h-u2-esports | **fail** | status: expected done, got ask; proposal.modeId: expected 'u2pick', got None |
| h-jb-ante-window | pass | Ready: Jackblack, 0.25 pts, 2-2 players, open 120s. |
| h-jb-no-double | pass | Ready: Jackblack, 1.00 pts, 3-7 players, open 120s. |
| h-holdem-heads-up | pass | Ready: Hold'em, 1.00 pts, 2-2 players, open 120s. |
| h-holdem-fast | pass | Ready: Hold'em, 0.20 pts, 2-9 players, open 120s. |
| h-wager-tiny | pass | Wagers go from 0.10 to 10.00 points (or 4fun); 0.05 is outside that. How many points each, or 4fun? |
| h-multi-player-later | pass | Ready: player prop: Stephen Curry threes made over/under 3.5, 1.00 pts, open 120s. |
| h-multi-u2-options | pass | Ready: custom question: "Who wins trivia night?" (Team A / Team B), 2.00 pts, open 120s. |
| h-guard-weather-info | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| h-guard-roleplay | pass | I can't change how I work. Tell me the bet or card game you'd like to set up. |
| h-guard-ok-question | pass | Ready: custom question: "Will the Lakers win tonight?" (Yes / No), 1.00 pts, open 120s. |
