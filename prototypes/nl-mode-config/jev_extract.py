"""Architecture J: Jev decides the config.

Jev only judges (choice / noul / score), so it can't write values. Code
finds every candidate in the messages first: each number with its context,
the roster, the stat list. Jev then decides which candidate plays which role,
all fields in one parallel request. A custom question's wording (u2pick) comes
from code; Gemini is called only when that can't parse it.

Returns the same shape as the Gemini extractor, so the rest of the pipeline
(merge, refusals, setup fields, schema check) doesn't change.
"""

from __future__ import annotations

import re

import rules

import modes

FIELD_MIN = 0.50   # a role Jev is less sure of than this counts as "not said"

_WORDS = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9,
          "ten": 10, "eleven": 11, "twelve": 12, "fifteen": 15, "twenty": 20, "thirty": 30}
_NUM = re.compile(
    r"(?P<sign>[+\-−]|\b(?:minus|giving|laying|plus|getting|taking)\s+)?(?:\b[ou](?=\d))?(?<![\d:.])(?P<num>\d+(?:\.\d+)?)(?![\d:]|fun)",
    re.IGNORECASE)
# Money slang ("a buck", "5 bucks", "$5") is read as points; replies only ever say points.
_WORD_NUM = re.compile(r"\b(half a|a half|a(?=\s+(?:point|pt|buck|dollar)\b)|" + "|".join(_WORDS)
                       + r")\b(?:\s+(point|pt|bucks?|dollars?))?",
                       re.IGNORECASE)
_DURATION = re.compile(r"\b(\d+|an?|one)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)\b(\s+(turns?|to act|per turn|decisions?))?",
                       re.IGNORECASE)

_TIMER_WORDS = re.compile(r"\b(window|timer|clock|to pick|to lock|lock|turns?|to act|seconds?|secs?)\b", re.IGNORECASE)


_NEG_WORDS = ("-", "−", "minus", "giving", "laying")
_SIGN_WORDS = r"(?P<sign>\b(?:minus|giving|laying|plus|getting|taking)\s+)?"
_NUMBER_WORD = r"(?P<n>\d+|" + "|".join(_WORDS) + r")"
# Spoken numbers: "minus three and a half" is -3.5, "laying five" is -5 (voice-to-text writes numbers out).
_COMPOUND = re.compile(_SIGN_WORDS + r"\b" + _NUMBER_WORD + r"\s+and\s+a\s+half\b", re.IGNORECASE)
_SIGNED_WORD = re.compile(r"\b(?P<sign>minus|giving|laying|plus|getting|taking)\s+"
                          r"(?P<n>" + "|".join(_WORDS) + r")\b(?!\s+and\s+a\s+half)", re.IGNORECASE)


def _word_value(n: str) -> float:
    return float(n) if n.isdigit() else float(_WORDS[n.lower()])


def number_candidates(text: str) -> list[dict]:
    """Every number in the text with its sign and a little context, deduplicated by value."""
    found, covered = [], []
    for rx, half in ((_COMPOUND, 0.5), (_SIGNED_WORD, 0.0)):
        for m in rx.finditer(text):
            if any(a <= m.start() < b for a, b in covered):
                continue
            sign = (m.group("sign") or "").strip().lower()
            v = (_word_value(m.group("n")) + half) * (-1 if sign in _NEG_WORDS else 1)
            found.append((m.start(), v, m.group(0).strip()))
            covered.append((m.start(), m.end()))
    inside = lambda m: any(a <= m.start() < b for a, b in covered)  # noqa: E731
    for m in _NUM.finditer(text):
        if inside(m):
            continue
        sign = (m.group("sign") or "").strip().lower()
        v = float(m.group("num")) * (-1 if sign in _NEG_WORDS else 1)
        raw = m.group(0).strip()
        if m.start() > 0 and text[m.start() - 1] == "$":
            raw = "$" + raw
        found.append((m.start(), v, raw))
    for m in _WORD_NUM.finditer(text):
        if inside(m):
            continue
        w = m.group(1).lower()
        v = 0.5 if "half" in w else 1.0 if w == "a" else float(_WORDS[w])
        found.append((m.start(), v, m.group(0)))
    out, seen = [], set()
    for start, v, raw in sorted(found):
        if v in seen:
            continue
        seen.add(v)
        ctx = text[max(0, start - 28): start + len(raw) + 28].replace("\n", " ")
        out.append({"key": f"n{len(out)}", "value": v, "raw": raw, "context": ctx})
    return out


