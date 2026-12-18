"""Regular code: resolve names against game data, refuse out-of-range values
with a clear reason (never silently clamp), and build the final proposal,
checked by Pydantic models that mirror backend/api/openapi.yaml.
"""

from __future__ import annotations

import re

import difflib
import functools
import json
from pathlib import Path
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from modes import CARD_MODES, DEFAULT_DURATION_SEC, LIMITS, SPORTS_MODES, WINDOW_CHOICES


# ---------------------------------------------------------------- merge

def merge(draft: dict, extracted: dict, game: dict | None) -> list[dict]:
    """Fold non-null extracted fields into the draft. Returns resolution notes for the trace."""
    notes = []
    for key in ("wager_points", "for_fun", "duration_seconds", "includes_overtime", "question", "choices",
                "settled_by", "team", "spread", "total", "stat", "line", "decision_seconds", "min_players",
                "max_players", "doubling", "splitting", "blackjack_pays"):
        if extracted.get(key) is not None:
            draft[key] = extracted[key]

    if extracted.get("player_name") and game:
        player, note = resolve_player(extracted["player_name"], game)
        notes.append(note)
        if player:
            draft["player"] = player["id"]

    if extracted.get("racers") and game:
        racers = []
        for r in extracted["racers"][:2]:
            pid = None
            if r.get("player_name"):
                player, note = resolve_player(r["player_name"], game)
                notes.append(note)
                pid = player["id"] if player else None
            racers.append({"player": pid, "stat": r.get("stat"), "target": r.get("target")})
        draft["racers"] = racers
    return notes


def resolve_player(name: str, game: dict) -> tuple[dict | None, dict]:
    """Full name, then any single name part that points at exactly one player, then a close spelling."""
    key = name.strip().lower()
    players = game["players"]
    hit = next((p for p in players if p["name"].lower() == key), None)
    if not hit:
        by_alias = [p for p in players if _norm(name) in player_aliases(p)]
        hit = by_alias[0] if len(by_alias) == 1 else None
    if not hit:
        parts = [p for p in players if key in p["name"].lower().split()]
        hit = parts[0] if len(parts) == 1 else None
    if not hit:
        names = {p["name"].lower(): p for p in players}
        close = difflib.get_close_matches(key, list(names), n=1, cutoff=0.75)
        hit = names[close[0]] if close else None
    if not hit:
        # A misspelled single name ("jokci"): close to exactly one player's first or last name.
        parts: dict = {}
        for p in players:
            for part in p["name"].lower().split():
                parts.setdefault(part, set()).add(p["id"])
        close = difflib.get_close_matches(key, list(parts), n=2, cutoff=0.75)
        ids = {i for c in close[:1] for i in parts[c]}
        hit = next((p for p in players if p["id"] in ids), None) if len(ids) == 1 else None
    return hit, {"said": name, "resolved": hit["name"] if hit else None, "id": hit["id"] if hit else None}


def games_named(text: str, games: list[dict]) -> list[dict]:
    """Games whose team (city, nickname, abbreviation) or player names appear in the text as whole words."""
    import re
    words = set(re.findall(r"[a-z0-9']+", text.lower()))
    hits = []
    for g in games:
        names = {g["away"]["abbr"].lower(), g["home"]["abbr"].lower()}
        for side in ("away", "home"):
            names |= {w for w in g[side]["name"].lower().split()} - {"los", "angeles", "new", "san", "city", "state"}
        for p in g["players"]:
            names |= set(p["name"].lower().replace(".", "").split())
        t = _norm(text)
        aliases = {a for p in g["players"] for a in player_aliases(p)} | {
            n for s in ("away", "home") for n in team_names(g["league"], g[s])}
        if (words - _BET_WORDS) & (names - _BET_WORDS) or any(_says(t, a) for a in aliases):
            hits.append(g)
    return hits


# ---------------------------------------------------------------- refusals

