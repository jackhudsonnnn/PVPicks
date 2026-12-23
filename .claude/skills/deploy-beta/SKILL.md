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
    | prod "cd p2picks && $P exec -T postgres psql -U p2picks_readonly -d p2picks -At"
  ```

  Read-only checks use `p2picks_readonly` (Production, "Operator access"); the
  superuser is for backups, restores and the role script. Before beta.10 is
  live the role doesn't exist yet: use `-U postgres` that once.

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

**A server folder keeps files a release deleted** (`tar -x` only adds and
replaces). When a release removes source files, run
`prod 'cd ~/p2picks && rm -rf backend client docs'` before the `git archive`
step (the secrets are in `infra/compose/`, untouched); beta.7's first build
failed on beta.6's leftover files.

## 4. Check

- `$P ps`: every container healthy.
- `curl -fsS https://p2picks.com/ -o /dev/null -w '%{http_code}\n'` → 200, and
  `https://p2picks.com/docs/` → 302 to `/admin` (the docs are admin-only).
- `$P logs --since 5m backend | grep -E 'ERROR|Exception' | head`: nothing new
  beyond known noise (refused realtime subscriptions).
- Flyway ran if the schema changed (`$P logs backend | grep -i flyway`).
- Reapply the operators' read-only role (migrations may have added tables):
  `prod "cd p2picks && $P exec -T postgres psql -U postgres -d p2picks -v ON_ERROR_STOP=1 -q -f /docker-entrypoint-initdb.d/operator/readonly.sql"`.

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
