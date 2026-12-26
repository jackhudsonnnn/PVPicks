---
name: schema-change
description: Pre-MVP database schema change flow for P2Picks — edit V1__baseline.sql in place, keep the API spec in step, wipe the dev database, re-run tests. Use whenever a table, column, constraint, index or enum-like CHECK changes.
---

# Changing the database schema (pre-MVP)

Until the MVP ships there is exactly one Flyway migration:
`backend/app/src/main/resources/db/migration/V1__baseline.sql`. **Edit it in
place. Never add V2+.** Old data is disposable, so don't write backfill or
compatibility code. Flyway rejects a changed V1 on an existing database, so
every V1 edit needs a wipe.

**During the beta.** Production runs the beta with real players, so a schema
change there needs the owner's OK: a forward migration, or a reset. The beta
had one forward migration (`V2__suggested_bets.sql`, 2026-12-21), folded back
into V1 for beta.7 (starting points, a reset keeping accounts and follows).
beta.8 ships `V2__beta8.sql` as a forward migration (owner, 2026-12-22): once
it's on production it's never edited; a later beta change is a V3 (or added to
V2 only while it's undeployed), and the MVP reset folds them into V1.
beta.10 adds `V3__running_totals.sql`, beta.11 `V4__beta11.sql`, beta.12
`V5__followers_invites.sql` and beta.13 `V6__signup_requests.sql` and `V7__share_links.sql` the same way,
and beta.15 `V8__signup_links.sql`.

## 1. Change

- Edit `V1__baseline.sql`. Keep its existing style: explicit named
  `CONSTRAINT …_check` clauses, and indexes next to their table's section.
- Update the JPA/JDBC code that reads or writes the changed columns.
- If an API shape changed, update `backend/api/openapi.yaml` (and
  `realtime.schema.json` for event payloads), then the client types in the
  owning feature's `types.ts` / `api.ts`.
- Update docs that describe the data (`docs/site/domain.md`,
  `reference/domain-rules.md`).

## 2. Wipe and restart

- Dev: `docker compose down -v && docker compose up -d --build`. The demo
  world reseeds on startup. The Dev page's Reset is not enough, because it
  keeps the database.

## 3. Verify

Run the full backend suite with the `backend-tests` skill. The integration tests
start a fresh Postgres from V1, so they catch SQL errors. Then run the client
checks if API types changed.
