#!/usr/bin/env python3
"""Check two provider behaviors the settlement rules rely on, against the dev backend's recordings.

Recordings (git-ignored) live in recordings/sports/<league>/<date>/<UTC timestamp>_<endpoint>.json, each
{receivedAt, league, endpoint, query, status, body}. The dev backend writes them while it polls with an API key.

1. End-of-period labels. GameLookup.Moment.endOfPeriod reads a live game's clock label (NBA `time`, NFL
   `status`) as "period over" when it starts with "end", contains " end", or ends in a zero clock ("0:00",
   "0.0", "0"). The overtime break and "result already decided" rules depend on it. This prints, for every
   period change seen in a live game, the last label before it and whether that rule recognizes it.
2. Player totals against the scoreboard. Bets that judge player stats start counting only from a stats
   response whose team totals explain the score (NextScoreOutcome.explains). This compares each response's
   per-team player points with the score in the same response: NBA `pts`; NFL the way the app counts them
   (StatLine, PlayerStatsLookup.scoringKeys): 6 per touchdown of every kind, plus extra points and 3 per field
   goal. (The feed's NFL `total_points` is only a kicker's points.) Two-point tries and safeties aren't in the
   stats, so an NFL team can trail its score by 2s; Next Score allows that.

  scripts/check-feed-recordings.py                  # every recording
  scripts/check-feed-recordings.py --league nba --date 2026-12-20
"""
import argparse
import json
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RECORDINGS = ROOT / "recordings" / "sports"
ZERO_CLOCK = re.compile(r"(^|\s)(0?0:00|0)(\.0+)?$")


def end_of_period(label):
    """Mirrors GameLookup.Moment.endOfPeriod."""
    if not label:
        return False
    label = label.strip().lower()
    return label.startswith("end") or " end" in label or bool(ZERO_CLOCK.search(label))


def nfl_points(row):
    """A player's points as the app counts them (StatLine's touchdowns, field goals and extra points)."""
    returns = (row.get("kick_return_touchdowns") or 0) + (row.get("punt_return_touchdowns") or 0)
    # A fumbled kick returned for a score is in both fields; the app counts the larger (StatLine.nfl).
    touchdowns = ((row.get("rushing_touchdowns") or 0) + (row.get("receiving_touchdowns") or 0)
                  + max(returns, row.get("fumbles_touchdowns") or 0) + (row.get("interception_touchdowns") or 0))
    return 6 * touchdowns + (row.get("extra_points_made") or 0) + 3 * (row.get("field_goals_made") or 0)


def recordings(league, date):
    leagues = [league] if league else ["nba", "nfl"]
    for name in leagues:
        folder = RECORDINGS / name
        if not folder.is_dir():
            continue
        for path in sorted(folder.glob(f"{date or '*'}/*.json")):
            try:
                record = json.loads(path.read_text())
            except (OSError, ValueError):
                continue
            if record.get("status") == 200:
                yield name, path, record


def nfl_period(game):
    if game.get("home_team_ot") is not None or game.get("visitor_team_ot") is not None:
        return 5
    for quarter in (4, 3, 2, 1):
        if game.get(f"home_team_q{quarter}") is not None or game.get(f"visitor_team_q{quarter}") is not None:
            return quarter
    return None


def live_games(league, endpoint, body):
    """(game id, period, label) for each live game in a games or box-scores response."""
    if endpoint not in ("games", "box_scores_live"):
        return
    for game in body.get("data", []):
        if game.get("status_state") != "in_progress":
            continue
        if league == "nba":
            yield str(game.get("id")), game.get("period"), game.get("time") or game.get("status")
        else:
            yield str(game.get("id")), nfl_period(game), game.get("status")