def durations(text: str) -> tuple[int | None, int | None]:
    """(pick window seconds, card turn seconds) said in the text, by code."""
    window = turn = None
    for m in _DURATION.finditer(text):
        n = 1 if m.group(1).lower() in ("a", "an", "one") else int(m.group(1))
        unit = m.group(2).lower()[0]
        # A bare "3s" is slang for threes; "30s" or "5s to pick" is a time.
        if m.group(2).lower() == "s" and n < 10 and not m.group(3) and not _TIMER_WORDS.search(text):
            continue
        secs = n * {"s": 1, "m": 60, "h": 3600}[unit]
        if m.group(3):
            turn = secs
        else:
            window = secs
    return window, turn


_YESNO = re.compile(r"^(will|does|do|is|are|can|did|has|have|should|would|could|was|were)\b", re.IGNORECASE)
_STAKE = re.compile(r"\b(\d+(\.\d+)?|half a|a|one|two|three|four|five)\s*(points?|pts?)\b.*$", re.IGNORECASE)
_LEAD = re.compile(r"^\s*(4\s*fun|for fun|just for fun|no points)\s*[:,-]\s*", re.IGNORECASE)


def u2pick_text(text: str) -> tuple[str | None, list[str] | None]:
    """Question and options by plain parsing; (None, None) when it can't tell."""
    t = _LEAD.sub("", text.strip())
    q_part, _, _rest = t.partition("?")
    has_q = "?" in t
    head, colon, tail = q_part.partition(":")
    options = None
    if colon:
        opts = [o.strip(" .") for o in re.split(r",|\bor\b", _STAKE.sub("", tail)) if o.strip(" .")]
        if len(opts) >= 2:
            options, q_part = opts, head
    q = q_part.strip(" ,.")
    if not q or (not has_q and not options):
        return None, None
    if options is None:
        if not _YESNO.match(q):
            return None, None
        options = ["Yes", "No"]
    q = q[0].upper() + q[1:]
    return (q if q.endswith("?") else q + "?"), options


def _choice_numbers(nums: list[dict], role: str) -> dict:
    crit = {n["key"]: f"{n['raw']} (in: \"…{n['context']}…\")" for n in nums}
    crit["none"] = "No number in the messages is this."
    return {"type": "choice", "criteria": crit, "instructions": f"Which number in the user's messages is {role}?"}


def _tri(on: str, off: str) -> dict:
    return {"type": "choice", "criteria": {"on": on, "off": off, "unsaid": "Not mentioned."}}


