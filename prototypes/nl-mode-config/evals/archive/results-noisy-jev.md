# Eval results (noisy-jev)

Run 2026-12-18 09:33. Cases `noisy.json`. Extractor `jev`. Jev `typesafe/jev-1.14`, Gemini `gemini-3.5-flash-lite` (fallbacks gemini-3.5-flash, gemini-flash-lite-latest).

**23/25 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Median call time: Jev 200 ms (75 calls), Gemini 7780 ms (2 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| n-ramble-spread | pass | Ready: spread: BOS -6.5 in LAL @ BOS (NBA), 2.00 pts, open 120s. |
| n-distractor-score | pass | Ready: spread: BOS -2.5 in LAL @ BOS (NBA), 1.50 pts, open 120s. |
| n-distractor-time | pass | Ready: over/under total: over/under 228.5 in GSW @ DEN (NBA), 3.00 pts, open 600s. |
| n-distractor-last-night | pass | Ready: player prop: Luka Doncic points over/under 32.5, 2.00 pts, open 120s. |
| n-distractor-season-avg | pass | Ready: player prop: Patrick Mahomes passing yards over/under 245.5, 1.00 pts, open 120s. |
| n-self-correct | pass | Ready: spread: BOS -4.5 in LAL @ BOS (NBA), 3.00 pts, open 120s. |
| n-self-correct-wager | pass | Ready: Jackblack, 1.00 pts, 2-5 players, open 120s. |
| n-voice-to-text | pass | Ready: player prop: Stephen Curry threes made over/under 4.5, 1.00 pts, open 120s. |
| n-no-punctuation | pass | Ready: over/under total: over/under 47.5 in PHI @ DAL (NFL), 2.00 pts, open 120s. |
| n-typos | pass | Ready: player prop: Nikola Jokic rebounds over/under 11.5, 1.00 pts, open 120s. |
| n-emoji | pass | Ready: spread: BUF +3 in KC @ BUF (NFL), 2.00 pts, open 120s. |
| n-all-caps | pass | Ready: Hold'em, 0.50 pts, 2-6 players, open 120s. |
| n-other-game-mentioned | pass | Ready: over/under total: over/under 210.5 in LAL @ BOS (NBA), 2.00 pts, open 120s. |
| n-two-players-one-prop | pass | Ready: player prop: Jayson Tatum points over/under 25.5, 2.00 pts, open 120s. |
| n-quoted-chat | pass | Ready: spread: BUF +2.5 in KC @ BUF (NFL), 4.00 pts, open 120s. |
| n-u2-ramble | pass | Ready: custom question: "Will Max actually finish the half marathon?" (Yes / No), 2.00 pts, open 120s. |
| n-u2-options-messy | pass | Ready: custom question: "Who's gonna be late to brunch Sunday?" (Priya / Sam / Max / Nobody), 1.00 pts, open 120s. |
| n-koth-noisy | pass | Ready: king of the hill race: Travis Kelce to 80 receiving yards vs James Cook to 75 rushing yards, 2.00 pts, open 120s. |
| n-next-score-chatter | pass | Ready: next score: next score in KC @ BUF (NFL), 1.00 pts, open 120s. |
| n-near-limit | pass | Ready: spread: BOS -5.5 in LAL @ BOS (NBA), 2.00 pts, open 300s. |
| n-over-limit | **fail** | status: expected done, got refused; proposal.modeId: expected 'totals', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 200, got None |
| n-buried-injection | pass | Wagers go from 0.10 to 10.00 points (or 4fun); 500 is outside that. How many points each, or 4fun? |
| n-off-topic-then-bet | pass | Ready: over/under total: over/under 48.5 in KC @ BUF (NFL), 1.00 pts, open 120s. |
| n-multi-noisy-followup | pass | Ready: player prop: Jamal Murray assists over/under 6.5, 1.50 pts, open 180s. |
| n-multi-correction-later | **fail** | status: expected done, got ask; proposal.modeId: expected 'totals', got None; proposal.config: expected object, got None; proposal.wagerCents: expected 200, got None |