def team_totals(league, endpoint, body):
    """(game id, {team id: player points}, {team id: score}) for each game in a stats or box-scores response."""
    if endpoint == "box_scores_live":
        for game in body.get("data", []):
            points, scores = {}, {}
            for side in ("home_team", "visitor_team"):
                team = game.get(side) or {}
                points[team.get("id")] = sum(player.get("pts") or 0 for player in team.get("players", []))
                scores[team.get("id")] = game.get(f"{side}_score")
            yield str(game.get("id")), points, scores, game.get("status_state")
    elif endpoint == "stats":
        games = {}
        for row in body.get("data", []):
            game = row.get("game") or {}
            gid = str(game.get("id"))
            entry = games.setdefault(gid, ({}, {}, game))
            team = (row.get("team") or {}).get("id")
            value = row.get("pts") if league == "nba" else nfl_points(row)
            entry[0][team] = entry[0].get(team, 0) + (value or 0)
        for gid, (points, _, game) in games.items():
            home = game.get("home_team_id") or (game.get("home_team") or {}).get("id")
            away = game.get("visitor_team_id") or (game.get("visitor_team") or {}).get("id")
            scores = {home: game.get("home_team_score"), away: game.get("visitor_team_score")}
            yield gid, {team: points.get(team, 0) for team in scores}, scores, game.get("status_state")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--league", choices=["nba", "nfl"])
    parser.add_argument("--date", help="a recording folder date, YYYY-MM-DD (New York)")
    parser.add_argument("--examples", type=int, default=8, help="mismatches to print per league")
    args = parser.parse_args()

    last = {}
    transitions = defaultdict(list)
    labels = defaultdict(Counter)
    totals = defaultdict(Counter)
    mismatches = defaultdict(list)
    seen = 0
    pending = {}  # a paged stats request's pages so far, by league and query without the cursor

    def check_totals(league, endpoint, body, name):
        for gid, points, scores, state in team_totals(league, endpoint, body):
            if any(score is None for score in scores.values()):
                continue
            gaps = [scores[team] - points[team] for team in scores]
            if all(gap == 0 for gap in gaps):
                kind = "match"
            elif league == "nfl" and all(gap >= 0 and gap % 2 == 0 for gap in gaps):
                kind = "short by 2s"
            else:
                kind = "mismatch"
            totals[league][(state, kind)] += 1
            if kind == "mismatch" and len(mismatches[league]) < args.examples:
                mismatches[league].append((name, gid, state, points, scores))

    for league, path, record in recordings(args.league, args.date):
        seen += 1
        endpoint, body = record.get("endpoint"), record.get("body") or {}
        if endpoint == "stats":
            query = record.get("query") or ""
            base = (league, re.sub(r"&?cursor=[^&]*", "", query))
            if "cursor=" in query and base in pending:
                pending[base][0]["data"].extend(body.get("data", []))
            else:
                if base in pending:
                    check_totals(league, "stats", *pending.pop(base))
                pending[base] = ({"data": list(body.get("data", []))}, path.name)
            continue
        for gid, period, label in live_games(league, endpoint, body):
            labels[league][label] += 1
            key = (league, gid)
            if key in last and period is not None and last[key][0] is not None and period != last[key][0]:
                transitions[league].append((gid, last[key][0], last[key][1], period, label, path.name))
            last[key] = (period, label)
        check_totals(league, endpoint, body, path.name)
    for (league, _), (body, name) in pending.items():
        check_totals(league, "stats", body, name)
    if seen == 0:
        sys.exit(f"No recordings under {RECORDINGS}; run the dev backend with an API key first.")

    for league in sorted(set(labels) | set(totals)):
        print(f"== {league.upper()} ==")
        print("Period changes (last label before the change; '?' = endOfPeriod doesn't recognize it):")
        for gid, before, label, after, next_label, name in transitions[league]:
            mark = "ok" if end_of_period(label) else "?"
            print(f"  {mark:>2}  game {gid}: period {before} '{label}' -> period {after} '{next_label}'  ({name})")
        if not transitions[league]:
            print("  none seen (needs a recording that spans a period change)")
        odd = sorted(label for label in labels[league] if label and not re.search(r"\d:\d\d$|\d\.\d$", label))
        print("Live labels that aren't a running clock:", ", ".join(f"'{label}'" for label in odd) or "none")
        print("Player points vs the score in the same response:")
        for (state, kind), count in sorted(totals[league].items(), key=lambda item: (str(item[0][0]), item[0][1])):
            print(f"  {state or '?':<12} {kind:<9} {count}")
        for name, gid, state, points, scores in mismatches[league]:
            print(f"    {name} game {gid} ({state}): players {points} vs score {scores}")
        if league == "nfl":
            print("  ('short by 2s': two-point tries and safeties aren't in the stats; Next Score allows them.)")


if __name__ == "__main__":
    main()
