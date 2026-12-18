"""Builds fixtures/games.json: a realistic slate (12 games, ~10 players a team, real name collisions).

Keeps the original 4 games' ids, players and live stats so older expectations still apply. Rosters are plausible,
not a statement of current teams. Run: .venv/bin/python fixtures/build_slate.py
"""

from __future__ import annotations

import json
import random
from pathlib import Path

HERE = Path(__file__).parent
OUT = HERE / "games.json"
rng = random.Random(20261218)

NBA_DAY, NFL_DAY = "2026-12-18", "2026-12-20"
TEAMS = {
    # NBA
    "LAL": ("Los Angeles Lakers", ["LeBron James", "Luka Doncic", "Austin Reaves", "Rui Hachimura", "Deandre Ayton",
                                   "Marcus Smart", "Jarred Vanderbilt", "Gabe Vincent", "Jaxson Hayes", "Dalton Knecht"]),
    "BOS": ("Boston Celtics", ["Jayson Tatum", "Jaylen Brown", "Derrick White", "Payton Pritchard", "Sam Hauser",
                               "Neemias Queta", "Anfernee Simons", "Jordan Walsh", "Xavier Tillman", "Hugo Gonzalez"]),
    "GSW": ("Golden State Warriors", ["Stephen Curry", "Draymond Green", "Jimmy Butler", "Jonathan Kuminga",
                                      "Brandin Podziemski", "Moses Moody", "Buddy Hield", "Al Horford",
                                      "De'Anthony Melton", "Gary Payton II"]),
    "DEN": ("Denver Nuggets", ["Nikola Jokic", "Jamal Murray", "Aaron Gordon", "Cameron Johnson", "Christian Braun",
                               "Bruce Brown", "Jonas Valanciunas", "Tim Hardaway Jr.", "Peyton Watson",
                               "Julian Strawther"]),
    "OKC": ("Oklahoma City Thunder", ["Shai Gilgeous-Alexander", "Jalen Williams", "Chet Holmgren", "Jaylin Williams",
                                      "Luguentz Dort", "Isaiah Hartenstein", "Cason Wallace", "Alex Caruso",
                                      "Aaron Wiggins", "Isaiah Joe"]),
    "MIN": ("Minnesota Timberwolves", ["Anthony Edwards", "Julius Randle", "Rudy Gobert", "Jaden McDaniels",
                                       "Mike Conley", "Naz Reid", "Donte DiVincenzo", "Rob Dillingham",
                                       "Terrence Shannon Jr.", "Josh Minott"]),
    "MIL": ("Milwaukee Bucks", ["Giannis Antetokounmpo", "Kyle Kuzma", "Bobby Portis", "Myles Turner",
                                "Kevin Porter Jr.", "Gary Trent Jr.", "AJ Green", "Ryan Rollins", "Taurean Prince",
                                "Andre Jackson Jr."]),
    "NYK": ("New York Knicks", ["Jalen Brunson", "Karl-Anthony Towns", "Mikal Bridges", "OG Anunoby", "Josh Hart",
                                "Mitchell Robinson", "Miles McBride", "Jordan Clarkson", "Guerschon Yabusele",
                                "Landry Shamet"]),
    "PHX": ("Phoenix Suns", ["Devin Booker", "Jalen Green", "Dillon Brooks", "Mark Williams", "Grayson Allen",
                             "Royce O'Neale", "Ryan Dunn", "Collin Gillespie", "Nick Richards", "Oso Ighodaro"]),
    "LAC": ("LA Clippers", ["Kawhi Leonard", "James Harden", "Ivica Zubac", "Bradley Beal", "John Collins",
                            "Derrick Jones Jr.", "Kris Dunn", "Nicolas Batum", "Brook Lopez", "Chris Paul"]),
    "MIA": ("Miami Heat", ["Bam Adebayo", "Tyler Herro", "Norman Powell", "Andrew Wiggins", "Davion Mitchell",
                           "Jaime Jaquez Jr.", "Kel'el Ware", "Nikola Jovic", "Pelle Larsson", "Simone Fontecchio"]),
    "ORL": ("Orlando Magic", ["Paolo Banchero", "Franz Wagner", "Desmond Bane", "Jalen Suggs", "Wendell Carter Jr.",
                              "Anthony Black", "Goga Bitadze", "Jonathan Isaac", "Tyus Jones", "Moritz Wagner"]),
    # NFL
    "KC": ("Kansas City Chiefs", ["Patrick Mahomes", "Travis Kelce", "Isiah Pacheco", "Xavier Worthy", "Rashee Rice",
                                  "Hollywood Brown", "Kareem Hunt", "Noah Gray", "JuJu Smith-Schuster"]),
    "BUF": ("Buffalo Bills", ["Josh Allen", "James Cook", "Khalil Shakir", "Keon Coleman", "Dalton Kincaid",
                              "Dawson Knox", "Ray Davis", "Joshua Palmer", "Curtis Samuel"]),
    "PHI": ("Philadelphia Eagles", ["Jalen Hurts", "Saquon Barkley", "A.J. Brown", "DeVonta Smith", "Dallas Goedert",
                                    "Tank Bigsby", "Jahan Dotson", "Will Shipley"]),
    "DAL": ("Dallas Cowboys", ["Dak Prescott", "CeeDee Lamb", "George Pickens", "Javonte Williams", "Jake Ferguson",
                               "Jaydon Blue", "KaVontae Turpin", "Miles Sanders"]),
    "JAX": ("Jacksonville Jaguars", ["Trevor Lawrence", "Travis Etienne", "Brian Thomas Jr.", "Travis Hunter",
                                     "Brenton Strange", "Josh Hines-Allen", "Dyami Brown", "Parker Washington"]),
    "BAL": ("Baltimore Ravens", ["Lamar Jackson", "Derrick Henry", "Zay Flowers", "Mark Andrews", "Isaiah Likely",
                                 "Rashod Bateman", "DeAndre Hopkins", "Justice Hill"]),
    "LACH": ("Los Angeles Chargers", ["Justin Herbert", "Keenan Allen", "Ladd McConkey", "Quentin Johnston",
                                      "Omarion Hampton", "Najee Harris", "Tyler Conklin", "Will Dissly"]),
    "DENB": ("Denver Broncos", ["Bo Nix", "Courtland Sutton", "J.K. Dobbins", "RJ Harvey", "Evan Engram",
                                "Marvin Mims", "Troy Franklin", "Pat Bryant"]),
    "DET": ("Detroit Lions", ["Jared Goff", "Jahmyr Gibbs", "Amon-Ra St. Brown", "Sam LaPorta", "Jameson Williams",
                              "David Montgomery", "Kalif Raymond"]),
    "GB": ("Green Bay Packers", ["Jordan Love", "Josh Jacobs", "Jayden Reed", "Romeo Doubs", "Tucker Kraft",
                                 "Christian Watson", "Matthew Golden", "Dontayvion Wicks"]),
    "SF": ("San Francisco 49ers", ["Brock Purdy", "Christian McCaffrey", "George Kittle", "Brandon Aiyuk",
                                   "Jauan Jennings", "Ricky Pearsall", "Kyle Juszczyk"]),
    "SEA": ("Seattle Seahawks", ["Sam Darnold", "Kenneth Walker III", "Jaxon Smith-Njigba", "Cooper Kupp",
                                 "Zach Charbonnet", "AJ Barner", "Tory Horton"]),
}
# Display abbreviations where two teams share a city code in this table.
ABBR = {"LACH": "LAC", "DENB": "DEN"}