OVER_UNDER_FIELDS = {"totals": "total", "player_props": "line"}


def half_up_lines(d: dict) -> list[str]:
    """Over/under lines said as whole numbers move up half a point ("over 225" -> 225.5), so the
    bet can't tie. Done in code, not by the models. Returns notes for the reply."""
    field = OVER_UNDER_FIELDS.get(d["mode"])
    v = d.get(field) if field else None
    if v is None or v != int(v):
        return []
    d[field] = v + 0.5
    note = f"line {v:g} → {v + 0.5:g} (no ties)"
    d["assumed"] = list(dict.fromkeys((d.get("assumed") or []) + [note]))
    return [note]


def snap_window(d: dict) -> list[str]:
    """A window inside the limits but not one of the setup's tabs snaps to the nearest tab (the
    shorter one on a tie). Outside the limits it's left for problems() to refuse."""
    v = d.get("duration_seconds")
    lo, hi = LIMITS["duration_seconds"]
    if v is None or v in WINDOW_CHOICES or not lo <= v <= hi:
        return []
    snapped = min(WINDOW_CHOICES, key=lambda c: (abs(c - v), c))
    d["duration_seconds"] = snapped
    return [f"window {_dur(v)} → {_dur(snapped)} (the offered windows are "
            f"{', '.join(_dur(c) for c in WINDOW_CHOICES)})"]


def _dur(sec: int) -> str:
    return f"{sec // 60}m" if sec >= 60 and sec % 60 == 0 else f"{sec}s"


def problems(d: dict, game: dict | None) -> list[tuple[str, str]]:
    """(field, reason) for every value the server would refuse. Bad fields are cleared so they get re-asked."""
    out: list[tuple[str, str]] = []
    mode = d["mode"]

    def refuse(field: str, reason: str, *clear: str):
        out.append((field, reason))
        for f in clear or (field,):
            d.pop(f, None)

    if d.get("wager_points") is not None:
        lo, hi = LIMITS["wager_points"]
        w = d["wager_points"]
        if w != 0 and not lo <= w <= hi:
            refuse("wager_points", f"Wagers go from {lo:.2f} to {hi:.2f} points (or 4fun); {w:g} is outside that.")
        elif abs(w * 100 - round(w * 100)) > 1e-9:
            refuse("wager_points", f"Wagers go in steps of 0.01 points; {w:g} isn't one.")

    if d.get("duration_seconds") is not None:
        lo, hi = LIMITS["duration_seconds"]
        if not lo <= d["duration_seconds"] <= hi:
            refuse("duration_seconds", f"The window runs {lo} seconds to {hi // 60} minutes; "
                                       f"{d['duration_seconds']} seconds is outside that.")

    if mode == "u2pick":
        q = d.get("question")
        if q and len(q) > LIMITS["question_len"]:
            refuse("question", f"Questions max out at {LIMITS['question_len']} characters.")
        ch = d.get("choices")
        if ch:
            ch = [c.strip() for c in ch if c and c.strip()]
            d["choices"] = ch
            lo, hi = LIMITS["choices"]
            if not lo <= len(ch) <= hi:
                refuse("choices", f"A question needs {lo} to {hi} options; got {len(ch)}.")
            elif len({c.lower() for c in ch}) != len(ch):
                refuse("choices", "Options must all be different.")
            elif any(len(c) > LIMITS["choice_len"] for c in ch):
                refuse("choices", f"Each option maxes out at {LIMITS['choice_len']} characters.")
            elif any(c.lower() == "no guess" for c in ch):
                refuse("choices", '"No guess" is reserved for joining without a pick.')

    def half_step(x: float) -> bool:
        return abs(x * 2 - round(x * 2)) < 1e-9

    if mode == "spreads" and d.get("spread") is not None:
        if not half_step(d["spread"]):
            refuse("spread", "Spreads go in half points (like -3 or -3.5).", "spread", "team")
    if mode == "totals" and d.get("total") is not None:
        t = d["total"]
        combined = game["score"]["away"] + game["score"]["home"] if game else 0
        if not half_step(t) or t <= 0:
            refuse("total", "Totals go in half points above 0 (like 220.5).")
        elif t <= combined:
            refuse("total", f"The combined score is already {combined}; the total has to be above that.")
    if mode == "player_props" and game and d.get("line") is not None:
        if not half_step(d["line"]):
            refuse("line", "Lines go in half points (like 4.5).")
        elif d.get("player") and d.get("stat"):
            cur = player_stat(game, d["player"], d["stat"])
            if d["line"] <= cur:
                refuse("line", f"{player_name(game, d['player'])} already has {cur} {d['stat'].replace('_', ' ')}; "
                               "the line has to be above that.")
    if mode == "king_of_the_hill" and game and d.get("racers"):
        rs = d["racers"]
        if len(rs) == 2 and rs[0].get("player") and rs[0].get("player") == rs[1].get("player"):
            refuse("racers", "The race needs two different players.")
        else:
            for r in rs:
                if r.get("player") and r.get("stat") and r.get("target") is not None:
                    cur = player_stat(game, r["player"], r["stat"])
                    if r["target"] <= cur:
                        refuse("racers", f"{player_name(game, r['player'])} already has {cur} "
                                         f"{r['stat'].replace('_', ' ')}; the target has to be above that.")
                        break

    if mode in CARD_MODES:
        lo, hi = LIMITS["decision_seconds"]
        if d.get("decision_seconds") is not None and not lo <= d["decision_seconds"] <= hi:
            refuse("decision_seconds", f"Turn timers run {lo} to {hi} seconds.")
        plo, phi = LIMITS[f"{mode}_players"]
        for f in ("min_players", "max_players"):
            if d.get(f) is not None and not plo <= d[f] <= phi:
                refuse(f, f"{'Jackblack' if mode == 'jackblack' else 'Hold' + chr(39) + 'em'} seats {plo} to {phi} players.")
        if d.get("min_players") and d.get("max_players") and d["min_players"] > d["max_players"]:
            refuse("max_players", "The most players can't be fewer than the fewest.", "min_players", "max_players")
    return out