def fields(jev, llm, mode: str, game: dict | None, stats: list[str], transcript: str, user_text: str):
    """Returns (extracted, trace_steps)."""
    steps = []
    nums = number_candidates(user_text)
    window, turn = durations(user_text)
    q: dict = {
        "for_fun": {"type": "noul", "instructions": "Does the user say this is for fun / 4fun / with no points at stake?"},
    }
    if nums:
        q["wager"] = _choice_numbers(nums, "the points each player stakes (the wager, ante or big blind), usually "
                                           "said as 'for a point', ', 2 points' at the end, '1 pt', '3 points each', or as money slang that means points here ('$5', '5 bucks', 'a buck'); never "
                                           "a line, total, spread or stat number")

    roster = {p["id"]: f"{rules.with_aliases(p)}, {p['team']}" for p in game["players"]} if game else {}
    if mode == "spreads" and game:
        q["team"] = {"type": "choice", "instructions": "Which team was the spread number said for?",
                     "criteria": {game["away"]["abbr"]: game["away"]["name"], game["home"]["abbr"]: game["home"]["name"],
                                  "none": "No spread given yet."}}
        if nums:
            q["spread"] = _choice_numbers(nums, "the point spread (handicap) for that team")
    if mode == "totals" and nums:
        q["total"] = _choice_numbers(nums, "the over/under line for the combined score")
    if mode in ("spreads", "totals", "player_props", "king_of_the_hill"):
        q["no_ot"] = {"type": "noul", "instructions": "Does the user say overtime should NOT count?"}
    if mode == "player_props" and game:
        q["player"] = {"type": "choice", "criteria": roster | {"none": "No player named."},
                       "instructions": "Which player is the bet about?"}
        q["stat"] = {"type": "choice", "criteria": {s: s.replace("_", " ") for s in stats} | {"none": "No stat named."},
                     "instructions": "Which stat? ('threes' = threes made, 'boards' = rebounds, 'dimes' = assists)"}
        if nums:
            q["line"] = _choice_numbers(nums, "the player's over/under line")
    if mode == "king_of_the_hill" and game:
        for i, nth in ((1, "first"), (2, "second")):
            q[f"p{i}"] = {"type": "choice", "criteria": roster | {"none": "Not named."},
                          "instructions": f"Which player is the {nth} one named in the race?"}
            q[f"s{i}"] = {"type": "choice", "criteria": {s: s.replace("_", " ") for s in stats} | {"none": "Not said."},
                          "instructions": f"Which stat does the {nth} player race in? A shared stat counts for both."}
            if nums:
                q[f"t{i}"] = _choice_numbers(nums, f"the {nth} player's target (a shared target counts for both)")
    if mode == "u2pick":
        q["settled_by"] = {"type": "choice", "instructions": "Who does the user say decides the result?",
                           "criteria": {"anyone": "Anyone at the table.", "non_participants": "Only people not in the bet.",
                                        "hosts": "The table hosts.", "me": "The user themself ('I decide').",
                                        "unsaid": "Not mentioned."}}
    if mode == "jackblack":
        q["doubling"] = _tri("Doubling down is allowed.", "Doubling down is not allowed.")
        q["splitting"] = _tri("Splitting is allowed.", "Splitting is not allowed.")
        q["pays"] = {"type": "choice", "criteria": {"3:2": "A natural pays 3:2.", "6:5": "A natural pays 6:5.",
                                                    "unsaid": "Not mentioned."}}
    if mode in modes.CARD_MODES and nums:
        q["max_players"] = _choice_numbers(nums, "the most players allowed")
        q["min_players"] = _choice_numbers(nums, "the fewest players needed to start")

    answers, meta = jev.decide(transcript, q)
    low, claims = [], _exclusive_numbers(answers, q)

    def pick(qid):
        a = answers.get(qid) or {}
        k = a.get("choice")
        p = (a.get("probabilities") or {}).get(k, a.get("confidence") or 0)
        if k in (None, "none", "unsaid"):
            return None
        if p < FIELD_MIN:
            low.append(f"{qid} {p:.0%}")
            return None
        return k

    def num(qid, absolute=False):
        if qid in claims:
            return None
        k = pick(qid)
        n = next((c["value"] for c in nums if c["key"] == k), None)
        return abs(n) if (n is not None and absolute) else n

    def noul(qid):
        return (answers.get(qid) or {}).get("noul", 0) >= 0.5

    out: dict = {"for_fun": True if noul("for_fun") else None,
                 "wager_points": num("wager", True), "duration_seconds": window}
    if mode in ("spreads", "totals", "player_props", "king_of_the_hill") and noul("no_ot"):
        out["includes_overtime"] = False
    if mode == "spreads":
        out |= {"team": pick("team"), "spread": num("spread")}
    elif mode == "totals":
        out["total"] = num("total", True)
    elif mode == "player_props" and game:
        pid = pick("player")
        out |= {"player_name": next((p["name"] for p in game["players"] if p["id"] == pid), None),
                "stat": pick("stat"), "line": num("line", True)}
    elif mode == "king_of_the_hill" and game:
        racers = []
        for i in (1, 2):
            pid = pick(f"p{i}")
            t = num(f"t{i}", True)
            racers.append({"player_name": next((p["name"] for p in game["players"] if p["id"] == pid), None),
                           "stat": pick(f"s{i}"), "target": int(t) if t is not None and t == int(t) else t})
        out["racers"] = racers
    elif mode == "u2pick":
        out["settled_by"] = pick("settled_by")
    elif mode in modes.CARD_MODES:
        tri = {"on": True, "off": False}
        out |= {"decision_seconds": turn, "max_players": _int(num("max_players")),
                "min_players": _int(num("min_players"))}
        if mode == "jackblack":
            out |= {"doubling": tri.get(pick("doubling")), "splitting": tri.get(pick("splitting")),
                    "blackjack_pays": pick("pays")}
        out["duration_seconds"] = window
    steps.append(("decide fields", "jev", ", ".join(f"{k}={v}" for k, v in out.items() if v is not None) or "nothing new",
                  {"candidates": [f"{c['key']}={c['value']:g}" for c in nums], "low_confidence": low or None,
                   "number_conflicts": claims or None,
                   "answers": {k: (v.get("choice") if "choice" in v else round(v.get("noul", 0), 2))
                               for k, v in answers.items()}, "usage": meta["usage"]}, meta["ms"]))
    steps.append(("numbers + text", "code", f"{len(nums)} number candidates; window={window}; turn={turn}", None, None))

    if mode == "u2pick":
        question, options = u2pick_text(user_text)
        if question:
            out |= {"question": question, "choices": options}
            steps.append(("question parse", "code", f"{question} {options}", None, None))
        elif llm is not None:
            schema = modes.extraction_schema("u2pick", None, [])
            got, lmeta = llm.extract(
                "Write the custom question and its options from what the user said. Only what they said; "
                "null if unclear. Points have no cash value.",
                f"Conversation:\n{transcript}", schema)
            out |= {"question": got.get("question"), "choices": got.get("choices")}
            for k in ("wager_points", "for_fun"):   # who settles is Jev's call (or the fallback default)
                if out.get(k) is None and got.get(k) is not None:
                    out[k] = got[k]
            # The LLM may only pass on a wager that is a number in the message, never one it made up.
            if out.get("wager_points") not in (None, 0) and got.get("wager_points") == out["wager_points"] \
                    and not any(abs(n["value"] - out["wager_points"]) < 1e-9 for n in nums):
                out["wager_points"] = None
            steps.append(("question fallback", "llm", f"{got.get('question')} {got.get('choices')}",
                          {"model": lmeta["model"], "why": "code couldn't parse the wording"}, lmeta["ms"]))
    return out, steps


