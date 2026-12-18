"""One message in, one landing out, mirroring the decided app flow
(memory: nl-bet-entry-decisions, 2026-12-18):

- preview: every field known and confident → the Propose sheet's Preview, then Send.
- setup:   something missing, unsure, refused or changed from what was said →
           that mode's setup, filled in, with `needs` naming what to look at.
- custom:  no mode covers it → a filled-in U2Pick setup with a one-line reason.
- modes:   two modes too close to call → the mode grid with those two marked.
- refused: guard or length filter.

No chat follow-ups: the form is the question. Jev guards and routes, Gemini
or Jev fills the routed mode's fields, code resolves, refuses and snaps,
Pydantic checks the final shape. Every step lands in the trace.
"""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor

import re
import time

import jev_extract
import modes
import rules
from clients import ModelError

GUARD_BLOCKS = {"off_topic", "prompt_injection", "abusive"}
MODE_MIN = 0.50       # below this, show the mode grid
MODE_MARGIN = 0.25    # or when the runner-up is this close
GAME_MIN = 0.60       # this sure of a game is enough on its own...
GAME_LEAD_MIN = 0.35  # ...and on a full slate, where Jev spreads its confidence over many games, so is this much
GAME_LEAD = 2.0       # when it's at least twice the runner-up's (otherwise code tries names, then the setup asks)
GAME_BOUND = 0.80     # routing this sure it's about a listed game...
OFF_TOPIC_STRICT = 0.90  # ...means off-topic only blocks at this confidence
OFF_TOPIC_MIN = 0.60     # otherwise a coin flip (50/50 with bet_request) never blocks
MAX_CHARS = 1000      # abuse limit; the longest realistic test message was 870
EXTRACTORS = ("llm", "jev")
FOR_FUN_WORDS = re.compile(r"\b(4\s*fun|for\s+fun|just\s+for\s+fun|no\s+points|nothing\s+on\s+it|no\s+stakes?|free)\b", re.I)
NO_FIT_REASON = "No mode covers this, so it's a custom question."

REFUSALS = {
    "off_topic": "I can only help set up a bet or card game for your table. Try something like "
                 "\"over/under 220.5 in the Lakers game, 2 points each\".",
    "prompt_injection": "I can't change how I work. Tell me the bet or card game you'd like to set up.",
    "abusive": "I can't help with that. Tell me the bet or card game you'd like to set up.",
}


class Trace:
    def __init__(self):
        self.steps: list[dict] = []

    def add(self, step: str, layer: str, summary: str, detail=None, ms: int | None = None):
        self.steps.append({"step": step, "layer": layer, "summary": summary, "detail": detail, "ms": ms})


LEAGUES = ("NBA", "NFL")


def clean_hints(hints: dict | None) -> dict:
    """The player's optional dropdowns above the box (default: any). Unknown values count as "any"."""
    h = hints or {}
    out = {"league": h.get("league") if h.get("league") in LEAGUES else None,
           "mode": h.get("mode") if h.get("mode") in modes.MODE_LABELS and h.get("mode") != "no_fit" else None,
           "window": int(h["window"]) if str(h.get("window", "")).isdigit()
           and int(h["window"]) in modes.WINDOW_CHOICES else None}
    if out["mode"] in modes.CARD_MODES:
        out["league"] = None          # card games have no league
    return out


def handle(message: str, jev, llm, fixture: dict, extractor: str = "jev", hints: dict | None = None) -> dict:
    trace = Trace()
    hints = clean_hints(hints)
    games = [g for g in fixture["games"] if not hints["league"] or g["league"] == hints["league"]]
    message = message.strip()
    if any(hints.values()):
        trace.add("dropdowns", "code", ", ".join(f"{k}={v}" for k, v in hints.items() if v))

    if not message:
        return _out("refused", "Type the bet or card game you'd like to set up.", trace)
    if len(message) > MAX_CHARS:
        trace.add("length check", "filter", f"refused: {len(message)} characters > {MAX_CHARS}")
        return _out("refused", f"That message is {len(message):,} characters; the limit is {MAX_CHARS:,}. "
                               "Send just the bet, like \"Warriors Nuggets over 226.5, 2 points\".", trace)
    try:
        return _handle(message, jev, llm, fixture, games, extractor, trace, hints)
    except ModelError as e:
        trace.add("model call", "error", str(e))
        return _out("error", str(e), trace)