def player_stat(game: dict, pid: str, stat: str) -> int:
    return next(p for p in game["players"] if p["id"] == pid)["stats"].get(stat, 0)


def player_name(game: dict, pid: str) -> str:
    return next(p for p in game["players"] if p["id"] == pid)["name"]


# ---------------------------------------------------------------- final shape

Wager = Annotated[int, Field(ge=0, le=1000)]
Duration = Annotated[int, Field(ge=30, le=600)]


DEFAULT_WAGER_POINTS = 1.00   # the server's WAGER_DEFAULT, the slider's start


# Words that state a wager: "for a point", "for 2 pts", "1 pt", "3 points each", "stake 2", "ante 1.5".
WAGER_SAID = re.compile(
    r"\bfor\s+(a|an|half\s+a|one|two|three|four|five|ten|\d+(\.\d+)?)\s*(points?|pts?)\b"
    r"|\b\d+(\.\d+)?\s*pt\b"
    r"|[,;]\s*(a|an|half\s+a|one|two|three|four|five|ten|\d+(\.\d+)?)\s*(points?|pts?)\b"
    r"|\b(a|\d+(\.\d+)?)\s*(points?|pts?)\s+(each|apiece|a\s+piece|a\s+head)\b"
    r"|\b(stake|wager|ante|big\s+blind|bb)\s*(of\s*)?\d"
    r"|\$\s*\d|\b(a|\d+(\.\d+)?|one|two|three|four|five|ten)\s*(bucks?|dollars?)\b", re.IGNORECASE)


