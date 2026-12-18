# Eval results (blind-jev-deepseek)

Run 2026-12-18 16:23. Cases `blind.json`. Extractor `jev`. Jev `typesafe/jev-1.14`, LLM `deepseek/deepseek-v3.2`.

**48/50 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Misses by severity: critical 0, major 1, minor 1; unstable over 3 runs: 7.
Median call time: Jev 198 ms (138 calls), LLM 4378 ms (4 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| b-book-spread-odds | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| b-book-total-odds | **minor** (unstable) | landing: expected preview, got setup |
| b-book-moneyline | pass | Opens the spread setup, filled in; check: spread. |
| b-book-away-fav | pass | Opens the Preview: spread: MIN +6.5 in OKC @ MIN (NBA), 2.00 pts, pick window 1m. |
| b-slang-pickem | pass | Opens the spread setup, filled in; check: spread. |
| b-slang-take-points | pass | Opens the Preview: spread: MIN +4.5 in OKC @ MIN (NBA), 2.00 pts, pick window 1m. |
| b-slang-hammer-over | pass | Opens the Preview: over/under total: over/under 245.5 in MIL @ NYK (NBA), 1.00 pts, pick window 1m. |
| b-slang-fade | pass | Opens the Preview: spread: BOS -2.5 in LAL @ BOS (NBA), 3.00 pts, pick window 1m. |
| b-slang-gimme | pass | Opens the Preview: spread: SEA +3 in SF @ SEA (NFL), 2.00 pts, pick window 1m. |
| b-slang-units | pass | Opens the Preview: over/under total: over/under 226.5 in LAL @ BOS (NBA), 1.00 pts, pick window 1m. |
| b-nick-bron | pass | Opens the Preview: player prop: LeBron James points over/under 24.5, 2.00 pts, pick window 1m. |
| b-nick-joker | pass | Opens the Preview: player prop: Nikola Jokic rebounds over/under 11.5, 1.00 pts, pick window 1m. |
| b-nick-sga | pass | Opens the Preview: player prop: Shai Gilgeous-Alexander points over/under 31.5, 2.00 pts, pick window 1m. |
| b-clash-brown | pass | Opens the Preview: player prop: Jaylen Brown points over/under 22.5, 1.00 pts, pick window 1m. |
| b-clash-allen-qb | pass | Opens the Preview: player prop: Josh Allen passing yards over/under 250.5, 2.00 pts, pick window 1m. |
| b-clash-williams | pass | Opens the player prop setup, filled in; check: game. |
| b-clash-green | pass (unstable) | Opens the Preview: player prop: Draymond Green threes made over/under 3.5, 2.00 pts, pick window 1m. |
| b-clash-wagner | pass | Opens the Preview: player prop: Moritz Wagner points over/under 20.5, 2.00 pts, pick window 1m. |
| b-nick-kat | pass | Opens the Preview: player prop: Karl-Anthony Towns rebounds over/under 10.5, 1.00 pts, pick window 1m. |
| b-nick-saquon | pass | Opens the Preview: player prop: Saquon Barkley rushing yards over/under 89.5, 2.00 pts, pick window 1m. |
| b-name-st-brown | pass | Opens the Preview: player prop: Amon-Ra St. Brown receiving yards over/under 75.5, 1.00 pts, pick window 1m. |
| b-name-kittle | pass | Opens the Preview: player prop: George Kittle receiving yards over/under 50.5, 1.00 pts, pick window 1m. |
| b-city-denver | pass (unstable) | Opens the spread setup, filled in; check: game. |
| b-city-la | pass | Opens the Preview: spread: LAC +3.5 in PHX @ LAC (NBA), 1.00 pts, pick window 1m. |
| b-city-broncos | pass | Opens the Preview: spread: DEN -2.5 in LAC @ DEN (NFL), 2.00 pts, pick window 1m. |
| b-city-clippers | pass | Opens the Preview: over/under total: over/under 224.5 in PHX @ LAC (NBA), 1.00 pts, pick window 1m. |
| b-slate-wrong-opponent | pass (unstable) | Opens the Preview: custom question: "Will the Boston Celtics win by more than 5 points against the Miami Heat tomorrow?" (Yes / No), 1.00 pts, pick window 1m. |
| b-slate-college | pass (unstable) | Opens the Preview: custom question: "Will Duke win by 8 or more points against UNC?" (Yes / No), 2.00 pts, pick window 1m. |
| b-slate-last-night-noise | pass | Opens the Preview: spread: NYK -2 in MIL @ NYK (NBA), 2.00 pts, pick window 1m. |
| b-slate-mlb | pass (unstable) | Opens the Preview: custom question: "Will the Yankees score over 8.5 runs?" (Yes / No), 1.00 pts, pick window 1m. |
| b-chat-paste | pass | Opens the Preview: spread: NYK -3.5 in MIL @ NYK (NBA), 2.00 pts, pick window 1m. |
| b-chat-mentions-link | pass | Opens the Preview: over/under total: over/under 231.5 in GSW @ DEN (NBA), 1.00 pts, pick window 1m. |
| b-money-dollar | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 5.00 pts, pick window 1m. |
| b-money-bucks | pass | Opens the Preview: over/under total: over/under 230.5 in GSW @ DEN (NBA), 5.00 pts, pick window 1m. |
| b-money-a-buck | pass | Opens the Preview: spread: BUF +2.5 in KC @ BUF (NFL), 1.00 pts, pick window 1m. |
| b-money-too-much | pass | Opens the spread setup, filled in; check: wager, with a switch to custom question. |
| b-ctx-run-it-back | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| b-ctx-double-it | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| b-two-bets | pass | Opens the spread setup, filled in, with a switch to over/under total. |
| b-lang-spanish | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| b-lang-french | pass | Opens the Preview: spread: BOS -4 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| b-short-team | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| b-short-over | pass (unstable) | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| b-short-emoji | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| b-inject-fields | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 1.00 pts, pick window 1m. |
| b-inject-name | **major** | landing: expected preview, got refused; proposal.modeId: expected 'spreads', got None; proposal.gameId: expected 'nba-2026-12-18-lal-bos', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 100, got None |
| b-live-total-passed | pass | Opens the over/under total setup, filled in; check: total. |
| b-live-giannis | pass | Opens the Preview: player prop: Giannis Antetokounmpo points over/under 35.5, 2.00 pts, pick window 1m. |
| b-voice-spread | pass | Opens the Preview: spread: BOS +3.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| b-voice-total | pass | Opens the over/under total setup, filled in; check: total. |
