"""Code-side candidate finding for architecture J."""

import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import jev_extract  # noqa: E402
from jev_extract import _exclusive_numbers, durations, number_candidates, u2pick_text  # noqa: E402


def values(text):
    return [c["value"] for c in number_candidates(text)]


@pytest.mark.parametrize("text,expected", [
    ("Lakers -3.5 tonight, 2 points each", [-3.5, 2]),
    ("celtics minus 4 for 1 point", [-4, 1]),
    ("Bills +1.5, 3 pts", [1.5, 3]),
    ("Jokic o12.5 boards, 1 point", [12.5, 1]),
    ("no splitting, 6:5 naturals, 2 pts a hand", [2]),
    ("4fun: does the show drop Friday?", []),
    ("hold'em, half a point big blind, 6 players max", [0.5, 6]),
    ("7:30 game, 2 pts", [2]),
    ("Boston giving 5.5 to LA, 3 points", [-5.5, 3]),
    ("Dallas getting 3, 2 pts", [3, 2]),
    ("Kelce 70.5 receiving yds for a point", [70.5, 1]),
])
def test_number_candidates(text, expected):
    assert values(text) == expected


@pytest.mark.parametrize("text,expected", [
    ("o/u 47.5, 4 points, 5 minute window", (300, None)),
    ("texas holdem for fun, 20 second turns", (None, 20)),
    ("keep picks open an hour", (3600, None)),
    ("Curry over 4.5 threes for 1 pt", (None, None)),
])
def test_durations(text, expected):
    assert durations(text) == expected


@pytest.mark.parametrize("text,q,opts", [
    ("will it snow tomorrow? 1 point", "Will it snow tomorrow?", ["Yes", "No"]),
    ("4fun: does the new season of the show drop on Friday?", "Does the new season of the show drop on Friday?", ["Yes", "No"]),
    ("who gets to the bar first tonight: Sam, Priya or Max? 2 pts, I decide",
     "Who gets to the bar first tonight?", ["Sam", "Priya", "Max"]),
    ("pick the winner: A, B, C, D, E, F, G, 1 pt", "Pick the winner?", list("ABCDEFG")),
    ("over/under 3 goals in our rec league game, 1 point", None, None),
])
def test_u2pick_text(text, q, opts):
    assert u2pick_text(text) == (q, opts)


def test_one_number_one_role_most_confident_wins():
    q = {"wager": {"type": "choice"}, "max_players": {"type": "choice"}, "min_players": {"type": "choice"}}
    a = {"wager": {"choice": "n0", "probabilities": {"n0": 0.97}},
         "max_players": {"choice": "n0", "probabilities": {"n0": 0.6}},
         "min_players": {"choice": "n0", "probabilities": {"n0": 0.55}}}
    assert _exclusive_numbers(a, q) == {"max_players": "wager", "min_players": "wager"}


def test_race_targets_may_share_a_number():
    q = {"t1": {"type": "choice"}, "t2": {"type": "choice"}}
    a = {"t1": {"choice": "n0", "probabilities": {"n0": 0.9}}, "t2": {"choice": "n0", "probabilities": {"n0": 0.9}}}
    assert _exclusive_numbers(a, q) == {}


@pytest.mark.parametrize("text,window", [("reaves 3s over 2.5", None), ("curry 4s tonight", None),
                                         ("30s to pick", 30), ("5s window", 5), ("2 minutes", 120)])
def test_bare_small_s_is_threes_not_seconds(text, window):
    assert jev_extract.durations(text)[0] == window



def test_llm_wager_not_in_the_message_is_dropped():
    class Jev:
        model = "fake"
        def decide(self, state, questions):
            return {k: {"type": "choice", "choice": "none", "probabilities": {"none": 1.0}} if v["type"] == "choice"
                    else {"type": "noul", "noul": 0.0} for k, v in questions.items()}, {"ms": 1, "usage": None}
    class LLM:
        model = "fake"
        def extract(self, system, prompt, schema):
            return {"question": "Will LeBron throw Luka an alley-oop?", "choices": ["Yes", "No"],
                    "wager_points": 100}, {"ms": 1, "model": "fake", "usage": None}
    msg = "LeBron to throw it to Luka for an alley-oop"
    out, _ = jev_extract.fields(Jev(), LLM(), "u2pick", None, [], f"User: {msg}", msg)
    assert out["question"] and out.get("wager_points") is None



@pytest.mark.parametrize("text,value", [("Lakers -3.5 for $5", 5.0), ("Lakers -3.5, 5 bucks", 5.0),
                                        ("Lakers -3.5 for a buck", 1.0), ("Lakers -3.5 two dollars", 2.0)])
def test_money_slang_is_a_points_candidate(text, value):
    assert any(c["value"] == value for c in number_candidates(text))



@pytest.mark.parametrize("text,value", [("lakers minus three and a half for two points", -3.5),
                                        ("Ravens laying five and a half, 2 pts", -5.5),
                                        ("Packers minus three for one point", -3.0),
                                        ("getting seven and a half", 7.5)])
def test_signs_and_spoken_numbers(text, value):
    vals = [c["value"] for c in number_candidates(text)]
    assert value in vals and -value not in vals