def resolve_wager(d: dict, last_wager: float | None, message: str = "") -> list[str]:
    """4fun is a wager of 0. No wager said: the proposer's last one at this table, else the default.

    A wager the message states but nothing picked up is never filled in by default: the setup asks for it.
    The real server looks up the proposer's most recent bet with points at the table (a 4fun last bet is skipped,
    so 4fun is never the silent default); the prototype takes it from the fixture.
    Returns a note for the Preview.
    """
    if d.pop("for_fun", None):
        d["wager_points"] = 0
        return []
    if d.get("wager_points") is not None:
        return []
    if WAGER_SAID.search(message):
        return []          # said but not read: missing_fields asks for it rather than guessing
    if last_wager is not None:
        d["wager_points"] = last_wager
        note = f"No wager said: using your last one here, {last_wager:g} points."
    else:
        d["wager_points"] = DEFAULT_WAGER_POINTS
        note = f"No wager said: using {DEFAULT_WAGER_POINTS:g} point."
    d.setdefault("assumed", []).append("wagerCents")
    return [note]


class _Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class _Base(_Strict):
    wagerCents: Wager
    durationSec: Duration

    @model_validator(mode="after")
    def _wager(self):
        if self.wagerCents != 0 and not 10 <= self.wagerCents <= 1000:
            raise ValueError("wagers are 0 (4fun) or 10..1000 cents")
        return self


class U2PickProposal(_Base):
    modeId: Literal["u2pick"]
    question: Annotated[str, Field(min_length=1, max_length=120)]
    choices: Annotated[list[Annotated[str, Field(min_length=1, max_length=40)]], Field(min_length=2, max_length=6)]
    settledBy: Literal["anyone", "non_participants", "hosts", "me"]
    config: dict


class SportsProposal(_Base):
    modeId: Literal["spreads", "totals", "player_props", "king_of_the_hill", "next_score"]
    gameId: str
    includesOvertime: bool
    config: dict


class _CardRules(_Strict):
    decisionSec: Annotated[int, Field(ge=10, le=60)] = 30
    minPlayers: Annotated[int, Field(ge=2, le=9)] = 2
    maxPlayers: Annotated[int, Field(ge=2, le=9)] = 9


class JackblackRules(_CardRules):
    doubling: bool = True
    splitting: bool = True
    blackjackPays: Literal["3:2", "6:5"] = "3:2"
    minPlayers: Annotated[int, Field(ge=2, le=7)] = 2
    maxPlayers: Annotated[int, Field(ge=2, le=7)] = 7


class JackblackProposal(_Base):
    modeId: Literal["jackblack"]
    rules: JackblackRules


class HoldemProposal(_Base):
    modeId: Literal["holdem"]
    rules: _CardRules


def build(d: dict) -> tuple[dict, list[str]]:
    """Final BetProposal-shaped dict plus the names of fields that took a default."""
    mode = d["mode"]
    defaults = list(d.get("assumed") or [])

    def pick(key, default, label):
        if d.get(key) is None:
            defaults.append(label)
            return default
        return d[key]

    base = {
        "modeId": mode,
        "wagerCents": round(d["wager_points"] * 100),
        "durationSec": pick("duration_seconds", DEFAULT_DURATION_SEC, "durationSec"),
    }
    if mode == "u2pick":
        p = base | {"question": d["question"], "choices": d["choices"],
                    "settledBy": pick("settled_by", "anyone", "settledBy"),
                    "config": {"question": d["question"], "options": d["choices"]}}
        return U2PickProposal(**p).model_dump(), defaults
    if mode in SPORTS_MODES:
        config: dict = {}
        if mode == "spreads":
            config["line"] = d["spread"] if d["team"] == d["home_abbr"] else -d["spread"]
        elif mode == "totals":
            config["line"] = d["total"]
        elif mode == "player_props":
            config |= {"players": [d["player"]], "stat": d["stat"], "line": d["line"]}
        elif mode == "king_of_the_hill":
            rs = d["racers"]
            config |= {"players": [r["player"] for r in rs], "stats": [r["stat"] for r in rs],
                       "targets": [r["target"] for r in rs]}
        p = base | {"gameId": d["game_id"],
                    "includesOvertime": True if mode == "next_score" else pick("includes_overtime", True, "includesOvertime"),
                    "config": config}
        return SportsProposal(**p).model_dump(), defaults
    rules = {k2: d[k1] for k1, k2 in (("decision_seconds", "decisionSec"), ("min_players", "minPlayers"),
                                      ("max_players", "maxPlayers"), ("doubling", "doubling"),
                                      ("splitting", "splitting"), ("blackjack_pays", "blackjackPays"))
             if d.get(k1) is not None}
    if mode == "jackblack":
        return JackblackProposal(**base, rules=JackblackRules(**rules)).model_dump(), defaults
    return HoldemProposal(**base, rules=_CardRules(**rules)).model_dump(), defaults


