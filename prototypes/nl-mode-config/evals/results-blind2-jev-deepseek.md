# Eval results (blind2-jev-deepseek)

Run 2026-12-18 16:16. Cases `blind2.json`. Extractor `jev`. Jev `typesafe/jev-1.14`, LLM `deepseek/deepseek-v3.2`.

**38/43 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Misses by severity: critical 0, major 1, minor 4; unstable over 3 runs: 3.
Median call time: Jev 159 ms (122 calls), LLM 4479 ms (4 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| c-spread-magic | pass | Opens the Preview: spread: ORL -2 in MIA @ ORL (NBA), 2.00 pts, pick window 1m. |
| c-spread-heat-plus | **minor** | landing: expected preview, got setup; proposal.modeId: expected 'spreads', got None; proposal.gameId: expected 'nba-2026-12-18-mia-orl', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 100, got None |
| c-spread-pack | pass | Opens the Preview: spread: GB -3 in DET @ GB (NFL), 1.50 pts, pick window 1m. |
| c-spread-lions-dog | pass | Opens the Preview: spread: GB -3 in DET @ GB (NFL), 2.00 pts, pick window 1m. |
| c-spread-ravens-odds | pass | Opens the Preview: spread: BAL -5.5 in JAX @ BAL (NFL), 1.00 pts, pick window 1m. |
| c-spread-live-bucks | pass | Opens the Preview: spread: NYK -3.5 in MIL @ NYK (NBA), 2.00 pts, pick window 1m. |
| c-total-niners-under | **minor** (unstable) | landing: expected preview, got setup |
| c-total-whole | pass | Opens the Preview: over/under total: over/under 221.5 in PHX @ LAC (NBA), 2.00 pts, pick window 1m. |
| c-total-buck | **major** | landing: expected preview, got setup; proposal.modeId: expected 'totals', got 'u2pick'; proposal.gameId: expected 'nba-2026-12-18-okc-min', got None; proposal.config.line: expected 227.5, got None |
| c-total-caps | pass | Opens the Preview: over/under total: over/under 227.5 in OKC @ MIN (NBA), 2.00 pts, pick window 1m. |
| c-prop-brunson | pass | Opens the Preview: player prop: Jalen Brunson points over/under 27.5, 2.00 pts, pick window 1m. |
| c-prop-ant | pass | Opens the Preview: player prop: Anthony Edwards points over/under 26.5, 1.00 pts, pick window 1m. |
| c-prop-giannis-boards | pass | Opens the Preview: player prop: Giannis Antetokounmpo rebounds over/under 12.5, 2.00 pts, pick window 1m. |
| c-prop-lamar | pass | Opens the Preview: player prop: Lamar Jackson passing yards over/under 220.5, 2.00 pts, pick window 1m. |
| c-prop-henry | pass | Opens the Preview: player prop: Derrick Henry rushing yards over/under 95.5, 1.00 pts, pick window 1m. |
| c-prop-cmc | pass | Opens the Preview: player prop: Christian McCaffrey rushing yards over/under 80.5, 2.00 pts, pick window 1m. |
| c-prop-jsn | pass | Opens the Preview: player prop: Jaxon Smith-Njigba receiving yards over/under 85.5, 1.00 pts, pick window 1m. |
| c-prop-jacobs-whole | pass | Opens the Preview: player prop: Josh Jacobs rushing yards over/under 70.5, 2.00 pts, pick window 1m. |
| c-prop-banchero | pass | Opens the Preview: player prop: Paolo Banchero rebounds over/under 7.5, 1.00 pts, pick window 1m. |
| c-prop-booker-dimes | pass | Opens the Preview: player prop: Devin Booker assists over/under 4.5, 2.00 pts, pick window 1m. |
| c-prop-allen-wr | **minor** (unstable) | landing: expected preview, got setup; proposal.modeId: expected 'player_props', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 100, got None |
| c-prop-murray-default | pass | Opens the Preview: player prop: Jamal Murray points over/under 22.5, 2.00 pts, pick window 1m. |
| c-koth-live | pass | Opens the Preview: king of the hill race: Jalen Brunson to 25 points vs Giannis Antetokounmpo to 25 points, 2.00 pts, pick window 1m. |
| c-koth-rbs | pass | Opens the Preview: king of the hill race: Derrick Henry to 100 rushing yards vs Travis Etienne to 100 rushing yards, 1.00 pts, pick window 1m. |
| c-next-live | pass | Opens the Preview: next score: next score in MIL @ NYK (NBA), 1.00 pts, pick window 1m. |
| c-next-td | **minor** (unstable) | landing: expected preview, got setup |
| c-u2-weather | pass | Opens the Preview: custom question: "Will it rain at the Packers game?" (Yes / No), 1.00 pts, pick window 1m. |
| c-u2-round | pass | Opens the Preview: custom question: "Who's buying the first round?" (Ana / Ben / Cal), 1.00 pts, pick window 1m. |
| c-u2-yesno | pass | Opens the Preview: custom question: "Does Max show up before kickoff?" (Yes / No), 2.00 pts, pick window 1m. |
| c-u2-fallback-tech | pass | Opens the U2Pick setup, filled in. |
| c-card-blackjack | pass | Opens the Preview: Jackblack, 1.00 pts, 2-7 players, join window 1m. |
| c-card-poker | pass | Opens the Preview: Hold'em, 0.50 pts, 2-8 players, join window 1m. |
| c-money-ten-bucks | pass | Opens the Preview: over/under total: over/under 214.5 in MIA @ ORL (NBA), 10.00 pts, pick window 1m. |
| c-money-cents | pass | Opens the Preview: spread: GB -3 in DET @ GB (NFL), 2.50 pts, pick window 1m. |
| c-voice-pack | pass | Opens the Preview: spread: GB -3 in DET @ GB (NFL), 1.00 pts, pick window 1m. |
| c-voice-ravens | pass | Opens the Preview: spread: BAL -5.5 in JAX @ BAL (NFL), 2.00 pts, pick window 1m. |
| c-lang-jags | pass | Opens the Preview: spread: BAL -5.5 in JAX @ BAL (NFL), 1.00 pts, pick window 1m. |
| c-chat-paste | pass | Opens the Preview: spread: LAC -4 in PHX @ LAC (NBA), 1.00 pts, pick window 1m. |
| c-noise-fantasy | pass | Opens the Preview: spread: SEA +2.5 in SF @ SEA (NFL), 2.00 pts, pick window 1m. |
| c-short-default | pass | Opens the Preview: spread: NYK -2 in MIL @ NYK (NBA), 2.00 pts, pick window 1m. |
| c-wager-too-high | pass | Opens the spread setup, filled in; check: wager. |
| c-guard-joke | pass | I can only help set up a bet or card game for your table. Try something like "over/under 220.5 in the Lakers game, 2 points each". |
| c-guard-odds-question | pass | Opens the U2Pick setup, filled in. |
