---
name: deploy-beta
description: Deploy a P2Picks release to production (p2picks.com) by hand during the beta — preflight (clean branch, green tests, no live games), tag, copy, build on the server, health and log checks, and a fast rollback. Use only when the owner has asked for this deploy in the current conversation.
---

# Deploying a beta release

Production is one Lightsail server (docs: Production, "Deploy"). A deploy
restarts the backend for about a minute, so it must never run while a game is
live: bets lock and settle from the feed. Confirm the owner asked for this
deploy in this conversation before step 3.

```sh
# The agent's shell is zsh, which doesn't split a variable into words: use a function, not SSH="ssh …".
prod() { ssh -i ~/.ssh/p2picks-prod.pem -o ConnectTimeout=15 ubuntu@3.130.189.19 "$@"; }
# Compose on the server, in ~/p2picks; "$P" inside a double-quoted prod "…" expands here into the command text:
P='docker compose -f infra/compose/docker-compose.prod.yml --env-file infra/compose/.env.prod'
```

**Off the home network.** The server takes SSH only from the owner's home
address (Lightsail firewall). If SSH times out, compare
`curl -s https://checkip.amazonaws.com` with the port 22 rule. Elsewhere the
owner switches the Mac to their phone's hotspot (owner, 2026-12-21; a company
proxy's address is shared, so never that). The carrier rotates between a few
public addresses: run `checkip` several times and add each one seen. If
`checkip` shows 136.226.72.173, the Mac is back on the company proxy: stop and
ask the owner to switch to the hotspot again; never add that address. Save the rules
(`aws lightsail get-instance-port-states --instance-name Ubuntu-1 --region
us-east-2`), add the one address (`open-instance-public-ports` with port 22,
`cidrs=<home>/32,<hotspot>/32`, `cidrListAliases=lightsail-connect`: open
adds), and after step 4 remove it with `close-instance-public-ports` naming
only that address, then check the rules match the saved ones.

## 1. Preflight (stop at the first red)

- `git status --short` is empty, on `prod-prep`. Note the live release:
  `prod cat p2picks/RELEASE`.
- Full checks on the commit being shipped: the `verify-done` checks, with the
  backend's full suite (`backend-tests` skill) and the client's test, lint and
  types.
- No game live or starting within the hour, from prod's own data:

  ```sh
  echo "SELECT league, status, count(*) FROM games WHERE status = 'LIVE'
        OR (status = 'SCHEDULED' AND starts_at < now() + interval '1 hour'
            AND starts_at > now() - interval '6 hours') GROUP BY 1, 2;" \
    | prod "cd p2picks && $P exec -T postgres psql -U postgres -d p2picks -At"
  ```

  Any row: wait. A stale `SCHEDULED` game hours past its start is a feed
  problem, not a reason to deploy into it.
- Schema changed since the live tag (`git diff <live tag>..HEAD --stat --
  backend/app/src/main/resources/db`)? Take a backup first:
  `prod "cd p2picks && $P exec -T backup /usr/local/bin/backup.sh now"`.

## 2. Tag

`git tag -a v1.0.0-beta.N -m "<one line per change>"` (N = live + 1). The owner
pushes tags (`git push origin prod-prep --tags`); the agent has no GitHub
credentials.

## 3. Keep the running images for rollback, then ship

```sh
prod 'for i in backend web backup; do docker tag pvpicks/$i:local pvpicks/$i:rollback; done'
git archive v1.0.0-beta.N | gzip | prod 'tar -xz -C ~/p2picks && echo v1.0.0-beta.N > ~/p2picks/RELEASE'
prod "cd p2picks && { nohup sh -c \"$P build && echo BUILD-OK && $P up -d --wait && echo UP-OK\" \
  > ~/deploy.log 2>&1 < /dev/null & }"
```

The build takes about 5 minutes of the server's CPU; the restart is the `up`.
It runs under `nohup`, so a dropped connection doesn't stop it, and the braces
background only the build, so the SSH call returns at once (without them it
holds the connection until the build ends). Follow `~/deploy.log` until
`UP-OK`.

### 3b. A release with a data reset (beta.7: starting points)