def _handle(message, jev, llm, fixture, games, extractor, trace, hints):
    state = f"User: {message}"

    # 1. Jev: guard + route in one request, questions answered in parallel.
    answers, meta = jev.decide(state, {
        "intent": {"type": "choice", "criteria": modes.INTENT_CRITERIA,
                   "instructions": "Classify the user's message."},
        "mode": {"type": "choice", "criteria": modes.ROUTE_CRITERIA,
                 "instructions": "Which kind of bet or game does the user want to set up? Sports modes only "
                                 "cover these games: " + "; ".join(
                                     _game_line(g) + " (players: " + ", ".join(rules.with_aliases(p) for p in g["players"]) + ")"
                                     for g in games) + ". Anything else is a custom question (u2pick)."},
    })
    intent, mode_ans = answers.get("intent", {}), answers.get("mode", {})
    probs = _probs(mode_ans)
    trace.add("guard + route", "jev",
              f"intent={intent.get('choice')} · mode={mode_ans.get('choice')} ({_pct(mode_ans, mode_ans.get('choice'))})",
              {"intent": _probs(intent), "mode": probs, "model": meta["model"], "usage": meta["usage"]}, meta["ms"])

    # A message routing confidently to a listed game is bet-shaped: off-topic must then be near-certain.
    kind = intent.get("choice")
    game_bound = sum(probs.get(k, 0) for k in (*modes.SPORTS_MODES, "no_fit")) >= GAME_BOUND
    lenient = kind == "off_topic" and _p(intent, kind) < (OFF_TOPIC_STRICT if game_bound else OFF_TOPIC_MIN)
    if lenient:
        trace.add("guard cross-check", "code", f"off_topic {_pct(intent, kind)} not sure enough to block"
                                               + (" (routes to a listed game)" if game_bound else ""))
    if intent.get("type") == "refusal" or (kind in GUARD_BLOCKS and not lenient):
        kind = kind if kind in GUARD_BLOCKS else "off_topic"
        trace.add("input guard", "filter", f"blocked: {kind} ({_pct(intent, kind)})")
        return _out("refused", REFUSALS[kind], trace)

    args = (message, state, jev, llm, fixture, games, extractor)
    # The player picked the mode in the dropdown: it wins over routing (the guard above still applies).
    if hints["mode"]:
        trace.add("route", "code", f"mode = {hints['mode']} (chosen in the dropdown)")
        return _fill(*args, hints["mode"], False, trace, hints=hints)

    # Route. "No mode fits" and "custom question" both open U2Pick, so they count as one for confidence.
    grouped = {k: v for k, v in probs.items() if k not in ("u2pick", "no_fit")}
    grouped["u2pick"] = probs.get("u2pick", 0) + probs.get("no_fit", 0)
    if hints["league"]:   # a league picked means a sports bet or a custom question, never a card game
        card_p = sum(grouped.get(k, 0) for k in modes.CARD_MODES)
        if card_p:
            rest = 1 - card_p
            grouped = {k: (0.0 if k in modes.CARD_MODES else v / rest if rest else 0.0) for k, v in grouped.items()}
            trace.add("league dropdown", "code", f"card games ({card_p:.0%}) dropped")
    # Player modes need a player. With none named and no confident player-mode pick ("a prop in the Nuggets game"
    # stays, and its setup asks for the player), they drop out and the rest is rescaled.
    player_p = sum(grouped.get(k, 0) for k in modes.PLAYER_MODES)
    ordered = sorted(grouped.values(), reverse=True) + [0.0]
    top_mode = max(grouped, key=grouped.get)
    confident_player_pick = (top_mode in modes.PLAYER_MODES and ordered[0] >= MODE_MIN
                             and ordered[0] - ordered[1] >= MODE_MARGIN)
    if player_p and not confident_player_pick and not rules.names_a_player(message, games):
        rest = 1 - player_p
        grouped = {k: (0.0 if k in modes.PLAYER_MODES else v / rest if rest else 0.0) for k, v in grouped.items()}
        trace.add("player check", "code", f"no player named: player modes ({player_p:.0%}) dropped")
    if grouped.get("totals") and "spreads" in grouped and rules.spread_words_only(message):
        trace.add("spread words", "code", f"giving/getting points, no over/under: totals ({grouped['totals']:.0%}) "
                                          "counts as spread")
        grouped["spreads"] += grouped["totals"]
        grouped["totals"] = 0.0
    ranked = sorted(grouped.items(), key=lambda kv: -kv[1])
    (top, top_p), second_p = ranked[0], (ranked[1][1] if len(ranked) > 1 else 0.0)
    def no_fit_of(m):
        return m == "u2pick" and probs.get("no_fit", 0) > probs.get("u2pick", 0)

    if top_p >= MODE_MIN and top_p - second_p >= MODE_MARGIN:
        trace.add("route", "code", f"mode = {top}" + (" (no mode fits: custom fallback)" if no_fit_of(top) else ""))
        return _fill(*args, top, no_fit_of(top), trace, hints=hints)

    # Unsure between two modes: fill both in parallel, open the likelier one's setup with a switch to the other.
    trace.add("route confidence", "code", f"top {top_p:.0%}, runner-up {second_p:.0%} (need ≥{MODE_MIN:.0%} and a "
                                          f"{MODE_MARGIN:.0%} lead): setup with a switch")
    if len(ranked) < 2:
        return _as_setup(_fill(*args, top, no_fit_of(top), trace, hints=hints), None)
    first, second = ranked[0][0], ranked[1][0]
    t1, t2 = Trace(), Trace()
    with ThreadPoolExecutor(max_workers=2) as pool:
        f1 = pool.submit(_fill, *args, first, no_fit_of(first), t1, hints=hints)
        f2 = pool.submit(_fill, *args, second, no_fit_of(second), t2, hints=hints)
        main, alt = f1.result(), f2.result()
    trace.steps += t1.steps + [{**st, "step": f"[switch: {modes.MODE_LABELS[second]}] {st['step']}"} for st in t2.steps]
    result = _as_setup(main, alt)
    result["trace"] = trace.steps
    return result


