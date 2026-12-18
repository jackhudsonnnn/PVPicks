"""Throwaway eval audit site. Delete the whole audit/ folder when done.

Run: ../.venv/bin/python serve.py  (from audit/), then open http://127.0.0.1:5056
Reads ../evals/*.json; verdicts are saved to audit/verdicts.json.
"Run live" forwards to the prototype at http://127.0.0.1:5055/api/draft.
"""

from __future__ import annotations

import json
import urllib.request
from pathlib import Path

from flask import Flask, jsonify, request, send_file

HERE = Path(__file__).parent
EVALS = HERE.parent / "evals"
VERDICTS = HERE / "verdicts.json"
SETS = ["blind", "blind2", "cases", "holdout", "holdout2", "noisy", "fallback", "modes"]
RUNS = {"jev-deepseek": "J + DeepSeek"}

app = Flask(__name__)


@app.get("/")
def index():
    return send_file(HERE / "index.html")


@app.get("/data")
def data():
    cases = []
    for s in SETS:
        results = {}
        for tag in RUNS:
            f = EVALS / f"results-{s}-{tag}.json"
            if f.exists():
                results[tag] = {"mtime": f.stat().st_mtime, "rows": {r["id"]: r for r in json.loads(f.read_text())}}
        for c in json.loads((EVALS / f"{s}.json").read_text()):
            runs = {}
            for tag, res in results.items():
                r = res["rows"].get(c["id"])
                if r:
                    runs[tag] = {"pass": r["pass"], "fails": r["fails"], "ms": r.get("ms"), "turn": r["turns"][0], "mtime": res["mtime"],
                                 "severity": r.get("severity"), "unstable": r.get("unstable"), "runs": r.get("runs")}
            cases.append({"set": s, **c, "runs": runs})
    verdicts = json.loads(VERDICTS.read_text()) if VERDICTS.exists() else {}
    return jsonify({"cases": cases, "runs": RUNS, "verdicts": verdicts})


@app.post("/verdict")
def verdict():
    body = request.get_json()
    v = json.loads(VERDICTS.read_text()) if VERDICTS.exists() else {}
    if body.get("verdict") or body.get("note"):
        v[body["id"]] = {"verdict": body.get("verdict", ""), "note": body.get("note", "")}
    else:
        v.pop(body["id"], None)
    VERDICTS.write_text(json.dumps(v, indent=1))
    return jsonify(ok=True)


@app.post("/live")
def live():
    req = urllib.request.Request("http://127.0.0.1:5055/api/draft", data=request.get_data(),
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return app.response_class(r.read(), mimetype="application/json")
    except Exception as e:  # prototype not running, timeout, ...
        return jsonify(error=str(e)), 502


if __name__ == "__main__":
    app.run(port=5056, debug=True)