def names_a_player(message: str, games: list[dict]) -> bool:
    """Whether the message names any player on a listed game (full name, a name part, or a close misspelling).

    Lenient on purpose: a false yes only keeps the player modes in the running.
    """
    parts = {part for g in games for p in g["players"] for part in p["name"].lower().replace(".", "").split()
             if len(part) >= 3} - _BET_WORDS
    t = _norm(message)
    if any(_says(t, a) for g in games for p in g["players"] for a in player_aliases(p)):
        return True
    words = [w for w in re.findall(r"[a-z']+", message.lower()) if len(w) >= 3 and w not in _BET_WORDS]
    # Typos only for longer words: at full-roster scale, short words ("over", "game") are near some name.
    return any(w in parts or (len(w) >= 5 and difflib.get_close_matches(w, parts, n=1, cutoff=0.8)) for w in words)


# Everyday bet words that are also name parts somewhere on a slate (Jordan Love, Gabe Vincent's "game" lookalike).
_BET_WORDS = {"over", "under", "game", "total", "love", "the", "and", "for", "points", "win", "wins", "next"}


_YES = {"yes", "y", "yeah", "yep"}
_NO = {"no", "n", "nope"}
_FILLER = {"the", "a", "an", "and", "or", "of", "to", "will", "it", "is"}


def choices_from_message(choices: list[str], message: str) -> bool:
    """Whether a custom question's options are Yes/No, or every word of every option is in the message."""
    def words(x: str) -> list[str]:
        return [w for w in re.findall(r"[a-z0-9.']+", x.lower()) if w not in _FILLER]
    if len(choices) == 2:
        first, second = (words(c)[:1] for c in choices)
        if first and second and first[0] in _YES and second[0] in _NO:
            return True
    said = set(words(message))
    return all(w in said for c in choices for w in words(c))


# ---------------------------------------------------------------- nicknames (fixtures/nicknames.json)

NICKNAMES_FILE = Path(__file__).parent / "fixtures" / "nicknames.json"


def _norm(x: str) -> str:
    return re.sub(r"[^a-z0-9 ]", "", x.lower().replace("-", " ")).strip()


@functools.lru_cache(maxsize=1)
def _nicknames() -> dict:
    """The table the owner refreshes with a chatbot (fixtures/nicknames-prompt.md). Sloppy answers are harmless:
    aliases that only repeat a real name, or that two players share, are skipped."""
    raw = json.loads(NICKNAMES_FILE.read_text()) if NICKNAMES_FILE.exists() else {}
    players = {pid: {_norm(a) for a in al} for pid, al in raw.get("players", {}).items()}
    counts: dict = {}
    for al in players.values():
        for a in al:
            counts[a] = counts.get(a, 0) + 1
    players = {pid: {a for a in al if a and counts[a] == 1} for pid, al in players.items()}
    teams = {k: {_norm(a) for a in al} - {""} for k, al in raw.get("teams", {}).items()}
    return {"players": players, "teams": teams}