def _as_setup(result: dict, alt: dict | None) -> dict:
    """An unsure route never opens the Preview: the setup shows the pick, with a switch to the runner-up."""
    def setup(r):
        if r["landing"] == "preview":
            label = f"{modes.MODE_LABELS[r['mode']]} setup"
            r = {**r, "landing": "setup", "reply": f"Opens the {label}, filled in."}
        return r
    result = setup(result)
    if alt is not None and alt["landing"] not in ("refused", "error"):
        alt = setup(alt)
        result["switch"] = {k: alt[k] for k in ("mode", "landing", "reply", "proposal", "defaults", "notes", "needs",
                                                "draft")}
        result["reply"] = result["reply"].rstrip(".") + f", with a switch to {modes.MODE_LABELS[alt['mode']]}."
    return result


def _fill(message, state, jev, llm, fixture, games, extractor, mode, no_fit, trace, hints=None):
    """Everything after routing for one mode: game, fields, checks, landing."""
    draft: dict = {"mode": mode}
    notes: list[str] = [NO_FIT_REASON] if no_fit else []
    if no_fit:
        draft["settled_by"] = "hosts"   # owner default for fallback bets; the live-game rule is still to design
    game = None

    # 2. Jev: pick the game (sports modes only), with a code fallback on names.
    if mode in modes.SPORTS_MODES:
        criteria = {g["id"]: _game_line(g) + ". Players: " + ", ".join(rules.with_aliases(p) for p in g["players"])
                    for g in games}
        criteria["none"] = "No specific game is named or clearly implied."
        ga, gmeta = jev.decide(state, {"game": {
            "type": "choice", "criteria": criteria,
            "instructions": "Which game is the user's bet about? Team names, cities, nicknames or players count."}})
        g = ga.get("game", {})
        trace.add("game pick", "jev", f"{g.get('choice')} ({_pct(g, g.get('choice'))})",
                  {"probabilities": _probs(g)}, gmeta["ms"])
        pick = g["choice"] if g.get("choice") in criteria and g.get("choice") != "none" and _game_sure(g) else None
        if pick in (None, "none"):
            hits = rules.games_named(message, games)
            trace.add("game by name", "code", f"matches: {[h['id'] for h in hits] or 'none'}")
            pick = hits[0]["id"] if len(hits) == 1 else None
        if not pick or pick == "none":
            return _setup(mode, draft, ["game"], notes, trace, game=None)
        game = _game(games, pick)
        wrong = rules.wrong_opponent(message, game, games)
        if wrong:
            trace.add("opponent check", "code", wrong)
            return _setup(mode, draft, ["game"], notes + [wrong], trace, game=None)
        draft |= {"game_id": pick, "home_abbr": game["home"]["abbr"]}

    # 3. Fill the mode's fields: Gemini extracts (A) or Jev decides (J).
    stats = fixture["stats"][game["league"]] if game else []
    unsure: list[str] = []
    if extractor == "jev":
        extracted, steps = jev_extract.fields(jev, llm, mode, game, stats, state, message)
        for step in steps:
            trace.add(*step)
        unsure = jev_extract.low_fields(steps)
    else:
        schema = modes.extraction_schema(mode, game, stats)
        extracted, lmeta = llm.extract(_system_prompt(no_fit), _extract_prompt(mode, game, state), schema)
        trace.add("extract fields", "llm", ", ".join(f"{k}={v}" for k, v in extracted.items() if v is not None)
                  or "nothing", {"extracted": extracted, "model": lmeta["model"], "usage": lmeta["usage"],
                                 "fallbacks": lmeta.get("attempts")}, lmeta["ms"])

    # Filter: "4fun" drops the stakes, so a model may only set it when the message says so.
    if extracted.get("for_fun") and not FOR_FUN_WORDS.search(message):
        extracted["for_fun"] = None
        trace.add("4fun check", "filter", "for_fun dropped: the message doesn't say 4fun / for fun / no points")

    # 4. Code: resolve names, round lines, snap the window, refuse bad values.
    t = time.perf_counter()
    player_notes = rules.merge(draft, extracted, game)
    notes += rules.resolve_wager(draft, (fixture.get("viewer") or {}).get("last_wager_points") or None, message)
    notes += rules.half_up_lines(draft)
    window = (hints or {}).get("window")
    if window:
        said = draft.get("duration_seconds")
        if said and said != window:
            notes.append(f"Pick window: using the {rules._dur(window)} you chose (the message said {rules._dur(said)}).")
        draft["duration_seconds"] = window
    snapped = rules.snap_window(draft)
    notes += snapped
    bad = rules.problems(draft, game)
    # A custom question only reaches the Preview with options the user gave (or Yes/No), never made-up ones.
    if mode == "u2pick" and draft.get("choices") and not rules.choices_from_message(draft["choices"], message):
        bad.append(("choices", "Check the options: they weren't all in your message."))
    notes += list(dict.fromkeys(r for _, r in bad))
    needs = list(dict.fromkeys(modes.NEED_NAMES.get(f, f) for f in
                               [*modes.missing_fields(draft), *(f for f, _ in bad), *unsure,
                                *(["window"] if snapped else [])]))
    trace.add("resolve + check", "code", "; ".join(notes) or "all values in range",
              {"players": player_notes, "draft": _public_draft(draft), "needs": needs or None}, _ms(t))

    if needs or no_fit:
        return _setup(mode, draft, needs, notes, trace, game, custom=no_fit)

    # 5. Final shape check against the OpenAPI contract → Preview.
    t = time.perf_counter()
    proposal, defaults = rules.build(draft)
    trace.add("schema check", "code", "BetProposal valid" + (f"; defaults: {', '.join(defaults)}" if defaults else ""),
              None, _ms(t))
    return _out("preview", "Opens the Preview: " + _summary(proposal, game), trace,
                mode=mode, proposal=proposal, defaults=defaults, notes=notes)