# (league, away, home, status, score, start hour)
NEW_GAMES = [
    ("NBA", "OKC", "MIN", "scheduled", None, "20:00"),
    ("NBA", "MIL", "NYK", "in_progress", (61, 58), "19:00"),
    ("NBA", "PHX", "LAC", "scheduled", None, "22:30"),
    ("NBA", "MIA", "ORL", "scheduled", None, "19:00"),
    ("NFL", "JAX", "BAL", "scheduled", None, "13:00"),
    ("NFL", "LACH", "DENB", "scheduled", None, "16:25"),
    ("NFL", "DET", "GB", "scheduled", None, "13:00"),
    ("NFL", "SF", "SEA", "scheduled", None, "20:20"),
]


def _stats(league: str, live: bool) -> dict:
    if league == "NBA":
        if not live:
            return {"points": 0, "rebounds": 0, "assists": 0, "threes_made": 0}
        return {"points": rng.randint(0, 22), "rebounds": rng.randint(0, 9), "assists": rng.randint(0, 7),
                "threes_made": rng.randint(0, 4)}
    return {"passing_yards": 0, "rushing_yards": 0, "receiving_yards": 0}


def _team(code: str) -> dict:
    return {"abbr": ABBR.get(code, code), "name": TEAMS[code][0]}


def main() -> None:
    old = json.loads(OUT.read_text())
    games = []
    for g in old["games"]:                       # the original 4: same ids, same players, more of the roster
        live = g["status"] == "in_progress"
        players = list(g["players"])
        for side in ("away", "home"):
            code = g[side]["abbr"]
            have = {p["name"] for p in players}
            n = sum(1 for p in players if p["team"] == code)
            for name in TEAMS[code][1]:
                if name not in have:
                    n += 1
                    players.append({"id": f"p-{code.lower()}-{n}", "name": name, "team": code,
                                    "stats": _stats(g["league"], live)})
        games.append({**g, "players": players})
    for league, away, home, status, score, hour in NEW_GAMES:
        day = NBA_DAY if league == "NBA" else NFL_DAY
        a, h = ABBR.get(away, away), ABBR.get(home, home)
        live = status == "in_progress"
        players = []
        for code in (away, home):
            for i, name in enumerate(TEAMS[code][1], 1):
                players.append({"id": f"p-{code.lower()}-{i}", "name": name, "team": ABBR.get(code, code),
                                "stats": _stats(league, live)})
        games.append({
            "id": f"{league.lower()}-{day}-{a.lower()}-{h.lower()}", "league": league,
            "away": _team(away), "home": _team(home), "startsAt": f"{day}T{hour}:00-05:00", "status": status,
            "score": {"away": score[0], "home": score[1]} if score else {"away": 0, "home": 0},
            "players": players,
        })
    out = {**old, "_note": "Realistic slate for the prototype: 6 NBA games (Dec 18) and 6 NFL games (Dec 20), ~10 "
                           "players a team, with real name collisions (Brown, Allen, Williams, Green, James, two "
                           "Wagners, two Denvers, three LA teams). Built by fixtures/build_slate.py.",
           "games": games}
    OUT.write_text(json.dumps(out, indent=2) + "\n")
    print(f"{len(games)} games, {sum(len(g['players']) for g in games)} players")


if __name__ == "__main__":
    main()
