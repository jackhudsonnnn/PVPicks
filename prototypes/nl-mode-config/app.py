"""Flask server for the natural-language → mode config prototype.

Run: .venv/bin/python app.py, then open http://127.0.0.1:5055
Each message is standalone and answers with where the Propose sheet would open.
"""

from __future__ import annotations

import json
import math
import os
import threading
import time
from collections import defaultdict, deque
from pathlib import Path

from dotenv import load_dotenv
from flask import Flask, jsonify, render_template, request

import pipeline
from clients import LLMS, Jev

HERE = Path(__file__).parent
load_dotenv(HERE / ".env")

app = Flask(__name__)
FIXTURE = json.loads((HERE / "fixtures" / "games.json").read_text())
jev = Jev()
llms = {name: cls() for name, cls in LLMS.items()}
llm = llms[os.environ.get("LLM_PROVIDER", "deepseek")]


@app.get("/")
def index():
    return render_template("index.html", games=FIXTURE["games"], jev_model=jev.model, llm_model=llm.model, llm_names=list(llms),
                           llm_default=next(k for k, v in llms.items() if v is llm),
                           missing=[k for k in ("OPENROUTER_API_KEY", "GEMINI_API_KEY") if not os.environ.get(k)])


# Abuse limit: each message costs model calls. Owner (2026-12-18): 6 a minute (room for typo retries) and 60 a day
# per person (bounds model cost to ~$0.012 a person a day). The real server keys these by user id; the prototype
# has no sign-in, so it keys by client address.
LIMITS = ((int(os.environ.get("DRAFT_LIMIT_PER_MIN", 6)), 60, "a minute"),
          (int(os.environ.get("DRAFT_LIMIT_PER_DAY", 60)), 86400, "a day"))
_recent: dict[str, deque] = defaultdict(deque)
_lock = threading.Lock()


def _retry_after(key: str, now: float) -> tuple[int, int, str] | None:
    """(seconds to wait, limit, period) when a limit is reached; else None, and this message counts."""
    with _lock:
        q = _recent[key]
        while q and now - q[0] >= LIMITS[-1][1]:
            q.popleft()
        for limit, window, label in LIMITS:
            inside = [t for t in q if now - t < window]
            if len(inside) >= limit:
                return max(1, math.ceil(window - (now - inside[0]))), limit, label
        q.append(now)
        return None


def _wait_text(seconds: int) -> str:
    if seconds < 90:
        return f"{seconds} second{'' if seconds == 1 else 's'}"
    if seconds < 5400:
        return f"{math.ceil(seconds / 60)} minutes"
    return f"{math.ceil(seconds / 3600)} hours"


@app.post("/api/draft")
def draft():
    hit = _retry_after(request.remote_addr or "?", time.monotonic())
    if hit is not None:
        wait, limit, label = hit
        msg = (f"You can describe up to {limit} bets {label}. Try again in {_wait_text(wait)}, "
               "or set this one up from the mode list.")
        resp = jsonify({"landing": "refused", "reply": msg, "mode": None, "proposal": None, "defaults": [],
                        "notes": [], "needs": [], "draft": None, "candidates": [], "trace": []})
        resp.status_code, resp.headers["Retry-After"] = 429, str(wait)
        return resp
    body = request.get_json(silent=True) or {}
    extractor = body.get("extractor") if body.get("extractor") in pipeline.EXTRACTORS else "jev"
    chosen = llms.get(body.get("llm"), llm)
    hints = body.get("hints") if isinstance(body.get("hints"), dict) else None
    return jsonify(pipeline.handle(str(body.get("message", "")), jev, chosen, FIXTURE, extractor, hints))


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=int(os.environ.get("PORT", 5055)), debug=True)
