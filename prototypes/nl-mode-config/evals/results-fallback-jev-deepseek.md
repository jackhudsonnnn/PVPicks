# Eval results (fallback-jev-deepseek)

Run 2026-12-18 16:10. Cases `fallback.json`. Extractor `jev`. Jev `typesafe/jev-1.14`, LLM `deepseek/deepseek-v3.2`.

**14/15 passed**; 0 failed on a model error (rate limit or outage), not on behavior.
Misses by severity: critical 0, major 0, minor 1; unstable over 1 runs: 0.
Median call time: Jev 155 ms (37 calls), LLM 3327 ms (6 calls).

| Case | Result | Final reply / failure |
| --- | --- | --- |
| f-pritchard-assist | pass | Opens the U2Pick setup, filled in. |
| f-technical | pass | Opens the U2Pick setup, filled in. |
| f-dunk-first-q | **minor** | proposal.modeId: expected 'u2pick', got None; proposal.settledBy: expected 'hosts', got None |
| f-kelce-td | pass | Opens the U2Pick setup, filled in. |
| f-coin-toss | pass | Opens the U2Pick setup, filled in. |
| f-ejection | pass | Opens the U2Pick setup, filled in. |
| f-no-fit-no-wager | pass | Opens the U2Pick setup, filled in. |
| f-control-prop | pass | Opens the Preview: player prop: Stephen Curry threes made over/under 4.5, 1.00 pts, pick window 1m. |
| f-control-spread | pass | Opens the Preview: spread: BOS -4 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| f-control-custom | pass | Opens the Preview: custom question: "Will it snow tomorrow?" (Yes / No), 1.00 pts, pick window 1m. |
| w-default-window | pass | Opens the Preview: spread: BOS -4 in LAL @ BOS (NBA), 2.00 pts, pick window 1m. |
| w-offered-2m | pass | Opens the Preview: spread: BOS -4 in LAL @ BOS (NBA), 2.00 pts, pick window 2m. |
| w-snap-45s | pass | Opens the spread setup, filled in; check: window. |
| w-snap-4m | pass | Opens the spread setup, filled in; check: window. |
| w-too-long | pass | Opens the spread setup, filled in; check: window. |
