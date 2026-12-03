#!/usr/bin/env bash
# Starts a read-only Postgres MCP server against the local DEV database (docker compose).
# The password is read from infra/compose/.env (git-ignored), so no secret lives in .mcp.json.
# Restricted mode runs every query in a read-only transaction with a time limit.
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
env_file="$root/infra/compose/.env"
[ -f "$env_file" ] || { echo "Missing $env_file: run ./scripts/provision-dev.sh --init" >&2; exit 1; }

value() { sed -n "s/^$1=//p" "$env_file" | tail -n 1; }
password="$(value PVPICKS_DB_PASSWORD)"
[ -n "$password" ] || { echo "PVPICKS_DB_PASSWORD is empty in $env_file" >&2; exit 1; }

encoded="$(printf '%s' "$password" | jq -sRr @uri)"
# Joins the dev compose network and reaches Postgres by its service name. The image is pinned by digest
# (Postgres MCP Pro 0.3.0; its PyPI release no longer installs because a pinned dependency was removed).
export DATABASE_URI="postgresql://p2picks:${encoded}@postgres:5432/p2picks"
# --init forwards signals; the trap removes the container if the MCP client goes away.
name="pvpicks-dev-db-mcp-$$"
trap 'docker rm -f "$name" >/dev/null 2>&1' EXIT INT TERM HUP
# Run in the background and wait, so the trap fires as soon as a signal arrives (bash defers traps
# while a foreground child runs). Background jobs get /dev/null as stdin unless it's passed explicitly.
exec 3<&0
docker run -i --rm --init --name "$name" --network pvpicks_default -e DATABASE_URI \
  crystaldba/postgres-mcp@sha256:dbbd346860d29f1543e991f30f3284bf4ab5f096d049ecc3426528f20b1b6e6b \
  --access-mode=restricted <&3 &
wait $!
