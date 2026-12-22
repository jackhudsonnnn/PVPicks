# P2Picks

P2Picks is a peer-to-peer betting app for friend groups. Friends sit at
tables, chat, and bet against each other on live NBA and NFL games, on custom
questions, or at a game of Jackblack. Everything is settled in points, which
have no cash value. It's a React frontend and a Spring Boot backend, run with
Docker Compose.

It runs in one of two modes:

- **dev**: on your machine, with a lived-in demo world and bots. Its data is
  disposable. That's [Run it](#run-it) below.
- **prod**: one small server at p2picks.com with Google sign-in. The stack is
  built and can run locally (**Production** in the docs); the server itself
  isn't set up yet.

All documentation lives in the docs site (source in `docs/site/`). In dev it's
open at `/docs/`; in production it's for the admin only, from the
**Handbook** link in the admin portal.

## Run it

You need Docker with Compose. From the repository root:

1. **First time only:** create your local settings and secrets.

   ```sh
   ./scripts/provision-dev.sh --init
   ```

   This creates, in `infra/compose/` (git-ignored, readable only by you):

   - `.env`: your settings, copied from
     [`infra/compose/.env.example`](infra/compose/.env.example) with a random
     database password;
   - `.env.auth` and `.env.idempotency`: the session-signing and
     retry-fingerprint keys.

   Running it again keeps existing files. Dev runs on made-up NBA and NFL
   games. For real ones (recording a game night, loading real rosters), add a
   BallDontLie key to `.env` and start the backend with the switch, which
   that one command uses (dev shares the key with production):

   ```sh
   PVPICKS_BALLDONTLIE_API_KEY=<your key>          # in infra/compose/.env
   PVPICKS_DEV_REAL_SPORTS=1 docker compose up -d --build backend
   ```

   Every other setting is optional; the example file lists them with their
   defaults (ports, polling rates, workers). Never commit these files.

2. **Start everything:**

   ```sh
   docker compose up -d --build
   ```

   This starts PostgreSQL, the backend (which also serves the
   docs) and the app. The first build takes a few minutes. An empty database
   is seeded with the demo world on startup.

3. **Stop:** `docker compose down`. Add `-v` to also delete the database.

`docker compose ps` shows what's running, and `docker compose logs -f backend`
follows the backend. If a port is taken, set `PVPICKS_PORT` (backend, default
8080) or `PVPICKS_CLIENT_PORT` (app, default 5173) in `infra/compose/.env`,
then run `docker compose up -d` again.

### a) The documentation site

Click the **document icon** beside the P2Picks logo (on the sign-in page too),
or open **http://127.0.0.1:5173/docs/**: the app's dev server passes `/docs/`
through to the backend. The backend's own address works as well
(http://127.0.0.1:8080/docs/, or your `PVPICKS_PORT`; `docker compose port
backend 8080` prints it). The docs are built into the backend image, so
`docker compose up -d --build` refreshes them. Start with
**Getting started**; **Project status** says what's built.

To see doc edits live while writing, run the docs dev server instead:

```sh
npm ci --prefix docs        # once
npm --prefix docs run dev   # http://127.0.0.1:5180/docs/
```

### b) P2Picks

Open **http://127.0.0.1:5173** (or your `PVPICKS_CLIENT_PORT`; `docker compose
port client 5173` prints it). Tap **Continue with Google**: in dev it signs
you in as the demo admin, and **Sign in as** on any player's card (newbie,
intermediate, pro, or any of the 200 demo users) switches to them. There are
no passwords.

The app's source (`client/`) is mounted into its container, so edits reload
in the browser. The **Dev** page (flask icon beside the logo, also on the
sign-in page, no sign-in needed) resets the demo world and runs test games. See **Demo world** and **Dev sports data** in the
docs.