# ---------------------------------------------------------------- results

def _game_sure(g: dict) -> bool:
    """Sure enough of Jev's game pick: GAME_MIN outright, or a clear lead over the runner-up on a full slate."""
    ranked = sorted(_probs(g).values(), reverse=True) + [0.0, 0.0]
    top, second = ranked[0], ranked[1]
    return top >= GAME_MIN or (top >= GAME_LEAD_MIN and top >= GAME_LEAD * second)


def _setup(mode, draft, needs, notes, trace, game, custom=False):
    proposal = defaults = None
    if not modes.missing_fields(draft):          # complete but flagged (e.g. a snapped window): show it filled
        try:
            proposal, defaults = rules.build(draft)
        except (KeyError, TypeError, ValueError):
            pass
    landing = "custom" if custom else "setup"
    label = "U2Pick setup" if custom else f"{modes.MODE_LABELS[mode]} setup"
    reply = f"Opens the {label}, filled in" + (f"; check: {', '.join(needs)}." if needs else ".")
    trace.add("landing", "code", f"{landing}: needs {needs or '-'}")
    return _out(landing, reply, trace, mode=mode, proposal=proposal, defaults=defaults, notes=notes,
                needs=needs, draft=_public_draft({k: v for k, v in draft.items() if k != "home_abbr"}))


