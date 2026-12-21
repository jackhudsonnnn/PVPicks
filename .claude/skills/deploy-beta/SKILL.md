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
SSH="ssh -i ~/.ssh/p2picks-prod.pem ubuntu@3.130.189.19"
# On the server, in ~/p2picks:
P='docker compose -f infra/compose/docker-compose.prod.yml --env-file infra/compose/.env.prod'
```

## 1. Preflight (stop at the first red)

- `git status --short` is empty, on `prod-prep`. Note the live release:
  `$SSH cat p2picks/RELEASE`.
- Full checks on the commit being shipped: the `verify-done` checks, with the
  backend's full suite (`backend-tests` skill) and the client's test, lint and
  types.
- No game live or starting within the hour, from prod's own data:

  ```sh
  echo "SELECT league, status, count(*) FROM games WHERE status = 'LIVE'
        OR (status = 'SCHEDULED' AND starts_at < now() + interval '1 hour'
            AND starts_at > now() - interval '6 hours') GROUP BY 1, 2;" \
    | $SSH "cd p2picks && $P exec -T postgres psql -U postgres -d p2picks -At"
  ```

  Any row: wait. A stale `SCHEDULED` game hours past its start is a feed
  problem, not a reason to deploy into it.
- Schema changed since the live tag (`git diff <live tag>..HEAD --stat --
  backend/app/src/main/resources/db`)? Take a backup first:
  `$SSH "cd p2picks && $P exec -T backup /usr/local/bin/backup.sh now"`.

## 2. Tag

`git tag -a v1.0.0-beta.N -m "<one line per change>"` (N = live + 1). The owner
pushes tags (`git push origin prod-prep --tags`); the agent has no GitHub
credentials.

## 3. Keep the running images for rollback, then ship

```sh
$SSH 'for i in backend web backup; do docker tag pvpicks/$i:local pvpicks/$i:rollback; done'
git archive v1.0.0-beta.N | gzip | $SSH 'tar -xz -C ~/p2picks && echo v1.0.0-beta.N > ~/p2picks/RELEASE'
$SSH "cd p2picks && $P build && $P up -d --wait"
```

The build takes a few minutes of the server's CPU; the restart is the `up`.

## 4. Check

- `$P ps`: every container healthy.
- `curl -fsS https://p2picks.com/ -o /dev/null -w '%{http_code}\n'` → 200, and
  `https://p2picks.com/docs/` → 200.
- `$P logs --since 5m backend | grep -E 'ERROR|Exception' | head`: nothing new
  beyond known noise (refused realtime subscriptions).
- Flyway ran if the schema changed (`$P logs backend | grep -i flyway`).

## 5. Rollback (any red in step 4)

```sh
$SSH "cd p2picks && for i in backend web backup; do docker tag pvpicks/\$i:rollback pvpicks/\$i:local; done \
  && $P up -d --no-build --wait && echo <previous tag> > RELEASE"
```

A schema change doesn't roll back this way: restore the step 1 backup (docs:
Production, "Restore").

## 6. Record

Update `PENDING.md` (Beta: what's live, from which tag) and tell the owner the
tag, what shipped, the checks, and the push they need to make.
