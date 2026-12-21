---
name: bet-box-evals
description: Run the P2Picks bet box evals against the real models and read the report, or turn the owner's marks from the admin Bet log into a new eval set with that day's slate. Use after any change to backend/.../betbox/ or sports/phrases.json, nicknames.json or headline-stats.json, and when the owner has marked new typed bets.
---

# Bet box evals

The set files, their rules and the frozen blind sets are described in
`backend/app/src/test/resources/betbox/evals/README.md`. Read it first.

## Run

Costs about $0.05 and 3 minutes for `all`. The OpenRouter key comes from
`infra/compose/.env`; never print it.

```sh
cd backend && export JAVA_HOME="$PWD/.tools/jdk-21/Contents/Home" PATH="$PWD/.tools/jdk-21/Contents/Home/bin:$PATH" \
  GRADLE_USER_HOME="$PWD/.tools/gradle" \
  PVPICKS_OPENROUTER_API_KEY="$(grep '^PVPICKS_OPENROUTER_API_KEY=' ../infra/compose/.env | cut -d= -f2- | tr -d '"')" \
  PVPICKS_BET_BOX_EVALS=all && ./gradlew :app:test -PdocsPrebuilt=true --rerun --tests '*BetBoxEvalTest'
```

`PVPICKS_BET_BOX_EVALS` also takes a comma list (`beta1,cases`). Summarize
pass/fail per set from the `PASS`/`FAIL` lines in
`app/build/test-results/test/TEST-com.p2picks.app.betbox.BetBoxEvalTest.xml`
(system-out); each miss's trace is in `app/build/reports/bet-box-evals.md`
under "## Misses", as `### set/id (severity)`.

## Judging misses

- Readings aren't deterministic (about 1 in 10 changes over 3 tries). Before
  calling a miss a regression, run the old code on the same sets: `git
  worktree add` the base commit in the scratchpad, copy
  `docs/site/.vitepress/dist` into it, run there, then remove the worktree.
- Never change code or phrases because of a blind set's miss. If a blind miss
  is seen and acted on, write that down in the README (that case stops being
  blind).
- An expectation that predates an owner decision stays as written in blind
  sets; in other sets, update it and say which decision.

## A new set from the owner's marks

1. The owner exports marked rows from the admin Bet log (Export: JSON in the
   eval format; wrong rows have an empty `expect` and what they `got`).
2. Fill each wrong row's `expect` from the owner's principles
   (`reference/domain-rules.md`, "Bet box"). Ask only where a principle
   doesn't decide it.
3. Save the day's slate beside it as `{set}.slate.json` (the games and
   pickable players with positions, from prod, read-only SQL piped over SSH;
   see `beta1.slate.json`'s `_note`).
4. Replace names of real people who aren't players (friends, family) with a
   name no slate player has.
5. Add the set to `BetBoxEvalTest.SETS` and the README. A set nobody has tuned
   on is the next blind set: run it once before any fix, and record its score.