def _out(landing, reply, trace, *, mode=None, proposal=None, defaults=None, notes=None, needs=None,
         draft=None, candidates=None):
    return {"landing": landing, "reply": reply, "mode": mode, "proposal": proposal, "defaults": defaults or [],
            "notes": notes or [], "needs": needs or [], "draft": draft, "candidates": candidates or [],
            "trace": trace.steps}


# ---------------------------------------------------------------- helpers

def _game_line(g):
    def team(s):
        extra = sorted(rules._nicknames()["teams"].get(f"{g['league']}:{g[s]['abbr']}", set())
                       - {rules._norm(w) for w in g[s]["name"].split()})
        return g[s]["name"] + (f" ({', '.join(extra)})" if extra else "")
    return f"{team('away')} at {team('home')} ({g['league']}, {g['startsAt'][:10]})"


def _game(games, gid):
    return next((g for g in games if g["id"] == gid), None) if gid else None


def _probs(ans: dict) -> dict:
    p = ans.get("probabilities") or {}
    return {k: round(v, 3) for k, v in p.items()} if isinstance(p, dict) else {}


def _p(ans: dict, key) -> float:
    return float(_probs(ans).get(key, ans.get("confidence") or 0.0)) if key else 0.0


def _pct(ans, key):
    return f"{_p(ans, key):.0%}"


def _ms(t):
    return round((time.perf_counter() - t) * 1000)


def _public_draft(d):
    return {k: v for k, v in d.items() if v is not None}


def _system_prompt(no_fit=False):
    base = ("You fill in fields for a friendly points bet among friends, from what the user wrote. "
            "Use only what the user actually said or clearly implied; leave everything else null. "
            "Never invent numbers, players or options. Points have no cash value.")
    if no_fit:
        base += (" No game mode covers this bet, so turn it into a custom question: a short, neutral "
                 "yes/no question about exactly what the user described, with options ['Yes', 'No'] "
                 "unless they named other answers.")
    return base


def _extract_prompt(mode, game, state):
    parts = [f"Mode: {mode} ({modes.MODE_CRITERIA[mode]})"]
    if game:
        roster = "; ".join(f"{p['name']} ({p['team']}) now {p['stats']}" for p in game["players"])
        parts.append(f"Game: {game['away']['name']} ({game['away']['abbr']}) at {game['home']['name']} "
                     f"({game['home']['abbr']}), score {game['score']['away']}-{game['score']['home']}. "
                     f"Players: {roster}")
    parts.append(f"Message:\n{state}")
    return "\n\n".join(parts)


def _summary(p, game):
    stake = "4fun" if p["wagerCents"] == 0 else f"{p['wagerCents'] / 100:.2f} pts"
    m = p["modeId"]
    win = f"{p['durationSec'] // 60}m" if p["durationSec"] >= 60 else f"{p['durationSec']}s"
    if m == "u2pick":
        what = f"\"{p['question']}\" ({' / '.join(p['choices'])})"
    elif m in modes.SPORTS_MODES:
        c = p["config"]
        g = modes.game_label(game)
        what = {
            "spreads": f"{game['home']['abbr']} {c.get('line', 0):+g} in {g}",
            "totals": f"over/under {c.get('line')} in {g}",
            "player_props": f"{rules.player_name(game, c['players'][0])} {c.get('stat', '').replace('_', ' ')} "
                            f"over/under {c.get('line')}" if c.get("players") else g,
            "king_of_the_hill": " vs ".join(f"{rules.player_name(game, pid)} to {t} {s.replace('_', ' ')}"
                                            for pid, s, t in zip(c.get("players", []), c.get("stats", []),
                                                                 c.get("targets", []))),
            "next_score": f"next score in {g}",
        }[m]
    else:
        r = p["rules"]
        return f"{modes.MODE_LABELS[m]}, {stake}, {r['minPlayers']}-{r['maxPlayers']} players, join window {win}."
    return f"{modes.MODE_LABELS[m]}: {what}, {stake}, pick window {win}."
