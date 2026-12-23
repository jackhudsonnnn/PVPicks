# Production

Production runs on https://p2picks.com for the beta (roadmap, Milestone 2). Nightly encrypted dumps go to an S3
bucket and Lightsail's snapshots cover the disk ([Backups](#backups)); deploys are manual until the GitHub
Actions release workflow is built ([ADR 0008](/adr/0008-production-hosting-and-sign-in), `PENDING.md`).

## The stack

One server runs `infra/compose/docker-compose.prod.yml` (Compose project `pvpicks-prod`):

| Service | What it is | Network |
|---|---|---|
| `caddy` | The only thing on the internet: HTTPS on 443 (HTTP/3 too), port 80 for certificates and the redirect. Serves the client's static build and proxies `/api` and `/docs` to the backend. Image: `client/Dockerfile`. | `edge`, at the fixed address `10.250.0.10` |
| `backend` | Spring Boot with the `prod` profile (`application-prod.yml`). Heap capped at 70% of its 1 GB limit. | `edge` (out to the sports feed and Google), `data` |
| `postgres` | PostgreSQL 16 with `pg_stat_statements`. 512 MB limit. Separate roles for the app and the backup job (below). | `data` only: no route to the internet |
| `backup` | Nightly dumps with a restore check, encrypted and uploaded to an S3 bucket it can only write to. Image: `infra/backup/`. | `data`, `outbound` |

Every container restarts unless stopped, and its logs rotate (Docker's `local` driver, 5 files of 10 MB). Caddy keeps
no access log, and its warnings and errors drop the visitor's address and request headers (the Privacy page says
server logs don't record IP addresses).

**Caddy** (`infra/caddy/Caddyfile`, baked into the image) sends `www.` to the bare name, HSTS for a year with
`includeSubDomains` (not preloaded: that's hard to undo), and an enforced Content-Security-Policy on the app's
pages. The policy is generated for each build (`client/scripts/csp-header.mjs`): the shell page's two inline
router scripts are allowed by their hashes, and every other script must be a same-origin file. The hashes are taken
over the text as the browser parses it (the router's data holds a NUL character, which the browser reads as U+FFFD).
The admin's `/docs` gets a fixed policy that allows VitePress's inline scripts but nothing from other sites.
`/api/actuator` is closed from outside. Request bodies are capped at 128 KiB, and slow clients get deadlines: 10 s for
a request's headers and 30 s for its body however they trickle in, and 2 minutes idle between requests (open
WebSockets aren't affected). Caddy takes in a request's whole body before passing it to the backend, so a body that
never finishes waits in Caddy, which costs almost nothing, and never holds one of the backend's 200 request threads.
Certificates come from Let's Encrypt over HTTP, so DNS stays a plain record on Cloudflare (DNS only, no proxy).

**The backend trusts the visitor's address only from Caddy.** Caddy replaces any `X-Forwarded-For` a client sends,
and Tomcat reads that header only from `10.250.0.10` (`server.tomcat.remoteip.internal-proxies`). Without this,
every request would come from Caddy's address and per-address limits would count the whole internet as one
visitor. Caddy listens on IPv4 only, and DNS has no AAAA record: over IPv6, Docker would pass every visitor on from
one address, so they'd share one set of limits. If Caddy ever sits behind another proxy (Cloudflare's, say) and gets
`trusted_proxies`, check again that a client can't choose its own address.

**Database roles.** The `postgres` superuser is only for setup and restores. On first start
(`infra/postgres/02-roles.sh`), the stack creates `p2picks`, which owns the app's database and nothing else (Flyway
migrates as it), and `p2picks_backup`, which can read every table and create databases for its restore check.
Neither is a superuser, so an injected query can't run programs on the database server. `pg_stat_statements` lives
in the `postgres` database, so the app's dumps restore without a superuser. Operators check production as
`p2picks_readonly` (Operator access), which every deploy (re)creates with
`P exec -T postgres psql -U postgres -d p2picks -v ON_ERROR_STOP=1 -f /docker-entrypoint-initdb.d/operator/readonly.sql`.

## Settings and the startup check

All settings live in `infra/compose/.env.prod` (owner-only, git-ignored; the template is `.env.prod.example`).
`./scripts/provision-prod.sh --init` creates it with random database passwords (superuser, app, backup), a session
key and a retry key; the site, Google and backup values are filled in by hand. Keep a copy in a password manager:
losing it means new sessions for everyone and resetting the database passwords.

The backend refuses to start in production, before it migrates or serves, and lists every problem at once
(`config.ProductionSettings`), when:

- `PVPICKS_ORIGIN` (set from `PVPICKS_SITE_HOST`) isn't a bare `https://` origin;
- the Google client id, secret or admin list is missing (Google is the only sign-in);
- a test-only endpoint override (Google's or the sports feed's) is set;
- the demo or dev sports data is switched on, or rate limits are off;
- forwarded headers aren't trusted from exactly Caddy's address;
- sports bets would count from less than a full poll after lock (`lock-delay-multiplier` below 1), or the window
  after lock would be under 15 seconds for the configured plans and budget.

Cookies are `Secure` with the `__Host-` prefix in every mode but dev, and the origin check is HTTPS-only: both
follow the mode, so no setting can forget them.

## Try it locally

The whole stack runs on a Mac at `https://localhost`, with Caddy's own certificates (`PVPICKS_SITE_TLS=internal`;
the browser warns once). Ports 80 and 443 must be free.