SHARED_OK = [{"t1", "t2"}]   # a race may give both players one target


def _exclusive_numbers(answers: dict, q: dict) -> dict:
    """Each number fills one role. When roles claim the same number, the most confident keeps it.
    Returns {losing question id: winner} for the trace."""
    by_key: dict = {}
    for qid, spec in q.items():
        a = answers.get(qid) or {}
        k = a.get("choice")
        if spec.get("type") == "choice" and k and k.startswith("n") and k[1:].isdigit():
            by_key.setdefault(k, []).append((float((a.get("probabilities") or {}).get(k, 0)), qid))
    losers = {}
    for k, roles in by_key.items():
        roles.sort(reverse=True)
        winner = roles[0][1]
        for _, qid in roles[1:]:
            if not any({winner, qid} <= pair for pair in SHARED_OK):
                losers[qid] = winner
    return losers


_LOW_TO_NEED = {"wager": "wager", "team": "spread", "spread": "spread", "total": "total", "player": "player",
                "stat": "stat", "line": "line", "p1": "racers", "p2": "racers", "s1": "racers", "s2": "racers",
                "t1": "racers", "t2": "racers", "max_players": "max players", "min_players": "min players"}


def low_fields(steps) -> list[str]:
    """Fields Jev answered but under FIELD_MIN: the setup should point at them."""
    for name, _layer, _summary, detail, _ms in steps:
        if name == "decide fields" and detail and detail.get("low_confidence"):
            return list(dict.fromkeys(_LOW_TO_NEED[q.split()[0]] for q in detail["low_confidence"]
                                      if q.split()[0] in _LOW_TO_NEED))
    return []


def _int(v):
    return int(v) if v is not None and v == int(v) else v
