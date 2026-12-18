"""Gemini retry/fallback behavior, with requests.post faked."""

import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import clients  # noqa: E402
from clients import Gemini, ModelError  # noqa: E402


class Resp:
    def __init__(self, status, body=None, headers=None):
        self.status_code, self._body, self.headers = status, body or {}, headers or {}
        self.text = json.dumps(self._body)

    def json(self):
        return self._body


OK = Resp(200, {"candidates": [{"content": {"parts": [{"text": '{"total": 220.5}'}]}}]})
RATE = Resp(429, {"error": {"message": "quota", "details": [
    {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "0.01s"}]}})
BUSY = Resp(503, {"error": {"message": "high demand"}})


@pytest.fixture
def g(monkeypatch):
    monkeypatch.setattr(clients.time, "sleep", lambda s: None)
    return Gemini(api_key="k", model="a")


def script(monkeypatch, *responses):
    calls, seq = [], list(responses)
    def post(url, **kw):
        calls.append(url.split("/models/")[1].split(":")[0])
        return seq.pop(0)
    monkeypatch.setattr(clients.requests, "post", post)
    return calls


def test_429_waits_then_retries_same_model(g, monkeypatch):
    calls = script(monkeypatch, RATE, OK)
    out, meta = g.extract("s", "p", {})
    assert out == {"total": 220.5} and calls == ["a", "a"] and meta["model"] == "a"


def test_503_retries_once_then_falls_back(g, monkeypatch):
    calls = script(monkeypatch, BUSY, BUSY, OK)
    out, meta = g.extract("s", "p", {})
    assert calls == ["a", "a", g.models[1]] and meta["model"] == g.models[1]
    assert meta["attempts"] == ["a: 503", "a: 503"]


def test_all_models_busy_raises_last_error(g, monkeypatch):
    script(monkeypatch, *[BUSY] * (2 * len(g.models)))
    with pytest.raises(ModelError, match="503"):
        g.extract("s", "p", {})


def test_bad_key_does_not_retry(g, monkeypatch):
    calls = script(monkeypatch, Resp(401, {"error": {"message": "bad"}}))
    with pytest.raises(ModelError, match="401"):
        g.extract("s", "p", {})
    assert calls == ["a"]


def test_json_schema_is_strict_with_nullable_fields():
    import modes
    js = clients.json_schema(modes.extraction_schema("king_of_the_hill", None, ["points"]))
    assert js["additionalProperties"] is False and set(js["required"]) == set(js["properties"])
    racer = js["properties"]["racers"]["type"] == ["array", "null"] and js["properties"]["racers"]["items"]
    assert racer["required"] == ["player_name", "stat", "target"] and racer["properties"]["stat"]["enum"] == ["points", None]