```sh
./scripts/provision-prod.sh --init
mv infra/compose/.env.prod infra/compose/.env.prod-local
# In .env.prod-local: PVPICKS_SITE_HOST=localhost, PVPICKS_SITE_TLS=internal, and Google values.
docker compose -f infra/compose/docker-compose.prod.yml --env-file infra/compose/.env.prod-local up -d --build --wait
```

Placeholder Google values let it start; signing in needs a real OAuth client with
`https://localhost/api/auth/oauth2/callback/google` as a redirect URI. `down -v` wipes it.

## Set up the server

Done for the beta (step 5 on 2026-12-20: bucket `p2picks-backups-594532712203`, upload-only IAM user `p2picks-backup-uploader`; the first encrypted dump was restored from S3 as a check; step 7 on 2026-12-22). The server is the Lightsail instance `Ubuntu-1` in us-east-2, static IP
`p2picks-ip`; the release lives in `~/p2picks` with its version in `~/p2picks/RELEASE`. The steps, in order:

1. **Lightsail** (AWS Settings: confirm the project's Region): a Linux instance on the $12 plan (2 GB), Ubuntu LTS,
   with a static IP attached. Firewall: 22 (SSH, your address only), 80, 443 TCP and 443 UDP. Turn on automatic
   snapshots.
2. **The box:** install Docker Engine and the Compose plugin; add 2 GB of swap; turn on unattended security updates.
3. **DNS** (Cloudflare, DNS only): `A p2picks.com` and `A www.p2picks.com` to the static IP. No AAAA records
   (Caddy listens on IPv4 only, above).
4. **Google:** the production OAuth client, redirect URI `https://p2picks.com/api/auth/oauth2/callback/google`.
5. **Backups** (files in `infra/backup/aws/`):
   - An S3 bucket in the project's Region: public access blocked (the default), versioning on, and the lifecycle
     rule from `lifecycle.json` (each backup deleted 30 days after upload).
   - A key for the server that can only upload: an IAM user with `upload-only-policy.json` (the bucket's name in
     place of `BUCKET_NAME`) and one access key. It can't list, read or delete.
   - The encryption key pair: `docker run --rm --entrypoint age-keygen pvpicks/backup:local` (any machine with the
     image) prints a private key and its public key (`age1…`). Save the whole output in your password manager
     only; put the public key in `PVPICKS_BACKUP_AGE_RECIPIENT`.
6. **Settings:** copy `docker-compose.prod.yml` and a filled-in `.env.prod` to the server, then `up -d --wait`.
   Caddy gets the certificates on first start.
7. **Cost alert:** an AWS Budgets monthly cost budget, `p2picks-monthly` ($20, credits not counted), emails the
   owner when the forecast passes $20 or actual spend passes $16. It only alerts and never stops anything. Don't use
   AWS Settings' spend limit for this: going over it pauses the project, and with it the site.

## Release cadence

Owner decision, 2026-12-21:

- **During the beta:** small releases whenever they're ready (several a day is
  fine), never while a game is live.
