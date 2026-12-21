# Bet box evals

Ported from the prototype (`prototypes/nl-mode-config/evals`) and run by
`BetBoxEvalTest` through the real pipeline and models, opt-in:

```sh
PVPICKS_BET_BOX_EVALS=all PVPICKS_OPENROUTER_API_KEY=… ./gradlew :app:test --rerun --tests '*BetBoxEvalTest'
```

`PVPICKS_BET_BOX_EVALS` takes `all` or a comma list of sets. A full run costs
about $0.05 and takes about 3 minutes. The report is
`backend/app/build/reports/bet-box-evals.md`, with each miss and its trace.

- `cases`, `modes`, `fallback`, `holdout`, `holdout2`, `noisy`: regression
  sets. A critical miss (a wrong bet on the Preview, or a blocked message let
  through) or a model error fails the run.
- `blind`, `blind2`: frozen, written before any run. They're reported, never
  tuned on and never fail the run. Judge fixes on a new blind set. Seen once
  (2026-12-20, the principles rebuild): `c-total-niners-under`, `c-next-td`
  and `c-total-buck` led to "under" with two teams reading as the total,
  "next td" as Next Score and "buck" as a wager word, so those three no
  longer count as blind. `b-book-moneyline` and `b-short-team` expect the
  rules from before the owner's moneyline and bare-team decisions; they're
  left as written.
- `beta1`: the first beta day's typed bets (2026-12-20), each with the
  dropdowns it was sent with and where it should land under the owner's
  bet box principles (the owner marked them). It runs on its own slate,
  `beta1.slate.json`: that day's real games and players with positions.
  A set brings its own slate as `{set}.slate.json`; a case sets dropdowns
  with `"hints": {"league", "mode", "game"}`.
- `slate.json` and `slate-nicknames.json`: the fixture slate (6 NBA and 6 NFL
  games with real name collisions). The bet stats are the app's own.

Changes from the prototype's expectations, all from decided rules: whole
lines stay whole (2026-12-18), card games land on their setup, King Of The
Hill sends one stat when both players share it, a prop with no line takes the
suggested line, "threes" is the stat key, Touchdowns is a stat, server wording
for the rule messages, and an unsaid window is left to the form's default.