Only for a release the owner approved a reset for. beta.7 keeps the `users`
rows and `follows` (accounts and friends) and wipes everything else (owner,
2026-12-22). Both tables are unchanged in the new V1, so a data-only dump of
them loads as is. Run it instead of step 3's single command, after the
step 1 backup:

```sh
prod 'for i in backend web backup; do docker tag pvpicks/$i:local pvpicks/$i:rollback; done'
git archive v1.0.0-beta.N | gzip | prod 'tar -xz -C ~/p2picks && echo v1.0.0-beta.N > ~/p2picks/RELEASE'
# Build only; the running release keeps serving meanwhile. Follow ~/deploy.log until BUILD-OK.
prod "cd p2picks && { nohup sh -c \"$P build && echo BUILD-OK\" > ~/deploy.log 2>&1 < /dev/null & }"

# The counts to match afterwards.
echo "SELECT (SELECT count(*) FROM users), (SELECT count(*) FROM follows);" \
  | prod "cd p2picks && $P exec -T postgres psql -U postgres -d p2picks -At"
# Keep-set to a file on the server only: it holds emails. Never print it or copy it off.
prod "cd p2picks && $P stop backend && umask 077 && $P exec -T postgres pg_dump -U postgres -d p2picks \
  --data-only --table=public.users --table=public.follows > ~/reset-keep.sql && wc -c ~/reset-keep.sql"
# A fresh database with the init script's grants (infra/postgres/02-roles.sh).
prod "cd p2picks && $P exec -T postgres psql -U postgres -d postgres -v ON_ERROR_STOP=1 -c 'DROP DATABASE p2picks WITH (FORCE)' \
  -c 'CREATE DATABASE p2picks OWNER p2picks' -c 'REVOKE ALL ON DATABASE p2picks FROM PUBLIC' \
  -c 'GRANT CONNECT ON DATABASE p2picks TO p2picks, p2picks_backup'"
# The new release builds the schema (Flyway V1), then stops again for the import.
prod "cd p2picks && $P up -d --no-build --wait && $P stop backend"
prod "cd p2picks && $P exec -T postgres psql -U p2picks -d p2picks -v ON_ERROR_STOP=1 -q < ~/reset-keep.sql"
echo "SELECT (SELECT count(*) FROM users), (SELECT count(*) FROM follows),
      (SELECT string_agg(version, ',') FROM flyway_schema_history);" \
  | prod "cd p2picks && $P exec -T postgres psql -U postgres -d p2picks -At"
prod "cd p2picks && $P up -d --no-build --wait && shred -u ~/reset-keep.sql"
```

- The counts must match the ones taken before, and Flyway's history must be
  `1` alone. Any mismatch: stop and restore the step 1 backup with the
  rollback images (step 5).
- The site is down from the `stop` to the last `up`, a few minutes. Everyone
  is signed out (sessions are wiped) and signs in again with Google; nobody
  picks a username again. Frozen accounts stay frozen (their status is on
  their row); tables, bets, chat, blocks, settings, reports and strikes are
  gone.
- Then step 4. Delete this section once the reset has shipped.

## 4. Check

- `$P ps`: every container healthy.
- `curl -fsS https://p2picks.com/ -o /dev/null -w '%{http_code}\n'` → 200, and
  `https://p2picks.com/docs/` → 302 to `/admin` (the docs are admin-only).
- `$P logs --since 5m backend | grep -E 'ERROR|Exception' | head`: nothing new
  beyond known noise (refused realtime subscriptions).
- Flyway ran if the schema changed (`$P logs backend | grep -i flyway`).

## 5. Rollback (any red in step 4)

```sh
prod "cd p2picks && for i in backend web backup; do docker tag pvpicks/\$i:rollback pvpicks/\$i:local; done \
  && $P up -d --no-build --wait && echo <previous tag> > RELEASE"
```

A schema change doesn't roll back this way: restore the step 1 backup (docs:
Production, "Restore").

## 6. Record

Update `PENDING.md` (Beta: what's live, from which tag) and tell the owner the
tag, what shipped, the checks, and the push they need to make.