- **After the beta:** at most one release a day at first, maturing to about
  one a month.
- **Off-cycle releases** are only for critical fixes: security, lost or wrong
  data, or wrong bet results or washes. The owner approves each one, and its
  tag message says why.

Today this is a written rule (here and in `CLAUDE.md`), followed by whoever
deploys. Not yet implemented: a standard process that enforces it. Ideas:

- A `release-policy.json` holding the minimum days between releases (raised
  as the cadence matures), so the rule has one home with its history in git.
- A check in the `deploy-beta` preflight that compares the last release tag's
  date with that policy and stops when it's too soon.
- A gate in the release workflow (GitHub Actions, PENDING 5.3) that refuses
  an early tag unless it's marked as a hotfix, with the owner's approval as a
  protected deployment environment.
- A local hook that refuses `git tag v*` inside the window, until CI enforces
  it.
- A release train: work merges when ready, and a scheduled job opens each
  cycle's release with notes drafted from the commits.

## Deploy

Until the release workflow exists, deploy from the Mac: tag the commit, copy that tag's files to the server (the
server has no Git checkout; `.env.prod` is git-ignored, so the copy leaves it alone), and build there:

```sh
git tag -a v<version> -m "<what changed>"
git archive v<version> | gzip | ssh -i ~/.ssh/p2picks-prod.pem ubuntu@<static IP> \
  'tar -xz -C ~/p2picks && echo v<version> > ~/p2picks/RELEASE'
# On the server, in ~/p2picks (the alias is for this page only):
alias prod='docker compose -f infra/compose/docker-compose.prod.yml --env-file infra/compose/.env.prod'
prod up -d --build --wait            # everything that changed
prod build caddy && prod up -d --no-deps --wait caddy   # client-only change: about 20 s, a 2 s blip
```

A client-only release rebuilds only the web image (Caddy serves the client), so the backend, database and
sessions are untouched. Build before or after live games when you can: the build uses the server's CPU.

Planned (not yet implemented): a version tag builds the images in GitHub Actions and pushes them to GitHub's
container registry (`PVPICKS_REGISTRY`, `PVPICKS_VERSION`); the server then runs `pull` and `up -d --wait`.

Schema changes apply on start (Flyway). Take a backup first (below) when a release changes the schema.

## Backups

