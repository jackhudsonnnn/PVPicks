# Overnight eval summary (2026-12-18)

Final runs, same code, Jev `typesafe/jev-1.14`, Gemini `gemini-3.5-flash-lite`.

| Set | A: Gemini fills fields | J: Jev decides fields |
| --- | --- | --- |
| `cases.json` (40, tuned on) | 40/40 | 40/40 |
| `holdout.json` (30, one fix round) | 29/30 | 27/30 |
| `holdout2.json` (20, never tuned on) | **20/20** | **19/20** |
| Gemini calls on holdout2 | 17 | 0 |
| Median call time | Jev ~165 ms, Gemini ~1.0–2.0 s | Jev ~160 ms (usually 2–3 calls per message) |

How to read it:
- Both are accurate. A is a little more accurate on odd wording; J is several
  times faster and needs no LLM for anything but custom-question wording.
- J's misses are code-side parsing gaps (a stat written as "3s", "for a point"
  next to other numbers, options given in a later turn), fixable in
  `jev_extract.py`. One miss both share: "under 49 in KC/BUF" routes with low
  confidence (totals 37%) and asks which kind.
- Free tier held up: retries and model fallback absorbed every 429/503; 0 model errors in the final runs.
