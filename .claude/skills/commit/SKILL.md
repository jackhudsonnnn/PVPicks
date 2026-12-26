---
name: commit
description: Commit the current P2Picks work with a descriptive message after verifying it — checks the branch, runs the verify-done checks, screens for secrets, splits unrelated changes. Run as /commit (optionally with a hint, e.g. /commit just the client part).
disable-model-invocation: true
argument-hint: "[optional scope or message hint]"
---

# Commit

Hint from the owner, if any: $ARGUMENTS

## 1. Look

- `git status --short`, `git diff --stat`, `git diff --staged --stat`, and
  `git log --oneline -8` for the message style.
- Check the branch: `git branch --show-current`. If it's `main`, stop and
  propose a branch name instead. Never commit to main.

## 2. Screen

- **Never stage** `infra/compose/.env*` (except `.env.example`),
  `infra/caddy/certs/*`, `*.pem`, `*.sql` dumps outside `recordings/`,
  `client/.env*`, `.claude/settings.local.json`, or anything that looks like a
  key or token. If one shows up as untracked, point it out and suggest a
  `.gitignore` entry.
- Look over the diff for debug leftovers (`console.log`, `System.out`,
  `.only(`, commented-out blocks, TODOs added without context).

## 3. Verify

Run the `verify-done` checks that fit the diff (at least the client
lint/tests/types for client changes and the touched packages' backend tests
for backend changes). If something fails, stop and report. Don't commit red
work unless the owner says to.

## 4. Group

If the changes cover unrelated topics, propose separate commits (for example
"Claude setup" vs "backend refactor") and stage them by path with
`git add <paths>`. Never use `git add -A` blindly.

## 5. Message

Follow the repo's good examples (`Split the proposal sheet: sports draft hook
and setup form`, `Move Hold'em's controls into holdem-controls.tsx`):

- Subject: imperative, ≤ 72 chars, says *what changed*, no trailing period.
  Never just "changes" or "fix".
- Body (when the change isn't obvious): what and why in 1–5 short lines.
  Mention DB wipes (V1 edits), new env vars or manual steps. Beta migrations
  (`V2__beta8.sql`, `V3__running_totals.sql`, `V4__beta11.sql`, `V5__followers_invites.sql`, `V6__signup_requests.sql`, `V7__share_links.sql`) migrate forward with no wipe;
  once one is deployed, change it only through a new migration.
- End with the attribution trailer the session's instructions give, if any.

Commit with a heredoc so newlines survive:

```sh
git commit -F - <<'EOF'
Subject line

Body.
EOF
```

## 6. Report

Show `git log --oneline -3` and say what's left uncommitted, if anything. Don't
push unless asked.