- **Nightly dumps.** `backup` runs at `PVPICKS_BACKUP_HOUR_UTC` (default 9:00 UTC, 4 or 5 AM Eastern). It dumps the
  database, restores the dump into a scratch database and counts its accounts (a dump that can't be restored fails
  that night), encrypts it with [age](https://age-encryption.org) to `PVPICKS_BACKUP_AGE_RECIPIENT`, and uploads it
  to `s3://<bucket>/daily/<name>.dump.age`. With a bucket but no public key, it refuses to run: dumps hold every
  player's email. The server's key can only upload, and S3 deletes each copy after 30 days (a replaced version is
  kept 30 days more), so even a compromised server can't read or destroy the off-site copies. Only the private key
  in your password manager can decrypt them; it's a post-quantum age key (`age1pq…`), so decrypt with age 1.3 or
  newer (the backup image has it). The last 3 dumps also stay, unencrypted, in the server's `backups`
  volume. The container turns unhealthy when the last good backup is over 26 hours old.
- **Snapshots.** Lightsail's automatic daily snapshots of the whole disk (the last 7 are kept). The server holds no
  AWS account credentials, so it can't delete them either.
- **A backup now** (before a risky change):
  `docker compose … exec backup backup.sh now`.

### Restore

Restore whole dumps, as below: `pg_restore` creates the triggers after the data. A data-only restore into an
existing schema needs `--disable-triggers`, or the running points totals (`member_points`) count the history twice.

```sh
P() { docker compose -f infra/compose/docker-compose.prod.yml --env-file infra/compose/.env.prod "$@"; }
P stop backend
P exec backup sh -c 'ls -1t /backups/*.dump | head -1'       # or bring one from the bucket (below)
P exec postgres psql -U postgres -d postgres -v ON_ERROR_STOP=1 -c 'DROP DATABASE p2picks WITH (FORCE)' \
  -c 'CREATE DATABASE p2picks OWNER p2picks' -c 'REVOKE ALL ON DATABASE p2picks FROM PUBLIC' \
  -c 'GRANT CONNECT ON DATABASE p2picks TO p2picks, p2picks_backup'
P exec -T backup cat /backups/<file>.dump | P exec -T postgres pg_restore -U p2picks --no-owner --exit-on-error -d p2picks
P start backend
```

The superuser recreates the database with the same grants the first start gave it (`infra/postgres/02-roles.sh`);
the restore runs as `p2picks`, so the app owns what it restores. Inside the
database container, local connections need no password.

**From the bucket** (a fresh server, or a dump older than the 3 kept locally): the server can't read the bucket, so
download the file yourself (the S3 console, or `aws s3 cp` signed in as yourself), copy it to the server, and
decrypt it into the `backups` volume. `--identity -` reads the private key from the terminal: paste it, then press
Ctrl-D, so it never lands in a file or the shell history. Then restore as above.

```sh
scp <file>.dump.age <server>:                                  # from your machine
P exec -T backup sh -c 'cat > /backups/<file>.dump.age' < ~/<file>.dump.age
P exec backup age --decrypt --identity - --output /backups/<file>.dump /backups/<file>.dump.age
```

A lost server: create a new instance from the latest snapshot (then nothing else is needed), or set up a fresh one
and restore the newest dump from the bucket.

## NFL off-season

The NFL runs on Free between seasons (owner decision, 2026-12-19): there are
no NFL games, so scores-only is enough and the GOAT plan isn't paid for. Do
both steps in one sitting so the plan you pay for and the plan the server
uses stay the same:

1. **Mid-February, the day after the Super Bowl:** in BallDontLie's account
   page, drop the NFL subscription to Free. On the server, set
   `PVPICKS_BALLDONTLIE_PLAN_NFL=FREE` in `.env.prod`, then `up -d`.
2. **Early September, the week before the regular season's first game:**
   upgrade the NFL to GOAT at BallDontLie, set
   `PVPICKS_BALLDONTLIE_PLAN_NFL=GOAT`, then `up -d`. Preseason games stay on
   Free (score modes only), which saves the month.

On Free the NFL polls only the scoreboard. The player modes and Next Score
aren't offered on NFL games ([domain rules](/reference/domain-rules)), NFL
bets start 3 minutes after lock (the NBA's window doesn't change), and NFL
players, season averages and injuries stop refreshing until GOAT returns,
then catch up on their own. After either switch, the admin Sports page
should show the NFL feed healthy within a minute; a plan the account doesn't
have shows up there as failing requests.

## Keys

- **Session key** (`PVPICKS_SESSION_SECRET`): replacing it signs everyone out, nothing more. Generate with
  `openssl rand -base64 32`, then `up -d` to restart the backend.
- **Retry key** (`PVPICKS_IDEMPOTENCY_SECRET`): don't replace it yet. Protected writes fail closed and chat cursors
  break until rotation is built (`PENDING.md`).
- **Database passwords:** change a role's password in PostgreSQL
  (`P exec postgres psql -U postgres -c "ALTER ROLE p2picks PASSWORD '…'"`, or `p2picks_backup`, or `postgres`) and
  in `.env.prod` together, then `up -d`. The variables only set them when the volume is first created.
- **Google client secret:** rotate in the Google Cloud console, update `.env.prod`, restart the backend.
- **Backup key pair:** make a new pair (Set up the server, step 5), put the new public key in `.env.prod`, then
  `up -d`. Keep the old private key until the last upload made with it expires (30 days). If the private key is
  lost, the bucket's uploads can't be read; snapshots and the server's last 3 dumps still can.
- **Backup upload key:** make a second access key for the IAM user, put it in `.env.prod`, `up -d`, then delete
  the old key.

## Operator access

Who can reach production, how, and what they may look at (owner decision, 2026-12-23). An operator is anyone with
infrastructure access: today the owner, and Claude Code working in the owner's session with the owner's key and
sign-in.

**Who and how.**

- **AWS project:** the owner signs in (AWS Settings, `aws login` for the CLI), with MFA. No other team members.
  Access to the project is full access to the data and every secret: Lightsail's daily snapshots hold the whole
  disk (the database, the server's dumps and `.env.prod`) unencrypted, and the project's browser SSH reaches the
  server.
- **Server:** SSH with the owner's key (`p2picks-prod.pem`, kept only on the owner's Mac), and only from the
  addresses on the Lightsail port 22 rule: the owner's home. Elsewhere, an address is added for one task (a
  deploy) and removed after it; a shared company proxy's address never is. Lightsail's browser SSH also works,
  through the AWS sign-in.
