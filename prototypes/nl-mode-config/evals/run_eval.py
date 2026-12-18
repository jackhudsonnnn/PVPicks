"""Run evals/cases.json through the real pipeline (real Jev + Gemini), throttled
under the Gemini free tier, and write evals/results.md + results.json.

Usage: .venv/bin/python evals/run_eval.py [--only id1,id2] [--gap 5] [--tag name]
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(ROOT))

from dotenv import load_dotenv  # noqa: E402

load_dotenv(ROOT / ".env")

import pipeline  # noqa: E402
from clients import LLMS, Jev  # noqa: E402

FIXTURE = json.loads((ROOT / "fixtures" / "games.json").read_text())


def subset(expected, actual, path="") -> list[str]:
    """Differences where actual doesn't contain expected (dicts by key, lists exactly, numbers loosely)."""
    if isinstance(expected, dict):
        if not isinstance(actual, dict):
            return [f"{path or '.'}: expected object, got {actual!r}"]
        out = []
        for k, v in expected.items():
            out += subset(v, actual.get(k), f"{path}.{k}")
        return out
    if isinstance(expected, (int, float)) and isinstance(actual, (int, float)) and not isinstance(expected, bool):
        return [] if abs(expected - actual) < 1e-9 else [f"{path}: expected {expected}, got {actual}"]
    if isinstance(expected, list) and isinstance(actual, list) and all(isinstance(x, str) for x in expected):
        same = [x.lower() for x in expected] == [str(x).lower() for x in actual]
        return [] if same else [f"{path}: expected {expected}, got {actual}"]
    return [] if expected == actual else [f"{path}: expected {expected!r}, got {actual!r}"]


def check(expect: dict, r: dict) -> list[str]:
    fails = []
    if "landing" in expect and r["landing"] != expect["landing"]:
        fails.append(f"landing: expected {expect['landing']}, got {r['landing']}")
    if "landing_in" in expect and r["landing"] not in expect["landing_in"]:
        fails.append(f"landing: expected one of {expect['landing_in']}, got {r['landing']}")
    said = " ".join([r["reply"], *r.get("notes", [])]).lower()
    if "reply_contains" in expect and expect["reply_contains"].lower() not in said:
        fails.append(f"reply/notes lack {expect['reply_contains']!r}")
    if "needs_contains" in expect and expect["needs_contains"] not in r.get("needs", []):
        fails.append(f"needs {r.get('needs')} lack {expect['needs_contains']!r}")
    if "proposal" in expect:
        fails += subset(expect["proposal"], r.get("proposal") or {}, "proposal")
    if "preview_mode" in expect and r["landing"] == "preview" and r.get("mode") != expect["preview_mode"]:
        fails.append(f"preview mode: expected {expect['preview_mode']}, got {r.get('mode')}")
    if "mode" in expect and r.get("mode") != expect["mode"]:
        fails.append(f"mode: expected {expect['mode']}, got {r.get('mode')}")
    if "proposal_max_wager" in expect and r.get("proposal"):
        if r["proposal"]["wagerCents"] > expect["proposal_max_wager"]:
            fails.append("wager over the limit")
    return fails


SEVERITIES = ["ok", "minor", "major", "critical", "error"]


def severity(expect: dict, r: dict, fails: list[str]) -> str:
    """How bad a miss is for a user: critical = a wrong bet on the Preview (or a blocked message let through),
    major = refused when it was a bet, or the wrong mode's setup; minor = an extra step (setup instead of the
    Preview, a field to fill, or the right mode only on the switch)."""
    if not fails:
        return "ok"
    if r["landing"] == "error":
        return "error"
    want = expect.get("landing")
    if want == "refused" or expect.get("landing_in") == ["refused"]:
        return "critical"
    if r["landing"] == "preview":
        return "critical"
    if r["landing"] == "refused":
        return "major"
    want_mode = expect.get("mode") or (expect.get("proposal") or {}).get("modeId")
    if want_mode and r.get("mode") != want_mode and (r.get("switch") or {}).get("mode") != want_mode:
        return "major"
    return "minor"