def player_aliases(p: dict) -> set[str]:
    real = {_norm(p["name"]), *_norm(p["name"]).split()}
    return _nicknames()["players"].get(p["id"], set()) - real


def team_names(league: str, side: dict) -> set[str]:
    """What a team is called besides its city: its nickname ("Celtics", "Trail Blazers") and table aliases."""
    words = _norm(side["name"]).split()
    city_words = {"los", "angeles", "new", "york", "san", "francisco", "golden", "state", "oklahoma", "city",
                  "kansas", "green", "bay", "las", "vegas", "tampa", "new", "england", "orleans"}
    nick = " ".join(w for w in words if w not in city_words)
    last = words[-1]
    return {nick, last} - {""} | _nicknames()["teams"].get(f"{league}:{side['abbr']}", set())


def _says(text_norm: str, phrase: str) -> bool:
    return bool(phrase) and re.search(r"(?<![a-z0-9])" + re.escape(phrase) + r"(?![a-z0-9])", text_norm) is not None


def with_aliases(p: dict) -> str:
    """A player's name for model prompts, with the table's nicknames: "Anthony Edwards (Ant, Ant-Man)"."""
    al = sorted(player_aliases(p))
    return p["name"] + (f" ({', '.join(al)})" if al else "")


def teams_named(message: str, games: list[dict]) -> set[str]:
    """LEAGUE:ABBR of every slate team the message names by nickname or alias (cities are too ambiguous)."""
    t = _norm(message)
    return {f"{g['league']}:{g[s]['abbr']}" for g in games for s in ("away", "home")
            if any(_says(t, n) for n in team_names(g["league"], g[s]))}


_OPPONENT = re.compile(r"(?:\bvs\.?|\bv\.?|\bversus|\bagainst|@)\s+(?:the\s+)?([a-z0-9 .'-]{2,30})", re.IGNORECASE)


def wrong_opponent(message: str, game: dict, games: list[dict]) -> str | None:
    """A team named as the opponent ("vs the Heat", "against Miami's") that isn't in the picked game.
    Only after vs / against / @: asides ("forget the Warriors game") and money ("5 bucks") don't count."""
    mine = {f"{game['league']}:{game[s]['abbr']}" for s in ("away", "home")}
    # Both sides of "vs" must play each other ("Celtics -5 vs the Heat" when they don't), whichever game Jev picked.
    for m in _OPPONENT.finditer(message):
        before = re.split(r"[.!?;]", message[:m.start()])[-1]
        left, right = teams_named(before, games), teams_named(m.group(1), games)
        pairs = [{f"{g['league']}:{g['away']['abbr']}", f"{g['league']}:{g['home']['abbr']}"} for g in games]
        if left and right and not any(pair & left and pair & right for pair in pairs):
            side = next(g[s] for g in games for s in ("away", "home")
                        if f"{g['league']}:{g[s]['abbr']}" in right)
            return f"The {side['name']} aren't playing that team on this slate: pick the game you meant."
    said = " ".join(m.group(1) for m in _OPPONENT.finditer(message))
    others = (teams_named(said, games) - mine) if said else set()
    if not others:
        return None
    side = next(g[s] for g in games for s in ("away", "home") if f"{g['league']}:{g[s]['abbr']}" in others)
    return f"The {side['name']} aren't in that game: pick the game you meant."


_SPREAD_WORDS = re.compile(r"\b(laying|lay|giving|getting|taking)\b", re.IGNORECASE)
_TOTAL_WORDS = re.compile(r"\b(over|under|o/u|total|totals|combined|o\d|u\d)\b", re.IGNORECASE)


def spread_words_only(message: str) -> bool:
    """'Ravens laying five and a half': giving or getting points with no over/under word means a spread."""
    return bool(_SPREAD_WORDS.search(message)) and not _TOTAL_WORDS.search(message)