- **Database:** no port is published. It's reached only from the server. Checks use the read-only role:
  `P exec postgres psql -U p2picks_readonly -d p2picks`. The superuser (`-U postgres`) is only for setup, restores
  and approved fixes.
- **Backups:** encrypted with `age` before they leave the server. The private key is only in the owner's password
  manager; the bucket's IAM user can only upload. The server's own last 3 dumps and the snapshots are not
  encrypted.
- **Secrets** (`infra/compose/.env.prod`): only on the server, readable by its user, plus the owner's own saved
  copy (`provision-prod.sh` makes the file in the checkout: move it off the Mac once the server has it). They're never printed, pasted into chat or committed; a
  check of the file says only which settings are set. Rotation is under Keys.
- **Google, Cloudflare (DNS), GitHub, BallDontLie and OpenRouter:** the owner's accounts.

**What operators don't do.**

- **Never read hidden game information:** another player's pick on a bet that hasn't locked, a pending choice,
  unturned or hole cards, or a shoe's seed. Picks are stored unencrypted (not planned to change before the MVP),
  so this rule is what keeps them hidden: production queries never select from `picks`, `card_players` or
  `card_games` for a bet that is still Active, and never in a way that shows a live game's cards.
- **Read-only by default.** Production SQL is read-only and selects only the columns it needs. The role
  `p2picks_readonly` enforces it (`infra/postgres/operator/readonly.sql`): read-only transactions, a 30 s statement
  limit, no network login, and only an allowlist of tables. It can't see picks, card games, chat or anything else
  players write, sessions or retry keys, or emails and Google ids; a new table stays hidden until it's added
  (`OperatorReadonlyRoleTest`). The deploy reapplies it after migrations. Emails are never
  printed. Chat is read only through the admin portal, which logs every read (Admin, "Audit log"); never by SQL.
- **Writes only with the owner's OK:** a data fix by hand, a restore or a reset is approved by the owner for that
  case, taken with a backup first, and goes through the app's rules where one exists (a host action, a
  migration).
- **Deploys** follow Deploy and Release cadence, never while a game is live.

**Handing over** (a new operator, or a sale):

1. Add the new person as a team member in AWS Settings, with MFA.
2. Make a new SSH key pair, replace the old public key on the server, and put the new person's address on the port
   22 rule; remove the old operator's address.
3. Rotate the keys under Keys: session, database passwords, Google client secret, backup upload key, and the
   BallDontLie and OpenRouter keys (new keys in their consoles, then `.env.prod` and `up -d`). The retry key can't
   be rotated yet, so it passes on as is.
4. Backups: hand over the `age` private key (or old uploads stay unreadable to the new operator) and make a new
   pair for new uploads.
5. Change `PVPICKS_GOOGLE_ADMINS` to the new admins.
6. Move the outside accounts: Google Cloud, Cloudflare DNS, BallDontLie, OpenRouter, and the GitHub repository
   with its Actions secrets.
7. Delete the old operator's copies of `.env.prod` and the SSH key, then remove them from AWS Settings.

For a data reset or a sale without the data, also delete the snapshots and the server's dumps.

## Logs and health

`P ps` shows each container's health (with `P` from Restore). `P logs -f backend` (or `caddy`, `backup`) follows
the logs. Slow queries: `P exec postgres psql -U postgres -c 'SELECT query, calls, mean_exec_time FROM
pg_stat_statements ORDER BY total_exec_time DESC LIMIT 10'`. The admin portal's Perf tab shows request timings, the database pool, the JVM and the sports feeds.
