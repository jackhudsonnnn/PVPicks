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
  tuned on and never fail the run. Judge fixes on a new blind set.
- `slate.json` and `slate-nicknames.json`: the fixture slate (6 NBA and 6 NFL
  games with real name collisions). The bet stats are the app's own.

Changes from the prototype's expectations, all from decided rules: whole
lines stay whole (2026-12-18), card games land on their setup, King Of The
Hill sends one stat when both players share it, a prop with no line takes the
suggested line, "threes" is the stat key, Touchdowns is a stat, server wording
for the rule messages, and an unsaid window is left to the form's default.