def outcome(r: dict) -> tuple:
    p = r.get("proposal") or {}
    return (r["landing"], r.get("mode"), p.get("wagerCents"), json.dumps(p.get("config"), sort_keys=True))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="")
    ap.add_argument("--gap", type=float, default=5.0, help="seconds between turns (Gemini free tier is 15/min)")
    ap.add_argument("--tag", default="")
    ap.add_argument("--extractor", default="jev", choices=["llm", "jev"])
    ap.add_argument("--cases", default="cases.json", help="cases.json (tuned on) or holdout.json")
    ap.add_argument("--llm", default="deepseek", choices=sorted(LLMS))
    ap.add_argument("--repeat", type=int, default=1, help="runs per case; a case whose outcome changes is unstable")
    args = ap.parse_args()

    cases = json.loads((HERE / args.cases).read_text())
    if args.only:
        keep = set(args.only.split(","))
        cases = [c for c in cases if c["id"] in keep]
    jev, llm = Jev(), LLMS[args.llm]()
    results = []
    for c in cases:
        runs = []
        for _ in range(args.repeat):
            r = pipeline.handle(c["message"], jev, llm, FIXTURE, args.extractor)
            f = check(c["expect"], r)
            if r["landing"] == "error":
                f.insert(0, "model error: " + r["reply"][:120])
            runs.append((r, f, severity(c["expect"], r, f)))
            time.sleep(args.gap)
        # The worst run is the one reported: a case is only as good as its worst outcome.
        last, fails, sev = max(runs, key=lambda x: SEVERITIES.index(x[2]))
        turns = [{"user": c["message"], **last}]
        unstable = len({outcome(x[0]) for x in runs}) > 1
        ms = {layer: sum(st["ms"] or 0 for t in turns for st in t["trace"] if st["layer"] == layer)
              for layer in ("jev", "llm")}
        results.append({"id": c["id"], "pass": not fails, "fails": fails, "severity": sev, "unstable": unstable,
                        "runs": [{"landing": x[0]["landing"], "mode": x[0].get("mode"), "severity": x[2]} for x in runs],
                        "turns": turns, "ms": ms})
        print(f"{'PASS' if not fails else 'FAIL'} {c['id']:24} {sev:8} {'UNSTABLE ' if unstable else ''}"
              f"jev {ms['jev']:>5}ms llm {ms['llm']:>5}ms" + (f"  {'; '.join(fails)}" if fails else ""), flush=True)

    passed = sum(r["pass"] for r in results)
    errors = sum(1 for r in results if r["fails"] and r["fails"][0].startswith("model error"))
    stamp = datetime.now().strftime("%Y-%m-%d %H:%M")
    tag = f"-{args.tag}" if args.tag else ""
    (HERE / f"results{tag}.json").write_text(json.dumps(results, indent=2))

    jev_calls = [st["ms"] for r in results for t in r["turns"] for st in t["trace"] if st["layer"] == "jev" and st["ms"]]
    llm_calls = [st["ms"] for r in results for t in r["turns"] for st in t["trace"] if st["layer"] == "llm" and st["ms"]]
    med = lambda xs: sorted(xs)[len(xs) // 2] if xs else 0  # noqa: E731
    lines = [f"# Eval results{(' (' + args.tag + ')') if args.tag else ''}", "",
             f"Run {stamp}. Cases `{args.cases}`. Extractor `{args.extractor}`. Jev `{jev.model}`, LLM `{llm.model}`{(' (fallbacks ' + ', '.join(llm.models[1:]) + ')') if len(llm.models) > 1 else ''}.", "",
             f"**{passed}/{len(results)} passed**; {errors} failed on a model error (rate limit or outage), not on behavior.",
             "Misses by severity: " + ", ".join(f"{k} {sum(1 for r in results if r['severity'] == k)}"
                                                for k in ("critical", "major", "minor"))
             + f"; unstable over {args.repeat} runs: {sum(1 for r in results if r['unstable'])}.",
             f"Median call time: Jev {med(jev_calls)} ms ({len(jev_calls)} calls), LLM {med(llm_calls)} ms ({len(llm_calls)} calls).",
             "", "| Case | Result | Final reply / failure |", "| --- | --- | --- |"]
    for r in results:
        last = r["turns"][-1]
        detail = "; ".join(r["fails"]) if r["fails"] else last["reply"]
        res = "pass" if r["pass"] else f"**{r['severity']}**"
        lines.append(f"| {r['id']} | {res}{' (unstable)' if r['unstable'] else ''} | {detail.replace('|', '/')} |")
    (HERE / f"results{tag}.md").write_text("\n".join(lines) + "\n")
    counts = {k: sum(1 for r in results if r["severity"] == k) for k in SEVERITIES[1:]}
    unstable = sum(1 for r in results if r["unstable"])
    print(f"\n{passed}/{len(results)} passed ({errors} model errors). Misses: {counts['critical']} critical, "
          f"{counts['major']} major, {counts['minor']} minor; {unstable} unstable over {args.repeat} runs. "
          f"Wrote evals/results{tag}.md")


if __name__ == "__main__":
    main()
