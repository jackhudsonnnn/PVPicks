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

**Beta exception (owner decision, 2026-12-21).** Production runs the beta on
V1 with real players' data, so `V2__suggested_bets.sql` adds the suggested
bets tables as a forward migration instead of a prod wipe. Fold it into V1
when the beta data is reset (suggested bets Phase 6, or the MVP reset,
whichever comes first). Any other schema change during the beta: ask the
owner first (another forward migration, or wipe the beta data).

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
