# Natural language → mode config (prototype)

A page that turns one message ("Lakers -3.5 tonight, 2 points each") into a
`BetProposal` shaped like `POST /tables/{id}/bets` in `backend/api/openapi.yaml`,
and says where the app's Propose sheet would open. It's a standalone Flask app.
It doesn't call the P2Picks backend and uses fixture games.

## Landings (the decided app flow)

Each message is standalone. There are no chat follow-ups: the form is the question.

| Landing | When | In the app |
| --- | --- | --- |
| `preview` | Every field known and confident | The Preview; Send posts it |
| `setup` | Something missing, unsure (Jev under 50%), refused, or changed from what was said (a window snapped to an offered tab) | That mode's setup, filled in; `needs` names what to look at |
| `custom` | No mode covers it (e.g. "Pritchard to assist a Tatum bucket") | A filled-in U2Pick setup with "No mode covers this, so it's a custom question."; hosts settle by default |
| `setup` + `switch` | Two modes too close to call (top under 50%, or runner-up within 25 points) | The likelier mode's setup, filled in, with a one-row switch to the runner-up, also filled in; never the Preview |
| `refused` | Guard or length filter | A one-line reason |

**Steering dropdowns** (above the box, all "any" by default): league, mode and pick window. A chosen mode
skips routing (the guard still runs); a league leaves only its games and drops card games; a window wins over one
in the message. The API takes them as `hints: {league, mode, window}`.

## Run

```sh
cd prototypes/nl-mode-config
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
cp .env.example .env        # add GEMINI_API_KEY and OPENROUTER_API_KEY
.venv/bin/python app.py     # http://127.0.0.1:5055
.venv/bin/python -m pytest  # offline tests, fake models
```

## Pipeline (one message)

| Step | Layer | What it does |
| --- | --- | --- |
| Length check | filter | Empty or over 1,000 characters stops before any model call; the reply gives the length and the limit. |
| Guard + route | **Jev** | One Decisions request, two `choice` questions in parallel: intent (`bet_request`, `off_topic`, `prompt_injection`, `abusive`) and mode (the 8 modes plus `no_fit`: about a listed game but nothing a sports mode tracks). |
| Input guard | filter | Injection, abuse or off-topic is refused; Gemini never sees it. If routing is at least 80% sure the message is about a listed game, off-topic must reach 90% to block (bare predictions like "Tatum dunks in the first quarter" read as off-topic otherwise). |
| Route confidence | code | `u2pick` and `no_fit` count together. Top under 50%, or runner-up within 25 points: both modes are filled in, in parallel, and the setup opens on the likelier one with a switch to the other. Player modes drop out of a close call when no roster player is named. |
| Game pick | **Jev** | Sports modes only: a `choice` over the games (with rosters) plus `none`; under 60%, code tries team and player names; still nothing opens the setup asking for the game. |
| Fill fields | **LLM** or **Jev** | See "Two ways to fill the fields". |
| Resolve + check | code | Names → player ids; the spread for either team → the home team's line; points → `wagerCents`; "4fun" is a wager of 0 (there is no separate flag); no wager said → your last wager at this table (fixture `viewer.last_wager_points`), else 1 point, noted on the Preview. Whole-number over/under lines (totals, props) move up half a point so they can't tie. A window that isn't one of the setup's tabs (30s, 1m, 2m, 5m, 10m) snaps to the nearest, shorter on a tie, and opens the setup; no window means the server default, 1m. Out-of-range values are refused with the reason, never clamped. |
| Schema check | code | Pydantic models mirroring the OpenAPI contract. Defaults used are listed. |

The page shows the landing, notes, `needs`, the config JSON and a collapsed trace of each step with its time.

## Two ways to fill the fields

The page's **Fields by** switch picks how step "Extract fields" works. Everything
before it (guard, routing, game pick) and after it (refusals, schema check) is
shared.

- **J, Jev decides the fields (default; the chosen design, 2026-12-18):** Jev
  can't write values (it refuses `extract_*` questions; checked live), so code
  first finds every candidate: each number with its sign and context ("giving
  5.5" is -5.5), durations ("5 minute window", "20 second turns"), the roster
  and stat list. One Jev request then answers every role in parallel ("which
  number is the wager?", "which player?", "is doubling allowed / not /
  unsaid?"). Code makes each number fill only one role (the most confident
  claim wins). A custom question's wording is parsed by code, with the LLM
  (DeepSeek V3.2 through OpenRouter) as fallback only when that fails.
- **A, the LLM fills the fields:** one LLM call with that mode's JSON schema.
  Kept for comparison.

Eval sweep (130 cases, 2026-12-18):

| | Passed | LLM time (median) | Sweep cost |
| --- | --- | --- | --- |
| J + DeepSeek for wording | 127-128 | rarely called; Jev ~0.2 s | under 1 cent |
| A + Gemini (free tier) | 127 | 1.3-6 s, unreliable | $0 |
| A + DeepSeek V3.2 | 122 | 3.9-7.7 s | $0.026 |

DeepSeek's misses all land on the setup (safe): it leaves out choices or
wagers, mixes up window and turn timers, and invents values the checks refuse.

## Evals

```sh
.venv/bin/python evals/run_eval.py --extractor jev --gap 2 --cases holdout2.json --tag mine
```

- `cases.json` (40): the set the prompts and thresholds were tuned on.
- `holdout.json` (30): written later, first run untuned, then used for one round of fixes.
- `holdout2.json` (20): written after all tuning; the honest number.
- `noisy.json` (25): right but messy (rambling, distracting numbers, self-corrections, typos, emoji, a 1,594-character message).
- `fallback.json` (15): no-fit custom fallbacks, controls that must not fall back, and window snapping.
- `archive/`: results from the earlier chat-follow-up design.
- Results go to `evals/results-<tag>.md` (table) and `.json` (full traces).
- `--gap` keeps Gemini under its free tier of 15 requests a minute.

## Files

- `pipeline.py`: the steps above, plus the thresholds.
- `modes.py`: Jev criteria, per-mode extraction schemas, setup field names.
- `rules.py`: name resolution, refusals, Pydantic final models.
- `jev_extract.py`: architecture J (candidates, one Jev request, one-role-per-number).
- `clients.py`: Jev via `POST https://openrouter.ai/api/v1/decisions`, Gemini `generateContent` with retry on 429/503 and model fallback.
- `fixtures/games.json`: the roster and slate (6 NBA and 6 NFL games, 215 players, stats), built by `fixtures/build_slate.py`.
- `fixtures/nicknames.json`: what people type besides real names ("Ant", "Joker", "SGA", "Wolves", "Niners"),
  keyed by player id and `LEAGUE:ABBR`. Made by pasting `fixtures/nicknames-prompt.md` plus the roster into
  a chatbot; edit it freely. When loading, the code skips aliases that repeat a real name or that two players
  share. The models see the aliases in their prompts, and name matching uses them.

## Limits of the prototype

- The pipeline's accepted drawbacks (not deterministic, leans toward making a bet, English only, …) are listed in `PENDING.md` § Natural-language bet builder.

- Rate limit by IP address only (6 a minute, 60 a day); the real app limits by account. The live-game fairness rule for fallback bets isn't designed yet.
- Rules are a copy of the backend's for the demo. The backend stays the authority.
