#!/usr/bin/env python3
"""Judges another For you ranking offline, on what the feed actually served, before it ships.

Every served ticket is stored with its features, the sampled score that ranked it and its mean score
(`suggestions`). For each feed session that sent a bet, this re-ranks the tickets that session was served by
another weight vector and reports where the first sent ticket would have landed, against where it was served.
Lower is better: it's the admin's "scrolls to send". It only re-orders what was served (a replay, not an
estimate of tickets never shown), so read it as a comparison of rankings, not a forecast.

Dump the rows (read-only; dev, or a production dump restored locally):

    docker compose exec -T postgres psql -U p2picks -d p2picks -c "\\copy (
      SELECT s.feed_session, s.position, s.features, s.score, s.mean_score,
             EXISTS (SELECT 1 FROM bets b WHERE b.suggestion_id = s.id) AS sent
      FROM suggestions s ORDER BY s.feed_session, s.position) TO STDOUT WITH CSV HEADER" > served.csv

Then compare a ranking (a JSON array of one weight per feature, `Features.SIZE` of them) with the served order:

    python3 scripts/suggestions-replay.py served.csv weights.json
    python3 scripts/suggestions-replay.py served.csv --mean   # the stored mean scores, without sampling
"""
import csv
import json
import statistics
import sys
from collections import defaultdict


def parse_array(text):
    return [float(value) for value in text.strip("{}").split(",") if value]


def main(argv):
    if len(argv) != 3:
        print(__doc__)
        return 2
    path, ranking = argv[1], argv[2]
    weights = None if ranking == "--mean" else json.load(open(ranking))
    sessions = defaultdict(list)
    with open(path, newline="") as dump:
        for row in csv.DictReader(dump):
            sessions[row["feed_session"]].append(row)

    served_ranks, replayed_ranks = [], []
    for rows in sessions.values():
        sent = [row for row in rows if row["sent"] in ("t", "true")]
        if not sent:
            continue
        first = min(sent, key=lambda row: int(row["position"]))

        def score(row):
            if weights is None:
                return float(row["mean_score"] or 0)
            features = parse_array(row["features"])
            if len(features) != len(weights):
                raise SystemExit(f"{len(weights)} weights for {len(features)} features: wrong feature version?")
            return sum(w * x for w, x in zip(weights, features))

        replayed = sorted(rows, key=lambda row: (-score(row), int(row["position"])))
        served_ranks.append(int(first["position"]))
        replayed_ranks.append(replayed.index(first) + 1)

    if not served_ranks:
        print("No feed session in the dump sent a bet.")
        return 1
    print(f"Sessions with a send: {len(served_ranks)}")
    print(f"Scrolls to send, served:   median {statistics.median(served_ranks):.1f}, "
          f"mean {statistics.mean(served_ranks):.2f}")
    print(f"Scrolls to send, replayed: median {statistics.median(replayed_ranks):.1f}, "
          f"mean {statistics.mean(replayed_ranks):.2f}")
    better = sum(r < s for r, s in zip(replayed_ranks, served_ranks))
    worse = sum(r > s for r, s in zip(replayed_ranks, served_ranks))
    print(f"Replayed ranking put the send higher in {better} sessions and lower in {worse}.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
