# P2Picks

Peer-to-peer betting for friend groups: tables, chat, and bets on live NBA/NFL
games, custom questions, Jackblack and Hold'em. Everything is settled in
**points with no cash value**. React (TanStack) client + Spring Boot modular
monolith, PostgreSQL, run with Docker Compose.

Stage: pre-MVP, in a short beta (from 2026-12-20): production runs on
p2picks.com for invited friends, to watch how people play. The beta is still
pre-MVP: the rules below hold, and its data may be reset once when it ends.
Then the MVP (clean V1, security hardening, UI cleanup, ADR 0008), then
Traction (usage metrics, onboarding).

## Commands

| Task | Command |
| --- | --- |
| Start dev stack | `docker compose up -d --build` (first time: `./scripts/provision-dev.sh --init`) |
| Wipe dev data | `docker compose down -v` |
| Client tests / lint / types | `npm --prefix client test`, `npm --prefix client run lint`, `(cd client && npx tsc --noEmit)` |
| Backend tests | use the `backend-tests` skill (needs the project-local JDK 21) |
| Docs dev server | `npm --prefix docs run dev` → http://127.0.0.1:5180/docs/ |
| Prod stack, locally | `docker compose -f infra/compose/docker-compose.prod.yml --env-file infra/compose/.env.prod-local up -d --build --wait` (docs: Production) |

npm is the only package manager. Don't add bun, yarn or pnpm lockfiles.

## Layout

- `backend/`: Spring Boot, one package per feature under
  `com/p2picks/app/`. API spec in `backend/api/`.
- `client/`: React app, one folder per area under `src/features/`.
- `docs/site/`: the single source of documentation (VitePress). Start with
  `architecture.md`, `domain.md`, `reference/domain-rules.md` and
  `reference/test-guide.md`; `status.md` says what's built.

## Rules

- **Pre-MVP, no backwards compatibility.** Dev data is disposable. Replace rules
  and data shapes outright: no dual code paths or shims. Propose a wipe, and
  keep a dump in `recordings/` first if the data is worth keeping.
- **The server owns every rule.** The client renders what the API says
  (`viewerCanCall`, `actions`, …) and never re-derives permissions or outcomes.
- **Fairness.** Every bet mode is fair to all players: no information advantage
  (hide choices until everyone is locked in), no proposer or dealer edge
  (zero-sum payouts), neutral tie-breaks and rounding. Sequential turns are only
  OK when every player holds every position equally often.
- **Points language.** User-facing text (UI, errors, docs, demo chat) never says
  pay, owe, debt, money, or mock dollars, compares the app to a sportsbook, or
  makes legal claims. Say down / up / even, starting points, Top up, Settle
  table, Settled.
  Internal identifiers may keep the old names.
- **Abuse limits.** Limits stop abusers long before the server or other users
  feel them, and never hit a heavy honest user. Every limit gives a clear
  message with a retry time. The details are in the backend and client rules.
- **Docs describe the current state.** Update existing pages instead of
  appending history. Mark planned work as not yet implemented. Mode or rule
  changes also update `reference/domain-rules.md`.

## Working with the owner

- Ask before acting when a request is unclear, and ask refinement questions
  (AskUserQuestion) on real gaps in scope, product behavior or owner-level
  trade-offs. Don't ask what the code, docs or a sensible default already answer.
  Give every option its trade-off, and mark your recommendation.
- Talk with the owner mostly through AskUserQuestion dialogs rather than
  questions in prose: any decision that's theirs (scope, behavior, cost,
  accounts, which step next) goes in a dialog, recommendation first and
  marked "(Recommended)", every option with its trade-off. The built-in
  "Other" covers answers the options miss. Keep the chat text before a
  dialog to the facts the options depend on.
- When choosing between designs yourself, prefer the production-grade option,
  or the simpler one when they're comparable, and say which you chose. Favor
  standard, portable parts over vendor-specific services, and keep accounts
  and keys transferable (ADR 0008).
- Before calling work done, run the relevant tests and lint, and check UI
  changes in the browser.
- Releases follow the cadence in the docs (Production, "Release cadence"):
  small and frequent during the beta; after it, at most one a day, maturing
  to about one a month, with owner-approved off-cycle releases for critical
  fixes only.
- When a message lists several items, end the reply with one line per item:
  done, skipped (and why) or needs the owner.
- Name things the way the app and docs do. No internal shorthand (letters for
  options, class names, "the owner's key") unless the owner asked about code.
- Check AWS, the server and other consoles yourself (CLI, SSH, read-only
  SQL) instead of asking for screenshots. Ask the owner only for sign-in
  clicks and for secrets, which they paste into the file themselves.
- When the owner is away overnight: update `PENDING.md`, ask one last round,
  then work alone; leave open questions as written Q&A (trade-offs, a
  recommendation) in its "Nightly findings" section.

## Claude setup

- `.claude/rules/`: `client.md` and `backend.md` load when you work in those
  folders, and `aws.md` holds the AWS account constraints (always loaded).
- `.claude/skills/`: procedures (backend-tests, verify-done, new-bet-mode,
  schema-change, commit, deploy-beta, bet-box-evals).
- `.claude/agents/`: read-only reviewers (fairness-auditor, copy-reviewer,
  security-auditor, docs-sync). Use them on diffs that touch their area.
- `.mcp.json`: `pvpicks-dev-db`, a read-only SQL server for the **dev** database
  (needs the dev stack running).
