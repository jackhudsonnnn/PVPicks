# Nickname table prompt

Paste this into any chatbot, followed by the roster (one line per player: `id, full name, team`,
plus one line per team: `LEAGUE:ABBR, full name`). Save the answer as `nicknames.json` next to the roster.

---

For each player and team below, list what fans actually type in a group chat when they mean them:
common nicknames ("Joker", "Bron", "Greek Freak"), initials ("SGA", "KAT", "JSN"), short forms
("Ant", "Steph", "Giannis"), and for teams the short names ("Wolves", "Niners", "Sixers", "Cavs").

Rules:
- Only well-known names. Most role players get none: leave them out rather than guess.
- Don't repeat the full name, a plain first name or a plain last name: those are matched already.
- A nickname that fits two players or teams in the list goes on neither.
- Answer with JSON only, in this shape:
  {"players": {"<id>": ["nickname", ...]}, "teams": {"<LEAGUE:ABBR>": ["short name", ...]}}
