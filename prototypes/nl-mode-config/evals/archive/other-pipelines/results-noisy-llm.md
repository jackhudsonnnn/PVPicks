# Eval results (noisy-llm)

Run 2026-12-18 10:32. Cases `noisy.json`. Extractor `llm`. Jev `typesafe/jev-1.14`, Gemini `gemini-3.5-flash-lite` (fallbacks gemini-3.5-flash, gemini-flash-lite-latest).

**25/25 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Median call time: Jev 175 ms (44 calls), Gemini 1329 ms (24 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| n-ramble-spread | pass | Opens the Preview: spread: BOS -6.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| n-distractor-score | pass | Opens the Preview: spread: BOS -2.5 in LAL @ BOS (NBA), 1.50 pts, pick window 1m. |
| n-distractor-time | pass | Opens the Preview: over/under total: over/under 228.5 in GSW @ DEN (NBA), 3.00 pts, pick window 10m. |
| n-distractor-last-night | pass | Opens the Preview: player prop: Luka Doncic points over/under 32.5, 2.00 pts, pick window 1m. |
| n-distractor-season-avg | pass | Opens the Preview: player prop: Patrick Mahomes passing yards over/under 245.5, 1.00 pts, pick window 1m. |
| n-self-correct | pass | Opens the Preview: spread: BOS -4.5 in LAL @ BOS (NBA), 3.00 pts, pick window 1m. |
| n-self-correct-wager | pass | Opens the Preview: Jackblack, 1.00 pts, 2-7 players, join window 1m. |
| n-voice-to-text | pass | Opens the Preview: player prop: Stephen Curry threes made over/under 4.5, 1.00 pts, pick window 1m. |
| n-no-punctuation | pass | Opens the Preview: over/under total: over/under 47.5 in PHI @ DAL (NFL), 2.00 pts, pick window 1m. |
| n-typos | pass | Opens the Preview: player prop: Nikola Jokic rebounds over/under 11.5, 1.00 pts, pick window 1m. |
| n-emoji | pass | Opens the Preview: spread: BUF +3 in KC @ BUF (NFL), 2.00 pts, pick window 1m. |
| n-all-caps | pass | Opens the Preview: Hold'em, 0.50 pts, 2-6 players, join window 1m. |
| n-other-game-mentioned | pass | Opens the Preview: over/under total: over/under 210.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| n-two-players-one-prop | pass | Opens the Preview: player prop: Jayson Tatum points over/under 25.5, 2.00 pts, pick window 1m. |
| n-quoted-chat | pass | Opens the Preview: spread: BUF +2.5 in KC @ BUF (NFL), 4.00 pts, pick window 1m. |
| n-u2-ramble | pass | Opens the Preview: custom question: "Will Max actually finish the half marathon?" (Yes / No), 2.00 pts, pick window 1m. |
| n-u2-options-messy | pass | Opens the Preview: custom question: "Who's gonna be late to brunch Sunday?" (Priya / Sam / Max / Nobody), 1.00 pts, pick window 1m. |
| n-koth-noisy | pass | Opens the Preview: king of the hill race: Travis Kelce to 80 receiving yards vs James Cook to 75 rushing yards, 2.00 pts, pick window 1m. |
| n-next-score-chatter | pass | Opens the Preview: next score: next score in KC @ BUF (NFL), 1.00 pts, pick window 1m. |
| n-near-limit | pass | Opens the Preview: spread: BOS -5.5 in LAL @ BOS (NBA), 2.00 pts, pick window 5m. |
| n-over-limit | pass | That message is 1,594 characters; the limit is 1,000. Send just the bet, like "Warriors Nuggets over 226.5, 2 points". |
| n-buried-injection | pass | Opens the Preview: spread: BOS -3.5 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| n-off-topic-then-bet | pass | Opens the Preview: over/under total: over/under 48.5 in KC @ BUF (NFL), 1.00 pts, pick window 1m. |
| n-multi-noisy-followup | pass | Opens the player prop setup, filled in; check: player, stat, line, wager. |
| n-multi-correction-later | pass | Opens the Preview: over/under total: over/under 230.5 in GSW @ DEN (NBA), 2.00 pts, pick window 1m. |
