"""The draft endpoint's abuse limits: 6 a minute and 60 a day per person."""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import app  # noqa: E402


def fresh(monkeypatch):
    monkeypatch.setattr(app, "_recent", app.defaultdict(app.deque))


def test_seventh_message_in_a_minute_waits(monkeypatch):
    fresh(monkeypatch)
    assert all(app._retry_after("a", t) is None for t in range(0, 60, 10))      # 6 in a minute
    assert app._retry_after("a", 55) == (5, 6, "a minute")                         # the first ages out at 60
    assert app._retry_after("b", 55) is None                                       # per person
    assert app._retry_after("a", 60) is None


def test_sixty_first_message_in_a_day_waits_hours(monkeypatch):
    fresh(monkeypatch)
    for i in range(60):                                                            # 1 every 15 minutes
        assert app._retry_after("a", i * 900) is None
    wait, limit, label = app._retry_after("a", 60 * 900)
    assert (limit, label) == (60, "a day") and wait == 86400 - 60 * 900
    assert app._wait_text(wait) == "9 hours"


def test_endpoint_answers_429_with_retry_after(monkeypatch):
    fresh(monkeypatch)
    monkeypatch.setattr(app.pipeline, "handle", lambda *a, **k: {"landing": "preview"})
    c = app.app.test_client()
    codes = [c.post("/api/draft", json={"message": "Lakers -3.5"}).status_code for _ in range(7)]
    assert codes == [200] * 6 + [429]
    r = c.post("/api/draft", json={"message": "Lakers -3.5"})
    assert r.status_code == 429 and int(r.headers["Retry-After"]) > 0
    assert "up to 6 bets a minute. Try again in" in r.get_json()["reply"]
