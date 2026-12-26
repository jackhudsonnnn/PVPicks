---
name: verify-done
description: Final verification pass before calling P2Picks work done — picks the right client and backend checks for what changed, checks docs and copy, and confirms UI changes in the browser. Use at the end of every non-trivial change, or when the owner asks "is it done?" / "check everything".
---

# Verify before calling it done

Start from what changed: `git status --short` and `git diff --stat` (plus
`git diff main...HEAD --stat` on a branch). Then run only the checks that apply,
running independent ones in parallel.

## Client changed (`client/`)

```sh
npm --prefix client test
npm --prefix client run lint        # also enforces feature index.ts boundaries
(cd client && npx tsc --noEmit)
```

If the app shell, API client or a flow covered by the opt-in integration tests
changed, also run the frontend integration tests (`docs/site/frontend.md`).

## Backend changed (`backend/`)

Use the `backend-tests` skill: first the touched packages, then the full suite
with `-PdocsPrebuilt=true` if more than one feature, the schema, security or
rate limits changed. A new or changed endpoint needs `openapi.yaml` in step
(`EndpointCoverageTest`).

## Docs and rules

- Does behavior differ from `docs/site/` (especially
  `reference/domain-rules.md`, `status.md`)? Update the page in place.
- New user-facing text: run the `copy-reviewer` agent on the diff.
- Mode or rule changes: run the `fairness-auditor` agent.

## UI changed

Check it in the real app (the dev stack at http://127.0.0.1:5173, demo
accounts newbie/intermediate/pro/admin). Look at desktop and a phone-width
viewport, with the happy path plus one edge case (empty, long names, error).

New or changed buttons and switches: slow the API down (about 1.5 s) and tap
them. What the client rule "Show it at once" covers changes on the tap, nothing
else goes gray, a second quick tap counts, and a refusal puts it back.

## Report

Give a short table of each check → pass/fail (with counts). Say plainly
anything you skipped and why. Don't call the work done while a check is red.
