#!/usr/bin/env bash
set -euo pipefail

# Prints the roster to paste after backend/app/src/main/resources/sports/nicknames-prompt.md when refreshing the
# nickname table (docs/site/player-stats.md, "Nicknames"): one line per active player who can take a bet
# (`id, full name, team`; NFL: the positions with bet stats), then one line per team (`LEAGUE:ABBR, full name`).
# Reads the database of the running Compose stack: the dev stack by default, or pass the Compose file and env file
# of another (on the server: -f infra/compose/docker-compose.prod.yml --env-file infra/compose/.env.prod).
#
#   scripts/nickname-roster.sh > /tmp/roster.txt

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

docker compose "$@" exec -T postgres sh -c 'psql -X -q -A -t -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT id || ', ' || first_name || ' ' || last_name || ', ' || team_abbreviation
FROM players
WHERE active AND team_abbreviation IS NOT NULL
  AND (league = 'NBA' OR "position" IN ('QB', 'RB', 'FB', 'WR', 'TE'))
ORDER BY league, team_abbreviation, last_name, first_name, id;

SELECT DISTINCT ON (league, abbreviation) league || ':' || abbreviation || ', ' || city || ' ' || name
FROM (
    SELECT league, home_abbreviation AS abbreviation, home_city AS city, home_name AS name, starts_at FROM games
    UNION ALL
    SELECT league, away_abbreviation, away_city, away_name, starts_at FROM games
) teams
ORDER BY league, abbreviation, starts_at DESC;
SQL
